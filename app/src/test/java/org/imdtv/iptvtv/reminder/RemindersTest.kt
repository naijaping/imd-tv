package org.imdtv.iptvtv.reminder

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.insertTestProvider
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.repo.GuideProgramme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class RemindersTest {
    private lateinit var db: AppDatabase
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val M = 60_000L
    private var now = 1_000_000_000L
    private var front = false
    private var before = 1
    private var guide: List<GuideProgramme> = emptyList()

    @Before fun setUp() {
        db = androidx.room.Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    }
    @After fun tearDown() { db.close() }

    private fun reminders() = Reminders(context, db, beforeMin = { before }, programmes = { _, from, to -> guide.filter { it.stop > from && it.start < to } },
        inFront = { front }, now = { now })

    private suspend fun channel(): ChannelEntity {
        val p = db.insertTestProvider()
        db.categoryDao().upsert(listOf(CategoryEntity(providerId = p, kind = Kind.LIVE, remoteId = "c", name = "c")))
        val cat = db.categoryDao().byRemoteIds(p, Kind.LIVE).single().id
        db.channelDao().upsert(listOf(ChannelEntity(providerId = p, categoryId = cat, remoteId = "1", name = "BBC One", logo = null, number = 1, tvgId = null, streamUrl = "http://s/1.ts")))
        return db.channelDao().byProvider(p).single()
    }
    private fun alarms() = shadowOf(context.getSystemService(AlarmManager::class.java))
    private fun prog(start: Long, title: String = "Doctor Who") = GuideProgramme(title, null, null, start, start + 60 * M)

    @Test fun addArmsAnAlarmRemindMeBeforeTheStart() = runTest {
        val ch = channel(); val r = reminders()
        r.add(ch, "BBC One", prog(now + 30 * M))
        assertEquals(now + 29 * M, alarms().nextScheduledAlarm!!.triggerAtTime)
        assertTrue(r.isSet(ch.id, now + 30 * M))
        r.remove(ch.id, now + 30 * M)
        assertNull(alarms().nextScheduledAlarm)
        assertFalse(r.isSet(ch.id, now + 30 * M))
    }

    @Test fun firingInFrontPopsUpElseNotifies() = runTest {
        val ch = channel(); val r = reminders()
        r.add(ch, "BBC One", prog(now + 30 * M))
        val id = db.reminderDao().all().single().id
        now += 30 * M; front = true
        r.fire(id)
        assertEquals("Doctor Who", r.due.value?.title)
        assertEquals("Doctor Who starts now on BBC One", r.text(r.due.value!!))
        assertTrue(db.reminderDao().all().isEmpty()) // fires once
        r.due.value = null
        r.add(ch, "BBC One", prog(now + 60 * M, "News"))
        front = false; now += 59 * M
        r.fire(db.reminderDao().all().single().id)
        assertNull(r.due.value)
        val n = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.single()
        assertEquals("News starts at ${org.imdtv.iptvtv.ui.clockTime(now + M)} on BBC One", shadowOf(n).contentTitle)
    }

    @Test fun afterARestartAlarmsAreSetAgainAndMissedOnesFire() = runTest {
        val ch = channel(); val r = reminders()
        r.add(ch, "BBC One", prog(now + 30 * M, "Later"))
        r.add(ch, "BBC One", prog(now + 5 * M, "Soon"))
        now += 10 * M // the box was off past Soon's reminder; Soon is on
        front = true
        val fresh = reminders() // a new process
        fresh.rearm()
        assertEquals("Soon", fresh.due.value?.title)
        assertEquals(listOf("Later"), db.reminderDao().all().map { it.title })
        assertEquals(now + 19 * M, alarms().nextScheduledAlarm!!.triggerAtTime)
    }

    @Test fun aMovedProgrammeTakesItsReminderAlongAndAGoneOneIsMarked() = runTest {
        val ch = channel(); val r = reminders()
        r.add(ch, "BBC One", prog(now + 60 * M))
        guide = listOf(prog(now + 90 * M), prog(now + 30 * M, "News"))
        r.afterGuideUpdate()
        db.reminderDao().all().single().let { assertEquals(now + 90 * M, it.programmeStart); assertFalse(it.mayHaveChanged) }
        assertEquals(now + 89 * M, alarms().nextScheduledAlarm!!.triggerAtTime)
        guide = listOf(prog(now + 30 * M, "News"))
        r.afterGuideUpdate()
        db.reminderDao().all().single().let { assertTrue(it.mayHaveChanged); assertEquals(now + 90 * M, it.programmeStart) }
    }
}
