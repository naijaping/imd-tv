package org.imdtv.iptvtv.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.ui.ContextMenu

/** An unanswered reminder popup closes itself after this long. */
const val REMINDER_POPUP_MS = 30_000L

/**
 * The reminder popup, while the app is in front: "<Title> starts now on <Channel>", Watch now tunes in, Dismiss (or
 * Back, or 30 s without an answer) closes it. Its alarm sets it (see Reminders): nothing ticks in between.
 */
@Composable
fun ReminderHost(onWatch: (channelId: Long) -> Unit) {
    val c = (LocalContext.current.applicationContext as IptvApp).container
    val due by c.reminders.due.collectAsState()
    val r = due ?: return
    fun close() { if (c.reminders.due.value == r) c.reminders.due.value = null }
    LaunchedEffect(r) { delay(REMINDER_POPUP_MS); close() }
    val text = remember(r) { c.reminders.text(r) }
    ContextMenu(text, listOf(
        // The app's own "watch this channel" (not a coroutine of this popup: closing it would cancel that before it tuned).
        stringResource(R.string.live_rem_watch) to { close(); onWatch(r.channelId) },
        stringResource(R.string.live_rem_dismiss) to { close() },
    )) { close() }
}
