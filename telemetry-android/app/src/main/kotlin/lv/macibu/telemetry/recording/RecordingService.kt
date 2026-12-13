package lv.macibu.telemetry.recording

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
    private var previewJob: Job? = null
    private var lastPreviewAt = 0L

    private val container get() = (application as TelemetryApp).container

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        when (intent?.action) {
            ACTION_START -> if (pipelineJob == null) scope.launch {
                val now = System.currentTimeMillis()
                val l = container.lessons.startLesson(
                    intent.getStringExtra(EXTRA_STUDENT)!!, intent.getStringExtra(EXTRA_INSTRUCTOR)!!,
                    intent.getStringExtra(EXTRA_CAR), intent.getBooleanExtra(EXTRA_DEMO, false), now,
                )
                begin(l, recoveredGapS = null)
            }
            ACTION_STOP -> scope.launch { finish() }
            ACTION_LIMIT -> input.trySend(LimitCmd(intent.getIntExtra(EXTRA_LIMIT, -1).takeIf { it > 0 }))
            ACTION_RECALIBRATE -> input.trySend(RecalibrateCmd)
            else -> if (pipelineJob == null) scope.launch { resumeIfNeeded() } // sticky restart / boot / app start
        }
        return START_STICKY
    }

    private suspend fun resumeIfNeeded() {
        val active = container.lessons.activeRecording()
        if (active == null) { stopSelfClean(); return }
        val last = container.lessons.lastSampleT(active.id) ?: active.startMs
        val gap = System.currentTimeMillis() - last
        if (gap > RESUME_WINDOW_MS || active.isDemo) {
            container.lessons.finish(active.id, last)
            stopSelfClean()
        } else {
            container.lessons.markRecovered(active)
            begin(active.copy(recoveries = active.recoveries + 1), recoveredGapS = gap / 1000)
        }
    }

    private fun goForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW))
        }
        val types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        ServiceCompat.startForeground(this, NOTIF_ID, notification("Идёт запись занятия"), types)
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
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dst:recording").apply { acquire(4 * 60 * 60 * 1000L) }
        wallOffsetMs = System.currentTimeMillis() - SystemClock.elapsedRealtime()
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
        live = LiveTelemetry().apply { if (recoveredGapS != null) seed(container.lessons.storedSamples(l.id)) }
        lastPreviewAt = 0L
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
            val btAllowed = Build.VERSION.SDK_INT < 31 ||
                ContextCompat.checkSelfPermission(this, "android.permission.BLUETOOTH_CONNECT") == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (obdAddress != null && btAllowed) {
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
        try { while (currentCoroutineContext().isActive) {
            // Drain all pending readings, then wait for the next tick.
            while (true) {
                val r = input.tryReceive().getOrNull() ?: break
                handleInput(fusion, r)
            }
            val now = SystemClock.elapsedRealtime()
            if (now >= nextTick) {
                val s = fusion.tick(toEpoch(nextTick))
                buffer += s
                live.add(s)
                nextTick += TICK_MS
                if (now - nextTick > 2_000) nextTick = now + TICK_MS // device slept: don't emit a burst
                publish(fusion, s)
            }
            if (now - lastFlush >= FLUSH_MS && buffer.isNotEmpty()) {
                flush(buffer); lastFlush = now
            }
            delay(10)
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
        val st = LiveBus.state.value
        val snap = live.snapshot()
        maybeRefreshPreview(s.tMs)
        LiveBus.state.value = st.copy(
            elapsedS = (s.tMs - st.startedAtMs) / 1000,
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

    /**
     * Preliminary analysis every [PREVIEW_MS] of lesson time, on a background thread with a copy of the
     * samples, so the 5 Hz pipeline is never blocked. Same analyzer as the final report.
     */
    private fun maybeRefreshPreview(nowMs: Long) {
        if (nowMs - lastPreviewAt < PREVIEW_MS || previewJob?.isActive == true) return
        lastPreviewAt = nowMs
        val copy = live.copySamples()
        val lessonId = lesson?.id
        previewJob = scope.launch {
            val p = runCatching { LiveTelemetry.preview(copy, nowMs) }.getOrNull() ?: return@launch
            val st = LiveBus.state.value
            if (st.lessonId == lessonId && st.status == RecStatus.RECORDING) LiveBus.state.value = st.copy(preview = p)
        }
    }

    private suspend fun finish() {
        val l = lesson ?: run { stopSelfClean(); return }
        LiveBus.state.value = LiveBus.state.value.copy(status = RecStatus.FINISHING)
        previewJob?.cancel()
        pipelineJob?.cancel()
        pipelineJob?.join()
        stopSources()
        container.lessons.finish(l.id, System.currentTimeMillis())
        LiveBus.state.value = LiveBus.state.value.copy(status = RecStatus.FINISHED)
        lesson = null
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
        private const val CHANNEL = "recording"
        private const val NOTIF_ID = 42
        private const val TICK_MS = 200L
        private const val FLUSH_MS = 1_000L
        private const val RESUME_WINDOW_MS = 30 * 60 * 1000L
        private const val PREVIEW_MS = 15_000L

        fun start(ctx: Context, studentId: String, instructorId: String, carId: String?, demo: Boolean) =
            ContextCompat.startForegroundService(ctx, Intent(ctx, RecordingService::class.java).setAction(ACTION_START)
                .putExtra(EXTRA_STUDENT, studentId).putExtra(EXTRA_INSTRUCTOR, instructorId).putExtra(EXTRA_CAR, carId).putExtra(EXTRA_DEMO, demo))

        fun command(ctx: Context, action: String, configure: Intent.() -> Unit = {}) =
            ctx.startService(Intent(ctx, RecordingService::class.java).setAction(action).apply(configure))

        fun resume(ctx: Context) = ContextCompat.startForegroundService(ctx, Intent(ctx, RecordingService::class.java).setAction(ACTION_RESUME))
    }
}
