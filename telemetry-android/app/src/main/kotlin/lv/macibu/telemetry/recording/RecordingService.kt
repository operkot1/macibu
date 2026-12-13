package lv.macibu.telemetry.recording

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import lv.macibu.telemetry.MainActivity
import lv.macibu.telemetry.R
import lv.macibu.telemetry.TelemetryApp
import lv.macibu.telemetry.core.demo.DemoTripGenerator
import lv.macibu.telemetry.core.demo.RawGps
import lv.macibu.telemetry.core.demo.RawImu
import lv.macibu.telemetry.core.demo.RawLimit
import lv.macibu.telemetry.core.demo.RawObd
import lv.macibu.telemetry.core.live.LiveTelemetry
import lv.macibu.telemetry.core.model.GpsFix
import lv.macibu.telemetry.core.model.ImuReading
import lv.macibu.telemetry.core.model.ObdReading
import lv.macibu.telemetry.core.model.TelemetrySample
import lv.macibu.telemetry.core.signal.MountCalibration
import lv.macibu.telemetry.core.signal.TelemetryFusion
import lv.macibu.telemetry.data.db.CalibrationEntity
import lv.macibu.telemetry.data.db.LessonEntity
import lv.macibu.telemetry.data.repo.AppJson
import java.util.concurrent.Executors

/**
 * Foreground service that records a lesson.
 *
 * Reliability:
 * - samples are flushed to the encrypted DB every second → a crash loses ≤ 1 s;
 * - START_STICKY: if Android kills the service, it is restarted and resumes the same lesson;
 * - after a reboot/power loss (head unit switched off with the ignition) the lesson is resumed if
 *   the last sample is < 30 min old, otherwise it is closed and analysed automatically;
 * - GPS/OBD dropouts are recorded as gaps, never filled with invented values.
 */
class RecordingService : Service() {
    /** Any uncaught failure ends the recording cleanly instead of crashing the process (a crash would
     *  make START_STICKY restart the service and could resume a lesson the instructor ended). */
    private val crashHandler = CoroutineExceptionHandler { _, e ->
        val msg = "Recording error: ${e.message ?: e.javaClass.simpleName}"
        LiveBus.state.value = LiveBus.state.value.copy(error = msg)
        stopSources()
        // The pipeline died (e.g. the disk is full): close the lesson with what was stored, so the screen does not
        // stay on "recording" for ever and Finish is not a dead button. If closing fails too, the next app start
        // closes it (resumeIfNeeded).
        CoroutineScope(Dispatchers.IO).launch {
            closeOrphan(msg)
            withContext(Dispatchers.Main) { stopSelfClean() }
        }
    }

    /** Ends the lesson that is still marked RECORDING without a running pipeline, keeping everything stored so far. */
    private suspend fun closeOrphan(error: String?) {
        val id = lesson?.id ?: runCatching { container.lessons.activeRecording()?.id }.getOrNull()
        if (id != null) {
            runCatching { container.lessons.finish(id, container.lessons.lastSampleT(id) ?: System.currentTimeMillis()) }
            LiveBus.state.value = LiveBus.state.value.copy(status = RecStatus.FINISHED, lessonId = id, error = error)
            container.notifyRecordingChanged()
            container.requestSync()
        }
        lesson = null
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + crashHandler)
    /** Set synchronously on the main thread so a double tap / concurrent resume can't begin twice. */
    @Volatile private var starting = false
    private val pipelineDispatcher = Executors.newSingleThreadExecutor { Thread(it, "fusion") }.asCoroutineDispatcher()
    private val input = Channel<Any>(Channel.UNLIMITED)
    private var pipelineJob: Job? = null
    private var sensors: SensorSource? = null
    private var location: LocationSource? = null
    private var obd: ObdManager? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lesson: LessonEntity? = null
    @Volatile private var wallOffsetMs = 0L
    @Volatile private var satellites: Int? = null
    /** Owned by the pipeline thread. */
    private var live = LiveTelemetry()

    private val container get() = (application as TelemetryApp).container

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val demo = intent.getBooleanExtra(EXTRA_DEMO, false)
                // Live lessons are only started with location granted (UI), demo may run without it.
                if (!tryForeground() && !demo) {
                    LiveBus.state.value = LiveState(error = "Recording needs location access")
                    stopSelfClean()
                    return START_NOT_STICKY
                }
                if (pipelineJob == null && !starting) {
                    starting = true
                    scope.launch {
                        try {
                            val l = container.lessons.startLesson(
                                intent.getStringExtra(EXTRA_STUDENT)!!, intent.getStringExtra(EXTRA_INSTRUCTOR)!!,
                                intent.getStringExtra(EXTRA_CAR), demo, System.currentTimeMillis(),
                            )
                            begin(l, recoveredGapS = null)
                        } finally {
                            starting = false
                        }
                    }
                }
            }
            ACTION_STOP -> scope.launch { finish() }
            ACTION_LIMIT -> input.trySend(LimitCmd(intent.getIntExtra(EXTRA_LIMIT, -1).takeIf { it > 0 }))
            ACTION_RECALIBRATE -> input.trySend(RecalibrateCmd)
            // Sticky restart / boot / app start. Started with plain startService: the service only goes
            // foreground if there really is a lesson to resume (see resumeIfNeeded).
            else -> {
                // Started with startForegroundService (boot on Android < 14): startForeground is mandatory.
                if (intent?.getBooleanExtra(EXTRA_FOREGROUND, false) == true) tryForeground()
                if (pipelineJob == null && !starting) {
                    starting = true
                    scope.launch { try { resumeIfNeeded() } finally { starting = false } }
                }
            }
        }
        return START_STICKY
    }

    private suspend fun resumeIfNeeded() {
        val active = container.lessons.activeRecording()
        if (active == null) { stopSelfClean(); return }
        val last = container.lessons.lastSampleT(active.id) ?: active.startMs
        // A clock that is behind the last sample (no clock battery) says nothing about how long the break was: resume.
        val gap = (System.currentTimeMillis() - last).coerceAtLeast(0)
        if (gap > RESUME_WINDOW_MS || active.isDemo) {
            container.lessons.finish(active.id, last)
            stopSelfClean()
            return
        }
        // Android 12+ may refuse a foreground start from the background, and 14+ refuses a location
        // service without the permission. Then the lesson stays open and is resumed when the app is
        // opened (still within the resume window), or closed later.
        val fg = withContext(Dispatchers.Main) { tryForeground() }
        if (!fg) { stopSelfClean(); return }
        container.lessons.markRecovered(active)
        begin(active.copy(recoveries = active.recoveries + 1), recoveredGapS = gap / 1000)
    }

    private fun hasLocationPermission() = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    private fun hasBluetoothConnect() = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(this, "android.permission.BLUETOOTH_CONNECT") == PackageManager.PERMISSION_GRANTED

    /**
     * Promotes the service to foreground with only the types whose permissions are granted (Android 14+
     * throws otherwise). Returns false if the system refuses; the caller then must not record.
     */
    private fun tryForeground(): Boolean {
        if (!hasLocationPermission()) return false
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW))
        }
        var types = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            types = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            if (container.settings.obdAddress != null && hasBluetoothConnect()) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        }
        return try {
            ServiceCompat.startForeground(this, NOTIF_ID, notification("Recording lesson"), types)
            true
        } catch (e: SecurityException) {
            false
        } catch (e: IllegalStateException) { // ForegroundServiceStartNotAllowedException (API 31+) extends it
            false
        }
    }

    private fun notification(text: String): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Driving School Telemetry")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private suspend fun begin(l: LessonEntity, recoveredGapS: Long?) {
        lesson = l
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dst:recording").apply { setReferenceCounted(false); acquire(WAKE_LOCK_MS) }
        // Head units without a clock battery can boot with a wrong date: new samples must never be stamped earlier
        // than what is already stored for this lesson (the analysis sorts by time and would interleave the parts).
        val wall = System.currentTimeMillis()
        val lastStored = if (recoveredGapS != null) container.lessons.lastSampleT(l.id) else null
        wallOffsetMs = maxOf(wall, (lastStored ?: Long.MIN_VALUE / 2) + 1_000) - SystemClock.elapsedRealtime()
        val caps = container.capabilities
        val calKey = if (l.isDemo) "demo" else (l.carId ?: "default")
        val stored = if (l.isDemo) null else container.db.calibrations().get(calKey)?.let { AppJson.decodeFromString<MountCalibration>(it.json) }
        val fusion = TelemetryFusion(
            stored,
            hasAccelerometer = l.isDemo || caps.hasAccelerometer,
            hasGyroscope = l.isDemo || caps.hasGyroscope,
        ) { cal ->
            scope.launch { container.db.calibrations().put(CalibrationEntity(calKey, AppJson.encodeToString(MountCalibration.serializer(), cal), System.currentTimeMillis())) }
        }
        val obdAddress = container.settings.obdAddress
        // After a crash/restart the dashboard continues from what is already stored, not from zero.
        val storedSamples = if (recoveredGapS != null) container.lessons.storedSamples(l.id) else emptyList()
        live = LiveTelemetry().apply { if (recoveredGapS != null) seed(storedSamples) }
        // The limit the instructor had set survives a restart (otherwise speeding checks silently stop).
        storedSamples.lastOrNull()?.speedLimitKmh?.let(fusion::setSpeedLimit)
        stoppedSinceT = null
        LiveBus.state.value = LiveState(
            status = RecStatus.RECORDING, lessonId = l.id, isDemo = l.isDemo, startedAtMs = l.startMs,
            obdConfigured = !l.isDemo && obdAddress != null, recoveredGapS = recoveredGapS,
            studentName = container.users.byId(l.studentId)?.displayName,
            instructorName = container.users.byId(l.instructorId)?.displayName,
            carPlate = l.carId?.let { container.db.cars().byId(it)?.plate },
            hasAccelerometer = l.isDemo || caps.hasAccelerometer,
            hasGyroscope = l.isDemo || caps.hasGyroscope,
        )
        if (l.isDemo) {
            pipelineJob = scope.launch(pipelineDispatcher) { runDemo(fusion) }
        } else {
            sensors = SensorSource(this) { input.trySend(it) }.also { it.start() }
            location = LocationSource(this, { input.trySend(it) }, { used, _ -> satellites = used }).also { it.start() }
            if (obdAddress != null && hasBluetoothConnect()) {
                obd = ObdManager(this, { input.trySend(it) }, { SystemClock.elapsedRealtime() }).also { it.start(scope, obdAddress) }
            }
            pipelineJob = scope.launch(pipelineDispatcher) { runLive(fusion) }
        }
        container.notifyRecordingChanged()
    }

    private fun toEpoch(elapsedMs: Long) = elapsedMs + wallOffsetMs

    private suspend fun runLive(fusion: TelemetryFusion) {
        val buffer = ArrayList<TelemetrySample>()
        var nextTick = SystemClock.elapsedRealtime() + TICK_MS
        var lastFlush = SystemClock.elapsedRealtime()
        var lastWakeRenew = SystemClock.elapsedRealtime()
        try { while (currentCoroutineContext().isActive) {
            // Drain all pending readings, then wait for the next tick.
            while (true) {
                val r = input.tryReceive().getOrNull() ?: break
                handleInput(fusion, r)
            }
            val now = SystemClock.elapsedRealtime()
            // The device slept: no burst of catch-up samples, and no sample stamped before the sleep that would
            // carry readings from after it.
            if (now - nextTick > 2_000) nextTick = now
            if (now >= nextTick) {
                val s = fusion.tick(toEpoch(nextTick))
                buffer += s
                live.add(s)
                nextTick += TICK_MS
                publish(fusion, s)
            }
            // A lesson can outlast any fixed wake-lock timeout (left running all day): keep renewing it.
            if (now - lastWakeRenew >= WAKE_LOCK_MS / 3) { wakeLock?.acquire(WAKE_LOCK_MS); lastWakeRenew = now }
            if (now - lastFlush >= FLUSH_MS && buffer.isNotEmpty()) {
                flush(buffer); lastFlush = now
            }
            // Sleep until the next tick instead of polling: readings queue up in [input] meanwhile.
            delay((nextTick - SystemClock.elapsedRealtime()).coerceIn(1L, TICK_MS))
        } } finally { flush(buffer) }
    }

    /** Demo: replays the scripted drive in real time through the same fusion → DB → UI path. */
    private suspend fun runDemo(fusion: TelemetryFusion) {
        val startWall = System.currentTimeMillis()
        val trip = DemoTripGenerator(startMs = startWall).generate()
        val buffer = ArrayList<TelemetrySample>()
        var nextTick = trip.startMs + TICK_MS
        var lastFlush = System.currentTimeMillis()
        val speed = container.demoSpeedFactor.coerceAtLeast(1)
        try { for (e in trip.events) {
            while (e.tMs >= nextTick) {
                while (true) { val c = input.tryReceive().getOrNull() ?: break; if (c is LimitCmd || c is RecalibrateCmd) handleInput(fusion, c) }
                val wait = startWall + (nextTick - trip.startMs) / speed - System.currentTimeMillis()
                if (wait > 0) delay(wait)
                val s = fusion.tick(nextTick)
                buffer += s; live.add(s)
                publish(fusion, s)
                nextTick += TICK_MS
                if (System.currentTimeMillis() - lastFlush >= FLUSH_MS) { flush(buffer); lastFlush = System.currentTimeMillis() }
            }
            when (e) {
                is RawImu -> fusion.onImu(e.r)
                is RawGps -> { fusion.onGps(e.f); live.onGpsFix(e.f.tMs) }
                is RawObd -> fusion.onObd(e.o)
                is RawLimit -> fusion.setSpeedLimit(e.kmh)
            }
        } } finally { flush(buffer) }
        scope.launch { finish() }
    }

    private fun handleInput(fusion: TelemetryFusion, r: Any) {
        when (r) {
            is ImuReading -> fusion.onImu(r.copy(tMs = toEpoch(r.tMs)))
            is GpsFix -> { val f = r.copy(tMs = toEpoch(r.tMs)); fusion.onGps(f); live.onGpsFix(f.tMs) }
            is ObdReading -> fusion.onObd(r.copy(tMs = toEpoch(r.tMs)))
            is LimitCmd -> fusion.setSpeedLimit(r.kmh)
            is RecalibrateCmd -> { fusion.resetCalibration(); fusion.requestManualGravityCalibration() }
        }
    }

    private suspend fun flush(buffer: ArrayList<TelemetrySample>) {
        val l = lesson ?: return
        if (buffer.isEmpty()) return
        val copy = ArrayList(buffer)
        buffer.clear()
        withContext(NonCancellable + Dispatchers.IO) { container.lessons.appendSamples(l.id, copy) }
    }

    private fun publish(fusion: TelemetryFusion, s: TelemetrySample) {
        if (s.lat != null) lastFixT = s.tMs
        // Standing still: a known speed below walking pace. Unknown speed proves nothing, so it does not count.
        val v = s.speedMps
        if (v != null && v < 0.5f) { if (stoppedSinceT == null) stoppedSinceT = s.tMs } else stoppedSinceT = null
        val st = LiveBus.state.value
        val snap = live.snapshot()
        LiveBus.state.value = st.copy(
            elapsedS = (s.tMs - st.startedAtMs) / 1000,
            parkedS = stoppedSinceT?.let { (s.tMs - it) / 1000 } ?: 0,
            distanceM = snap.distanceM,
            live = snap,
            speedKmh = s.speedMps?.times(3.6f),
            rpm = s.rpm,
            longAcc = s.longAccMps2,
            latAcc = s.latAccMps2,
            gpsFixAgeS = lastFixT?.let { (s.tMs - it) / 1000 },
            gpsAccuracyM = s.gpsAccuracyM,
            satellitesUsed = satellites,
            obd = obd?.state?.value ?: st.obd,
            calibration = fusion.phase,
            gravityProgress = fusion.gravityProgress,
            forwardSamples = fusion.forwardSamples,
            speedLimitKmh = s.speedLimitKmh,
            samplesWritten = live.sampleCount.toLong(),
        )
    }

    private var lastFixT: Long? = null
    private var stoppedSinceT: Long? = null

    private suspend fun finish() {
        // No lesson in this service instance (it was restarted after a failure) but one is still open: close it.
        val l = lesson ?: run { closeOrphan(null); stopSelfClean(); return }
        LiveBus.state.value = LiveBus.state.value.copy(status = RecStatus.FINISHING)
        pipelineJob?.cancel()
        pipelineJob?.join()
        stopSources()
        // lessons.finish marks the lesson FINISHED before analysing and never throws on analysis errors;
        // the extra guard covers DB failures so a crash can't restart and resume the ended lesson.
        val error = runCatching { container.lessons.finish(l.id, System.currentTimeMillis()) }
            .exceptionOrNull()?.takeIf { it !is kotlinx.coroutines.CancellationException }
        LiveBus.state.value = LiveBus.state.value.copy(
            status = RecStatus.FINISHED,
            error = error?.let { "Lesson saved, but the report could not be built: ${it.message}" },
        )
        lesson = null
        pipelineJob = null
        container.notifyRecordingChanged()
        container.requestSync()
        stopSelfClean()
    }

    private fun stopSources() {
        sensors?.stop(); sensors = null
        location?.stop(); location = null
        obd?.stop(); obd = null
        wakeLock?.let { if (it.isHeld) it.release() }; wakeLock = null
    }

    private fun stopSelfClean() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopSources()
        scope.cancel()
        pipelineDispatcher.close()
        super.onDestroy()
    }

    private data class LimitCmd(val kmh: Int?)
    private object RecalibrateCmd

    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val ACTION_LIMIT = "limit"
        const val ACTION_RECALIBRATE = "recalibrate"
        const val ACTION_RESUME = "resume"
        const val EXTRA_STUDENT = "student"
        const val EXTRA_INSTRUCTOR = "instructor"
        const val EXTRA_CAR = "car"
        const val EXTRA_DEMO = "demo"
        const val EXTRA_LIMIT = "limit"
        private const val EXTRA_FOREGROUND = "foreground"
        private const val CHANNEL = "recording"
        private const val NOTIF_ID = 42
        private const val TICK_MS = 200L
        private const val FLUSH_MS = 1_000L
        private const val RESUME_WINDOW_MS = 30 * 60 * 1000L
        private const val WAKE_LOCK_MS = 60 * 60 * 1000L

        fun start(ctx: Context, studentId: String, instructorId: String, carId: String?, demo: Boolean) {
            val i = Intent(ctx, RecordingService::class.java).setAction(ACTION_START)
                .putExtra(EXTRA_STUDENT, studentId).putExtra(EXTRA_INSTRUCTOR, instructorId).putExtra(EXTRA_CAR, carId).putExtra(EXTRA_DEMO, demo)
            val located = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                .any { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
            // startForegroundService obliges the service to call startForeground, which needs location
            // on Android 14+. A demo without location runs as a plain service while the app is open.
            if (located) ContextCompat.startForegroundService(ctx, i) else ctx.startService(i)
        }

        fun command(ctx: Context, action: String, configure: Intent.() -> Unit = {}) =
            ctx.startService(Intent(ctx, RecordingService::class.java).setAction(action).apply(configure))

        /** Plain start: the service goes foreground only if there is a lesson to resume. */
        fun resume(ctx: Context) = ctx.startService(Intent(ctx, RecordingService::class.java).setAction(ACTION_RESUME))

        /**
         * After power-on (head unit switched on with the ignition). Background starts need
         * startForegroundService; Android 14+ forbids a location service from BOOT_COMPLETED, so there
         * the lesson is resumed when the app is opened instead.
         */
        fun resumeFromBoot(ctx: Context) {
            val located = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                .any { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
            if (Build.VERSION.SDK_INT >= 34 || !located) return
            ContextCompat.startForegroundService(ctx, Intent(ctx, RecordingService::class.java).setAction(ACTION_RESUME).putExtra(EXTRA_FOREGROUND, true))
        }
    }
}
