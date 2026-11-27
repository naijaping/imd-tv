package org.imdtv.iptvtv.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.ReminderEntity
import org.imdtv.iptvtv.ui.ContextMenu
import org.imdtv.iptvtv.ui.clockTime

/** A reminder pops up this long before its programme starts. */
const val REMIND_BEFORE_MS = 2 * 60_000L
/** A reminder nobody answered is dropped this long after its programme started. */
const val REMINDER_GONE_MS = 30 * 60_000L

/** The reminder due at [now] (its popup shows), else null. */
fun dueReminder(rows: List<ReminderEntity>, now: Long): ReminderEntity? =
    rows.filter { it.programmeStart - REMIND_BEFORE_MS <= now && now < it.programmeStart + REMINDER_GONE_MS }.minByOrNull { it.programmeStart }

/** When the next reminder falls due after [now] (null: none left). */
fun nextReminderAt(rows: List<ReminderEntity>, now: Long): Long? = rows.map { it.programmeStart - REMIND_BEFORE_MS }.filter { it > now }.minOrNull()

/**
 * The reminder popup (set from Home › Coming up): Watch tunes in, Dismiss (or Back) drops it. While the app is in
 * front only. It sleeps until the next one is due: no timer ticks in between.
 */
@Composable
fun ReminderHost(onWatch: (ChannelEntity) -> Unit) {
    val c = (LocalContext.current.applicationContext as IptvApp).container
    val rows by remember { c.db.reminderDao().observeAll() }.collectAsState(emptyList())
    var due by remember { mutableStateOf<ReminderEntity?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(rows) {
        while (true) {
            val now = System.currentTimeMillis()
            // Programmes long started that nobody answered go (a reminder for one never seen isn't kept forever).
            if (rows.any { it.programmeStart + REMINDER_GONE_MS <= now }) { c.db.reminderDao().deleteBefore(now - REMINDER_GONE_MS); return@LaunchedEffect }
            dueReminder(rows, now)?.let { due = it; return@LaunchedEffect }
            due = null
            delay((nextReminderAt(rows, now) ?: return@LaunchedEffect) - now)
        }
    }
    val r = due ?: return
    fun drop() { scope.launch { c.db.reminderDao().delete(r.channelId, r.programmeStart) }; due = null }
    ContextMenu(stringResource(R.string.home_reminder_title, r.title, clockTime(r.programmeStart)), listOf(
        stringResource(R.string.home_reminder_watch) to {
            scope.launch { c.db.channelDao().get(r.channelId)?.let(onWatch) }
            drop()
        },
        stringResource(R.string.home_reminder_dismiss) to { drop() },
    )) { drop() }
}
