package app.transmit.gm

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import app.transmit.app
import app.transmit.notify.Notifier
import app.transmit.transport.AppMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the process, and so the connection to Google Messages, alive while Transmit is paired, and while pairing: the
 * phone's answer comes while the user is in Google Messages confirming, and Android cuts the network of an app in the
 * background within seconds unless it runs a foreground service. Never in SMS mode, where Google Messages isn't the
 * inbox: it stops when SMS mode starts.
 */
class BridgeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        val container = app.container
        ServiceCompat.startForeground(
            this, Notifier.CONNECTION_ID, container.notifier.connectionNotification("Connecting…"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
        )
        scope.launch {
            container.modes.state.collect { if (it == AppMode.SMS) stopSelf() }
        }
        scope.launch {
            container.bridge.state.collect { state ->
                if (container.modes.state.value == AppMode.SMS) return@collect
                val text = when (state) {
                    is BridgeState.Connected -> when {
                        state.trouble != null -> state.trouble
                        !state.phoneResponding -> "Your phone isn't responding"
                        state.inactive -> "Messages for Web is open somewhere else"
                        else -> "Receiving messages"
                    }
                    BridgeState.Connecting -> "Connecting…"
                    // A first pairing that failed waits for the user; the pairing screen starts this again on a retry.
                    is BridgeState.Pairing -> if (state.error != null && !container.bridge.isPaired) {
                        stopSelf()
                        return@collect
                    } else {
                        "Pairing…"
                    }
                    BridgeState.Unpaired, is BridgeState.LoggedOut -> {
                        stopSelf()
                        return@collect
                    }
                }
                runCatching { NotificationManagerCompat.from(this@BridgeService).notify(Notifier.CONNECTION_ID, container.notifier.connectionNotification(text)) }
            }
        }
        startBridge()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startBridge()
        return START_STICKY
    }

    /** Restarted by Android after the process went, the mode may be SMS by now: then the bridge stays closed. */
    private fun startBridge() {
        val container = app.container
        if (container.modes.state.value != AppMode.SMS) container.bridge.start()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /**
         * Starts the service if paired or pairing, outside SMS mode. Android refuses from the background; the next app
         * open retries.
         */
        fun start(context: Context) {
            if (context.app.container.modes.state.value == AppMode.SMS) return
            val bridge = context.app.container.bridge
            val pairing = (bridge.state.value as? BridgeState.Pairing)?.takeIf { it.error == null }
            if (!bridge.isPaired && pairing == null) return
            try {
                context.startForegroundService(Intent(context, BridgeService::class.java))
            } catch (e: ForegroundServiceStartNotAllowedException) {
                Log.w("BridgeService", "Not allowed to start from the background", e)
                context.app.container.bridge.start()
            }
        }
    }
}
