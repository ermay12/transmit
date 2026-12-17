package app.transmit.ui.components

import android.net.Uri
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.transmit.access.IncidentMonitor
import app.transmit.data.Language
import app.transmit.notify.Avatars
import coil3.compose.AsyncImage
import java.util.Calendar

@Composable
fun Avatar(name: String, seed: String, photo: Uri?, size: Dp = 40.dp, group: Boolean = false, modifier: Modifier = Modifier) {
    val color = Color(Avatars.colorFor(seed))
    // A photo that won't load (a group picture offline, a deleted file) falls back to the drawn avatar.
    var failed by remember(photo) { mutableStateOf(false) }
    Box(modifier.size(size).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        when {
            photo != null && !failed -> AsyncImage(
                model = photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size),
                onError = { failed = true },
            )
            group -> Icon(Icons.Default.Group, null, tint = Color.White, modifier = Modifier.size(size * 0.55f))
            else -> Text(
                name.firstOrNull { it.isLetter() }?.uppercase() ?: "#",
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = (size.value * 0.42f).sp,
            )
        }
    }
}

/** Compact flag + code chip identifying a language without words. */
@Composable
fun LanguageBadge(language: Language, modifier: Modifier = Modifier, showCode: Boolean = true) {
    Box(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text(
            if (showCode) "${language.flag} ${language.badge}" else language.flag,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

object Times {
    fun short(context: android.content.Context, time: Long, now: Long = System.currentTimeMillis()): String {
        val then = Calendar.getInstance().apply { timeInMillis = time }
        val today = Calendar.getInstance().apply { timeInMillis = now }
        return when {
            now - time < DateUtils.MINUTE_IN_MILLIS -> "now"
            sameDay(then, today) -> DateFormat.getTimeFormat(context).format(time)
            now - time < 6 * DateUtils.DAY_IN_MILLIS -> DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY)
            then.get(Calendar.YEAR) == today.get(Calendar.YEAR) -> DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR)
            else -> DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NUMERIC_DATE)
        }
    }

    fun time(context: android.content.Context, time: Long): String = DateFormat.getTimeFormat(context).format(time)

    fun day(context: android.content.Context, time: Long, now: Long = System.currentTimeMillis()): String {
        val then = Calendar.getInstance().apply { timeInMillis = time }
        val today = Calendar.getInstance().apply { timeInMillis = now }
        val yesterday = Calendar.getInstance().apply { timeInMillis = now; add(Calendar.DAY_OF_YEAR, -1) }
        return when {
            sameDay(then, today) -> "Today"
            sameDay(then, yesterday) -> "Yesterday"
            time < now && now - time < 6 * DateUtils.DAY_IN_MILLIS -> DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_WEEKDAY)
            else -> DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL)
        }
    }

    fun full(context: android.content.Context, time: Long): String =
        DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_WEEKDAY)

    fun sameDay(a: Calendar, b: Calendar) =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
}

@Composable
fun rememberContext() = LocalContext.current

/** A strip at the top of a screen about something that needs the user, with the fix when there is one. */
@Composable
fun StatusBanner(
    icon: ImageVector,
    title: String,
    body: String? = null,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
    /** A second, quieter choice beside the button (under it when there's no room). */
    secondary: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        // A long label, or a button beside a close icon, would squeeze the text into a narrow column: it goes under it.
        val hasAction = action != null && onAction != null
        val hasSecondary = hasAction && secondary != null && onSecondary != null
        val stacked = hasAction && (onDismiss != null || hasSecondary || action!!.length > 12)
        Row(Modifier.padding(14.dp), verticalAlignment = if (stacked) Alignment.Top else Alignment.CenterVertically) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                body?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer) }
                if (stacked) {
                    Spacer(Modifier.height(8.dp))
                    // Side by side where they fit, the second under the first where they don't.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalButton(onClick = onAction!!) { Text(action!!) }
                        if (hasSecondary) {
                            androidx.compose.material3.TextButton(onClick = onSecondary!!) { Text(secondary!!, color = MaterialTheme.colorScheme.onPrimaryContainer) }
                        }
                    }
                }
            }
            if (hasAction && !stacked) {
                FilledTonalButton(onClick = onAction!!) { Text(action!!) }
            }
            if (onDismiss != null) {
                androidx.compose.material3.IconButton(onClick = onDismiss) {
                    Icon(androidx.compose.material.icons.Icons.Default.Close, "Dismiss", tint = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
    }
}

/**
 * A problem the Worker reports, in its words, while it's going on. Dismissed, it stays away until there's an update,
 * on every screen. Screen readers announce it when it appears.
 */
@Composable
fun IncidentBanner(incidents: IncidentMonitor, modifier: Modifier = Modifier) {
    val incident by incidents.current.collectAsStateWithLifecycle()
    incident?.let {
        StatusBanner(
            Icons.Default.Warning, it.title, it.message,
            modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
            onDismiss = { incidents.dismiss(it) },
        )
    }
}

/** The "Demo" label on the reviewer demo's inbox and chats, so sample chats are never taken for the user's own. */
@Composable
fun DemoTag(modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.tertiary, modifier = modifier) {
        Text(
            androidx.compose.ui.res.stringResource(app.transmit.R.string.demo_label).uppercase(),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onTertiary,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
