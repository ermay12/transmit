package app.transmit.gm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Reconnects to Google Messages after a reboot or an app update; not in SMS mode ([BridgeService.start]). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            BridgeService.start(context)
        }
    }
}
