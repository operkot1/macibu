package lv.macibu.telemetry.recording

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import lv.macibu.telemetry.core.model.GpsFix
import lv.macibu.telemetry.core.model.ImuReading
import lv.macibu.telemetry.core.model.ImuType
import kotlin.math.abs

/**
 * All timestamps handed to the pipeline are in the SystemClock.elapsedRealtime() base (ms);
 * the service converts them to epoch time. Some head-unit sensor HALs report timestamps in a
 * different clock — those are detected and replaced with arrival time.
 */
class SensorSource(context: Context, private val onReading: (ImuReading) -> Unit) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val thread = HandlerThread("imu").apply { start() }
    private var useArrivalTime: Boolean? = null

    fun start() {
        val handler = Handler(thread.looper)
        // 20 000 µs = 50 Hz: enough for vehicle dynamics (< 5 Hz), light on cheap head units.
        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, 20_000, handler) }
        sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sm.registerListener(this, it, 20_000, handler) }
    }

    fun stop() {
        sm.unregisterListener(this)
        thread.quitSafely()
    }

    override fun onSensorChanged(e: SensorEvent) {
        val nowNs = SystemClock.elapsedRealtimeNanos()
        val arrival = useArrivalTime ?: (abs(nowNs - e.timestamp) > 2_000_000_000L).also { useArrivalTime = it }
        val tMs = (if (arrival) nowNs else e.timestamp) / 1_000_000
        val type = when (e.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> ImuType.ACCELEROMETER
            Sensor.TYPE_GYROSCOPE -> ImuType.GYROSCOPE
            else -> return
        }
        onReading(ImuReading(tMs, type, e.values[0], e.values[1], e.values[2]))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

/** Raw GPS via LocationManager — works on head units without Google Play Services. */
class LocationSource(
    context: Context,
    private val onFix: (GpsFix) -> Unit,
    private val onSatellites: (used: Int, visible: Int) -> Unit,
) : LocationListener {
    private val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val thread = HandlerThread("gps").apply { start() }
    private var gnssCallback: Any? = null

    @SuppressLint("MissingPermission") // checked by the UI before the service starts
    fun start() {
        if (LocationManager.GPS_PROVIDER !in lm.allProviders) return
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, thread.looper)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val cb = object : GnssStatus.Callback() {
                override fun onSatelliteStatusChanged(status: GnssStatus) {
                    var used = 0
                    for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) used++
                    onSatellites(used, status.satelliteCount)
                }
            }
            lm.registerGnssStatusCallback(cb, Handler(thread.looper))
            gnssCallback = cb
        }
    }

    fun stop() {
        lm.removeUpdates(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) (gnssCallback as? GnssStatus.Callback)?.let { lm.unregisterGnssStatusCallback(it) }
        thread.quitSafely()
    }

    override fun onLocationChanged(l: Location) {
        val t = l.elapsedRealtimeNanos.takeIf { it > 0 && abs(SystemClock.elapsedRealtimeNanos() - it) < 10_000_000_000L }
            ?: SystemClock.elapsedRealtimeNanos()
        onFix(
            GpsFix(
                tMs = t / 1_000_000,
                lat = l.latitude,
                lon = l.longitude,
                speedMps = if (l.hasSpeed()) l.speed else null,
                bearingDeg = if (l.hasBearing()) l.bearing else null,
                accuracyM = if (l.hasAccuracy()) l.accuracy else 99f,
                altitudeM = if (l.hasAltitude()) l.altitude else null,
            ),
        )
    }

    @Deprecated("Deprecated in Java") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
}
