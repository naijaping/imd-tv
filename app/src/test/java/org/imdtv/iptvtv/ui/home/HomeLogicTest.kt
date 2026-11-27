package org.imdtv.iptvtv.ui.home

import org.imdtv.iptvtv.data.db.ProgressEntity
import org.imdtv.iptvtv.data.db.ReminderEntity
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.settings.AppSettings
import org.imdtv.iptvtv.data.settings.HomeRow
import org.imdtv.iptvtv.data.settings.HomeRowEntry
import org.imdtv.iptvtv.data.settings.HomeRows
import org.imdtv.iptvtv.data.settings.StartScreen
import org.imdtv.iptvtv.data.settings.TopMenu
import org.imdtv.iptvtv.data.settings.TopMenuEntry
import org.imdtv.iptvtv.ui.Screen
import org.imdtv.iptvtv.ui.startStack
import org.imdtv.iptvtv.ui.startsOnHome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLogicTest {
    @Test fun rowsOrderOnOffAndNewOnes() {
        assertEquals(HomeRow.entries.toList(), HomeRows.shown(emptyList()))
        // Saved order and on/off kept, an unknown id dropped; a row new to the app (here Sport on now) goes in its default place.
        val saved = listOf(HomeRowEntry("NEW_MOVIES"), HomeRowEntry("GONE")) + HomeRow.entries.filter { it != HomeRow.NEW_MOVIES && it != HomeRow.SPORT_ON_NOW }
            .map { HomeRowEntry(it.name, on = it != HomeRow.CONTINUE) }
        val n = HomeRows.normalized(saved)
        assertEquals(HomeRow.entries.size, n.size)
        assertEquals("NEW_MOVIES", n.first().id)
        assertEquals("SPORT_ON_NOW", n.last().id)
        assertFalse(HomeRow.CONTINUE in HomeRows.shown(saved))
        assertEquals(HomeRow.NEW_MOVIES, HomeRows.shown(saved).first())
        // Move: one place at a time, never past the ends.
        val list = HomeRows.normalized(emptyList())
        assertEquals("RECENT_CHANNELS", HomeRows.move(list, "RECENT_CHANNELS", -1).first().id)
        assertEquals(list, HomeRows.move(list, "CONTINUE", -1))
        assertEquals(list, HomeRows.decode(HomeRows.encode(list)))
    }

    @Test fun continueWatchingPicksTheNewestRowPerTitle() {
        val day = 24 * 3_600_000L; val now = 100 * day
        fun row(kind: Kind, id: Long, at: Long, done: Boolean, ep: String = "") = ProgressEntity(1, kind, id, 600_000, 3_600_000, at, done, ep)
        val rows = listOf(
            row(Kind.MOVIE, 1, now - 10, false),                  // part-way: shown
            row(Kind.MOVIE, 2, now - 20, true),                   // finished: gone
            row(Kind.SERIES, 3, now - 30, true, "e2"),            // finished an episode lately: the next is due
            row(Kind.SERIES, 3, now - 40, false, "e1"),           // older row of the same series: ignored
            row(Kind.SERIES, 4, now - 40 * day, true, "e9"),      // finished long ago: gone
        )
        assertEquals(listOf(1L, 3L), continueRows(rows, now).map { it.itemId })
        assertEquals("e2", continueRows(rows, now)[1].episode)
    }

    @Test fun remindersFallDueTwoMinutesBefore() {
        val start = 1_000_000_000L
        val r = listOf(ReminderEntity(1, 5, start, "News"), ReminderEntity(2, 6, start + 3_600_000, "Film"))
        assertNull(dueReminder(r, start - REMIND_BEFORE_MS - 1))
        assertEquals("News", dueReminder(r, start - REMIND_BEFORE_MS)?.title)
        assertEquals(start - REMIND_BEFORE_MS, nextReminderAt(r, start - 10 * 60_000))
        assertEquals(start + 3_600_000 - REMIND_BEFORE_MS, nextReminderAt(r, start))
        assertNull(dueReminder(r, start + REMINDER_GONE_MS)) // long started, nobody answered
    }

    @Test fun startScreen() {
        val s = AppSettings()
        assertTrue(startsOnHome(s.copy(startScreen = StartScreen.HOME)))
        assertFalse(startsOnHome(s.copy(startScreen = StartScreen.GUIDE)))
        assertTrue(startsOnHome(s.copy(startScreen = StartScreen.LAST, lastStartHome = true)))
        assertFalse(startsOnHome(s.copy(startScreen = StartScreen.LAST, lastStartHome = false)))
        assertEquals(listOf(Screen.Home), startStack(true, s.copy(startScreen = StartScreen.HOME), false))
        assertEquals(listOf(Screen.Live), startStack(true, s.copy(startScreen = StartScreen.HOME), false, homeAvailable = false)) // Retro, Xcube, Gamestation
        assertEquals(listOf(Screen.Live), startStack(true, s.copy(startScreen = StartScreen.GUIDE), false))
    }

    @Test fun homeGoesFirstInAnExistingMenu() {
        val ids = listOf("HOME", "SEARCH", "LIVE", "MOVIES", "SERIES", "RECORDINGS", "SETTINGS")
        assertEquals(ids, TopMenu.normalized(emptyList(), ids).map { it.id })
        val saved = listOf(TopMenuEntry("LIVE"), TopMenuEntry("SEARCH", "Find"), TopMenuEntry("MOVIES"), TopMenuEntry("SERIES"), TopMenuEntry("RECORDINGS"), TopMenuEntry("SETTINGS"))
        val n = TopMenu.normalized(saved, ids)
        assertEquals(listOf("HOME", "LIVE", "SEARCH", "MOVIES", "SERIES", "RECORDINGS", "SETTINGS"), n.map { it.id })
        assertEquals("Find", n[2].name)
    }

    @Test fun durations() {
        assertEquals("1h 15m", hm(75 * 60_000L)); assertEquals("27m", hm(27 * 60_000L)); assertEquals("2h", hm(120 * 60_000L))
    }
}
