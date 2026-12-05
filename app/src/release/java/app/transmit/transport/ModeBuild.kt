package app.transmit.transport

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Release builds: the SMS role is always Android's own answer. Debug builds can fake it (see the debug ModeBuild). */
object ModeBuild {
    @Suppress("UNUSED_PARAMETER")
    fun roleOverride(context: Context): Boolean? = null

    @Suppress("UNUSED_PARAMETER")
    fun answerRoleRequest(context: Context): Boolean? = null

    @Suppress("UNUSED_PARAMETER")
    @Composable
    fun DebugPanel(modifier: Modifier = Modifier) = Unit
}
