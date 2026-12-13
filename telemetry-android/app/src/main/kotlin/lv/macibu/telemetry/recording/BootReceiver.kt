package lv.macibu.telemetry.recording

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Head units are powered off with the ignition. After power returns, an interrupted lesson is
 * resumed (or closed and analysed if too much time has passed). Android 14+ may refuse to start a
 * location service from boot; then the lesson is resumed when the app is opened (MainActivity).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        runCatching { RecordingService.resumeFromBoot(context) }
    }
}
