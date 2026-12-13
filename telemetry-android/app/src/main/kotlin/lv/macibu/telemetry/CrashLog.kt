package lv.macibu.telemetry

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps the stack trace of the last crash on the device, so a crash seen on a head unit can be
 * reported without adb/logcat: the next start shows it with a "Copy" button. Contains no
 * personal data beyond what is in the stack trace (class names, messages).
 */
object CrashLog {
    private fun file(ctx: Context) = File(ctx.filesDir, "last-crash.txt")

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                val head = "${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())} · " +
                    "app ${BuildConfig.VERSION_NAME} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} · thread ${thread.name}\n"
                file(app).writeText(head + sw.toString().take(20_000))
            }
            previous?.uncaughtException(thread, e)
        }
    }

    fun read(ctx: Context): String? = file(ctx).takeIf { it.exists() }?.readText()

    fun clear(ctx: Context) { file(ctx).delete() }
}
