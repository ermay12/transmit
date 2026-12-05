package app.transmit.transport

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.transmit.app

/**
 * The default SMS app changed: Transmit was made it, or stopped being it (the user picked Google Messages, often
 * because Google Messages asked). Android tells the old and the new default app, so this runs while Transmit is closed
 * too. Each resume checks again anyway ([ModeResolver.refresh]).
 */
class DefaultSmsAppReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED) context.app.container.modes.refresh()
    }
}
