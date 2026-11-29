package org.imdtv.iptvtv.reminder

import org.imdtv.iptvtv.data.db.ReminderEntity
import org.imdtv.iptvtv.data.repo.GuideProgramme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReminderRulesTest {
    private val M = 60_000L
    private val start = 1_000_000_000L

    @Test fun firesAtTheStartMinusRemindMe() {
        val r = ReminderEntity(1, 5, start, "News")
        assertEquals(start, ReminderRules.fireAt(r, 0))
        assertEquals(start - M, ReminderRules.fireAt(r, 1))
        assertEquals(start - 10 * M, ReminderRules.fireAt(r, 10))
    }

    @Test fun atAppStartLaterOnesAreArmedMissedOnesFireOrGo() {
        val later = ReminderEntity(1, 5, start + 60 * M, "Later")
        val dueNow = ReminderEntity(2, 5, start, "Now") // fire time passed while the box was off; still on
        val gone = ReminderEntity(3, 5, start - REMINDER_GONE_MS, "Long gone")
        val (arm, fire, drop) = ReminderRules.onStart(listOf(later, dueNow, gone), 1, now = start)
        assertEquals(listOf(later), arm); assertEquals(listOf(dueNow), fire); assertEquals(listOf(gone), drop)
    }

    @Test fun followsAMovedProgrammeOrReportsItGone() {
        val r = ReminderEntity(1, 5, start, "Doctor Who")
        val same = GuideProgramme("Doctor Who", null, null, start, start + 60 * M)
        val moved = GuideProgramme("New: Doctor Who", null, null, start + 30 * M, start + 90 * M)
        val other = GuideProgramme("News", null, null, start, start + 30 * M)
        assertEquals(same, ReminderRules.follow(r, listOf(other, same)))
        assertEquals(moved, ReminderRules.follow(r, listOf(other, moved)))
        assertNull(ReminderRules.follow(r, listOf(other)))
        assertNull(ReminderRules.follow(r, listOf(moved.copy(start = start + 13 * 60 * M)))) // too far away to be the same showing
    }
}
