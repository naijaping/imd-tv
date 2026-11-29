package org.imdtv.iptvtv.ui.live

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.catalogue.displayName
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.repo.GuideProgramme
import org.imdtv.iptvtv.data.settings.CardCorners
import org.imdtv.iptvtv.recording.Series
import org.imdtv.iptvtv.ui.ChannelLogo
import org.imdtv.iptvtv.ui.theme.LocalTheme
import org.imdtv.iptvtv.ui.MenuFrame
import org.imdtv.iptvtv.ui.MenuItem
import org.imdtv.iptvtv.ui.clockTime
import org.imdtv.iptvtv.ui.dayDate

/** "Today", "Tomorrow" or the day's date ("Sat 28/11"). */
@Composable
internal fun dayLabel(t: Long, now: Long = System.currentTimeMillis()): String = when (dayDate(t)) {
    dayDate(now) -> stringResource(R.string.live_fut_today)
    dayDate(now + 24 * 3_600_000L) -> stringResource(R.string.live_fut_tomorrow)
    else -> dayDate(t)
}

/** "S1 E5", "Episode 5", or the feed's own episode text when short; null when there's none. */
@Composable
internal fun episodeLabel(p: GuideProgramme): String? = when {
    p.season != null && p.episode != null -> stringResource(R.string.live_fut_se, p.season, p.episode)
    p.episode != null -> stringResource(R.string.live_fut_episode, p.episode)
    else -> p.episodeNum?.trim()?.takeIf { it.isNotEmpty() && it.length <= 20 && it.any(Char::isLetter) }
}

/**
 * OK on a programme that hasn't started: what to do with it. Recording on: Record this programme, and when the
 * programme can be told to be part of a series (see [Series]), Record series (every / new episodes only); then Remind
 * me, Cancel. Anything already set shows its Cancel … instead. Focus on the first; Back closes it.
 */
@Composable
internal fun FutureProgrammeDialog(vm: LiveViewModel, ch: ChannelEntity, p: GuideProgramme, onClose: () -> Unit) {
    val recordingOn by vm.recordingOn.collectAsState()
    val marks by vm.marks.collectAsState()
    val seriesMarks by vm.seriesMarks.collectAsState()
    val reminders by vm.reminderMarks.collectAsState()
    val rules by vm.seriesRules.collectAsState()
    val strip by vm.strip.collectAsState()
    val logoSource by vm.logoSource.collectAsState()
    val context = LocalContext.current
    val key = Series.keyOf(p)
    val rule = key?.let { k -> rules.firstOrNull { it.channelId == ch.id && it.seriesKey == k } }
    val recorded = (ch.id to p.start) in marks
    val reminded = (ch.id to p.start) in reminders
    val rounded = LocalCardCorners.current == CardCorners.ROUNDED
    val itemRadius = if (rounded) 8.dp else 2.dp
    val items = buildList<Pair<String, () -> Unit>> {
        if (recordingOn) {
            // One of a series too: cancelling it skips this showing only.
            if (recorded) add(stringResource(R.string.live_fut_cancel_rec) to { vm.cancelRecording(ch, p) })
            else add(stringResource(R.string.live_fut_record) to { vm.schedule(ch, p) })
            if (rule != null) add(stringResource(R.string.live_fut_cancel_series) to { vm.cancelSeries(rule.id) })
            else if (key != null) {
                add(stringResource(R.string.live_fut_series_all) to { vm.recordSeries(ch, p, newOnly = false) })
                add(stringResource(R.string.live_fut_series_new) to { vm.recordSeries(ch, p, newOnly = true) })
            }
        }
        if (reminded) add(stringResource(R.string.live_fut_cancel_remind) to { vm.cancelReminder(ch, p) })
        else add(stringResource(R.string.live_fut_remind) to { askNotifications(context); vm.remind(ch, p) })
        add(stringResource(R.string.live_fut_cancel) to {})
    }
    val name = ch.displayName(strip)
    MenuFrame(p.title, onDismiss = onClose, radius = if (rounded) 12.dp else 4.dp, header = {
        Row(Modifier.padding(bottom = 12.dp).testTag("futureHeader"), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp, 40.dp).clip(RoundedCornerShape(if (rounded) 5.dp else 2.dp)).background(Color(0x33FFFFFF)), contentAlignment = Alignment.Center) {
                ChannelLogo(ch, logoSource, Modifier.fillMaxSize().padding(4.dp), fontSize = 12.sp)
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(p.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    GuideMarkIcons(GuideMark.of(ch.id, p.start, marks, seriesMarks, reminders, false))
                }
                Text(listOfNotNull(name, "${dayLabel(p.start)} ${clockTime(p.start)} – ${clockTime(p.stop)}", episodeLabel(p)).joinToString("  ·  "),
                    fontSize = 13.sp, color = LocalTheme.current.colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }) { first ->
        items.forEachIndexed { i, (label, action) ->
            MenuItem(label, if (i == 0) Modifier.focusRequester(first) else Modifier, radius = itemRadius) { onClose(); action() }
        }
    }
}

/** Android 13+: reminders in the background are notifications, which need the user's OK (asked once, when one is set). */
private fun askNotifications(context: Context) {
    if (Build.VERSION.SDK_INT < 33) return
    if (context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
    var c: Context? = context
    while (c is ContextWrapper && c !is Activity) c = c.baseContext
    (c as? Activity)?.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 41)
}
