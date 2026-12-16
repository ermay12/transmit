package app.transmit.gm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.transmit.app
import kotlinx.coroutines.launch

/**
 * Reconnects to Google Messages after a reboot or an app update; not in SMS mode ([BridgeService.start]). An update from
 * before the free plan also gets its key and its news here, without the app having to be opened.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            BridgeService.start(context)
        }
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val container = context.app.container
            val pending = goAsync()
            container.scope.launch {
                try {
                    container.announceFreePlan()
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
