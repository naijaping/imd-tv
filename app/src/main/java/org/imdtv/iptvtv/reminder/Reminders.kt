package org.imdtv.iptvtv.reminder

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.MainActivity
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.ReminderEntity
import org.imdtv.iptvtv.data.repo.GuideProgramme
import org.imdtv.iptvtv.recording.Series
import org.imdtv.iptvtv.ui.clockTime

/** Settings › Reminders › Remind me: minutes before the start (0 = at the start). */
val REMIND_BEFORE = listOf(0, 1, 5, 10)

/** A reminder nobody saw is dropped this long after its programme started (the box was off, say). */
const val REMINDER_GONE_MS = 30 * 60_000L

/** Rules kept apart from Android so they can be tested. */
object ReminderRules {
    /** When [r]'s alarm goes off with Remind me [beforeMin]. */
    fun fireAt(r: ReminderEntity, beforeMin: Int): Long = r.programmeStart - beforeMin * 60_000L

    /** What to do at app start (boot, update, a fresh process): (arm later, fire now, drop). */
    fun onStart(rows: List<ReminderEntity>, beforeMin: Int, now: Long): Triple<List<ReminderEntity>, List<ReminderEntity>, List<ReminderEntity>> {
        val (gone, kept) = rows.partition { it.programmeStart + REMINDER_GONE_MS <= now }
        val (later, due) = kept.partition { fireAt(it, beforeMin) > now }
        return Triple(later, due, gone)
    }

    /**
     * After a guide update, [r]'s programme among its channel's [progs] (around the saved time): the same start and
     * title; else the same title nearest in time within 12 hours (it moved); else null (gone or renamed).
     */
    fun follow(r: ReminderEntity, progs: List<GuideProgramme>): GuideProgramme? {
        val t = Series.normTitle(r.title)
        progs.firstOrNull { it.start == r.programmeStart && Series.normTitle(it.title) == t }?.let { return it }
        return progs.filter { Series.normTitle(it.title) == t && kotlin.math.abs(it.start - r.programmeStart) <= MOVE_WINDOW }
            .minByOrNull { kotlin.math.abs(it.start - r.programmeStart) }
    }

    const val MOVE_WINDOW = 12 * 3_600_000L
}

/**
 * Programme reminders. Each has one alarm (exact where Android allows, else a slightly late one) at the start minus
 * Remind me. When it goes off with the app in front, [due] pops it up (Watch now / Dismiss); otherwise a notification
 * opens the app on the channel. Alarms are set again at every app start (boot and updates clear them), so they survive
 * restarts and reboots. No polling: nothing runs between alarms.
 */
class Reminders(
    private val context: Context,
    private val db: AppDatabase,
    private val beforeMin: suspend () -> Int,
    /** [ch]'s programmes in [from, to), offset-corrected as the guide shows them. */
    private val programmes: suspend (ChannelEntity, Long, Long) -> List<GuideProgramme>,
    private val inFront: () -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.reminderDao()
    private val alarms by lazy { context.getSystemService(AlarmManager::class.java) }

    /** The reminder popping up now (app in front); the popup clears it. */
    val due = MutableStateFlow<ReminderEntity?>(null)

    fun observe() = dao.observeAll()

    suspend fun isSet(channelId: Long, start: Long) = dao.find(channelId, start) != null

    suspend fun add(ch: ChannelEntity, channelName: String, p: GuideProgramme) {
        if (dao.find(ch.id, p.start) != null) return
        val r = ReminderEntity(channelId = ch.id, programmeStart = p.start, programmeStop = p.stop, title = p.title, channelName = channelName)
        arm(r.copy(id = dao.insert(r)))
    }

    suspend fun remove(channelId: Long, start: Long) {
        val r = dao.find(channelId, start) ?: return
        alarms.cancel(intent(r.id))
        dao.deleteId(r.id)
    }

    private suspend fun arm(r: ReminderEntity) {
        val at = ReminderRules.fireAt(r, beforeMin())
        if (at <= now()) fire(r.id) else setAlarm(alarms, at, intent(r.id))
    }

    /** At app start, and when Remind me changes: every alarm set again; ones missed while the box was off fire now. */
    suspend fun rearm() {
        val (later, due, gone) = ReminderRules.onStart(dao.all(), beforeMin(), now())
        gone.forEach { dao.deleteId(it.id) }
        later.forEach { alarms.cancel(intent(it.id)); arm(it) }
        due.forEach { fire(it.id) }
    }

    /** The alarm: pop up (app in front) or notify; the row goes (a reminder fires once). */
    suspend fun fire(id: Long) {
        val r = dao.get(id) ?: return
        alarms.cancel(intent(id)) // fired early (app start after a missed one): its alarm mustn't fire it again
        dao.deleteId(id)
        if (r.programmeStart + REMINDER_GONE_MS <= now()) return
        if (inFront()) due.value = r else notify(r)
    }

    /** After a guide update: a reminder follows its programme when it moved; one the guide no longer has is marked. */
    suspend fun afterGuideUpdate() {
        for (r in dao.all()) {
            val ch = db.channelDao().get(r.channelId) ?: continue
            val progs = programmes(ch, r.programmeStart - ReminderRules.MOVE_WINDOW, r.programmeStart + ReminderRules.MOVE_WINDOW)
            if (progs.isEmpty()) continue // no guide for this channel or time: nothing to compare with
            val p = ReminderRules.follow(r, progs)
            when {
                p == null -> if (!r.mayHaveChanged) dao.update(r.copy(mayHaveChanged = true))
                p.start != r.programmeStart || p.stop != r.programmeStop || r.mayHaveChanged -> {
                    val moved = r.copy(programmeStart = p.start, programmeStop = p.stop, title = p.title, mayHaveChanged = false)
                    if (dao.find(r.channelId, p.start)?.takeIf { it.id != r.id } != null) { alarms.cancel(intent(r.id)); dao.deleteId(r.id); continue }
                    dao.update(moved)
                    alarms.cancel(intent(r.id))
                    arm(moved)
                }
            }
        }
    }

    /** Text for the popup and the notification: "starts now" at (or past) the start, else its time. */
    fun text(r: ReminderEntity): String {
        val name = r.channelName.ifEmpty { "" }
        return if (r.programmeStart - now() <= 30_000L) context.getString(R.string.live_rem_starts_now, r.title, name)
            else context.getString(R.string.live_rem_starts_at, r.title, clockTime(r.programmeStart), name)
    }

    private fun notify(r: ReminderEntity) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.live_rem_channel_name), NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(context, r.channelId.toInt(), Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_WATCH_CHANNEL, r.channelId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        @Suppress("DEPRECATION")
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL) else Notification.Builder(context).setPriority(Notification.PRIORITY_HIGH))
            .setSmallIcon(R.drawable.ic_reminder).setContentTitle(text(r)).setContentText(context.getString(R.string.live_rem_open))
            .setContentIntent(open).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER).build()
        // Android 13+: without the notification permission Android drops it (the guide asks for it when a reminder is set).
        runCatching { nm.notify(NOTIFY_BASE + r.id.toInt(), n) }.onFailure { Log.w(TAG, "reminder notification failed: $it") }
    }

    private fun intent(id: Long): PendingIntent = PendingIntent.getBroadcast(context, id.toInt(),
        Intent(ReminderReceiver.ACTION_FIRE).setClass(context, ReminderReceiver::class.java).putExtra(ReminderReceiver.EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    companion object {
        const val EXTRA_WATCH_CHANNEL = "org.imdtv.iptvtv.WATCH_CHANNEL"
        private const val CHANNEL = "reminders"
        private const val NOTIFY_BASE = 5000
        private const val TAG = "IptvReminder"
    }
}

/**
 * An alarm at [at] that wakes the box: exact when Android allows it (USE_EXACT_ALARM on 13+, SCHEDULE_EXACT_ALARM on
 * 12–12L once the user allows it), else a non-exact one that may be a few minutes late. Android 7.1–11 need nothing.
 */
fun setAlarm(alarms: AlarmManager, at: Long, pi: PendingIntent) {
    val exact = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()
    try {
        if (exact) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    } catch (e: SecurityException) { // exact alarms taken away meanwhile
        Log.w("IptvAlarm", "exact alarm refused; using an inexact one")
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }
}

/** A reminder's alarm (set again at app start by [Reminders.rearm]). */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = (context.applicationContext as IptvApp).container
        val id = intent.getLongExtra(EXTRA_ID, -1L)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { c.reminders.fire(id) } catch (e: Exception) { Log.w("IptvReminder", "reminder alarm failed: $e") } finally { pending.finish() }
        }
    }

    companion object {
        const val ACTION_FIRE = "org.imdtv.iptvtv.reminder.FIRE"
        const val EXTRA_ID = "id"
    }
}
