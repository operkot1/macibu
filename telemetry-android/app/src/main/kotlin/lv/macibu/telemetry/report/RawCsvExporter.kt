package lv.macibu.telemetry.report

import android.content.Context
import lv.macibu.telemetry.data.repo.LessonDetails
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Raw recorded samples as CSV, one row per fused sample (5 Hz), for checking what the head unit
 * really received (GPS rate, OBD speed, derived accelerations). Same permission as the PDF.
 */
class RawCsvExporter(private val context: Context) {
    fun export(d: LessonDetails): File {
        val dir = File(context.cacheDir, "reports").apply { mkdirs() }
        val f = File(dir, "lesson-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(d.lesson.startMs))}-${d.lesson.id.take(8)}-raw.csv")
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        fun n(v: Number?) = v?.toString() ?: ""
        f.bufferedWriter().use { w ->
            w.write("time_utc,t_ms,lat,lon,gps_accuracy_m,speed_kmh,speed_source,long_acc_mps2,accel_source,lat_acc_mps2,yaw_rate_rad_s,rpm,throttle_pct,coolant_c,speed_limit_kmh\n")
            for (s in d.samples) {
                w.write(listOf(
                    iso.format(Date(s.tMs)), s.tMs.toString(), n(s.lat), n(s.lon), n(s.gpsAccuracyM),
                    s.speedMps?.let { "%.2f".format(Locale.US, it * 3.6f) } ?: "", s.speedSource.name,
                    s.longAccMps2?.let { "%.3f".format(Locale.US, it) } ?: "", s.accelSource.name,
                    s.latAccMps2?.let { "%.3f".format(Locale.US, it) } ?: "", s.yawRateRadS?.let { "%.4f".format(Locale.US, it) } ?: "",
                    n(s.rpm), n(s.throttlePct), n(s.coolantC), n(s.speedLimitKmh),
                ).joinToString(","))
                w.write("\n")
            }
        }
        return f
    }
}
