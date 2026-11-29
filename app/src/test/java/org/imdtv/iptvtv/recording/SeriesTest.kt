package org.imdtv.iptvtv.recording

import org.imdtv.iptvtv.data.db.SeriesRuleEntity
import org.imdtv.iptvtv.data.epg.EpisodeFlags
import org.imdtv.iptvtv.data.repo.GuideProgramme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeriesTest {
    private val H = 3_600_000L
    private fun p(title: String, start: Long, season: Int? = null, ep: Int? = null, id: String? = null, flags: Int = 0, desc: String? = null, num: String? = null) =
        GuideProgramme(title, desc, num, start, start + H, seriesId = id, season = season, episode = ep, flags = flags)
    private fun rule(key: String, newOnly: Boolean) = SeriesRuleEntity(1, 1, 5, "BBC One", key, "x", newOnly, 0)

    @Test fun seriesNeedsAnIdOrEpisodeInfo() {
        assertEquals("id:dd:123", Series.keyOf(p("Doctor Who", 0, id = "dd:123")))
        assertEquals("t:doctor who", Series.keyOf(p("New: Doctor  Who", 0, 1, 2)))
        assertEquals("t:doctor who", Series.keyOf(p("Doctor Who", 0, num = "S01E02")))
        assertNull(Series.keyOf(p("The Film", 0))) // a one-off: no Record series
    }

    @Test fun matchingByIdOrTitle() {
        assertTrue(Series.matches("id:dd:123", p("Renamed", 0, id = "dd:123")))
        assertFalse(Series.matches("id:dd:123", p("Doctor Who", 0, id = "dd:999")))
        assertTrue(Series.matches("t:doctor who", p("New: Doctor Who", 0))) // a showing without episode info still matches by title
        assertFalse(Series.matches("t:doctor who", p("Doctor Who Confidential", 0)))
    }

    @Test fun newMeansMarkedNewOrNotARepeat() {
        assertTrue(Series.isNew(p("A", 0, flags = EpisodeFlags.NEW)))
        assertTrue(Series.isNew(p("New: A", 0, flags = EpisodeFlags.REPEAT)))
        assertTrue(Series.isNew(p("A", 0))) // no previously-shown
        assertFalse(Series.isNew(p("A", 0, flags = EpisodeFlags.REPEAT)))
    }

    @Test fun episodeKeys() {
        assertEquals("s2e5", Series.episodeKey(p("A", 0, 2, 5)))
        assertEquals(Series.episodeKey(p("New: A", 0, desc = "Plot.")), Series.episodeKey(p("A", 5, desc = " plot. ")))
        assertNull(Series.episodeKey(p("A", 0)))
    }

    @Test fun everyEpisodePlansAllFutureShowingsNotTaken() {
        val list = listOf(p("A", -H, 1, 1), p("A", H, 1, 1), p("B", 2 * H, 1, 1), p("A", 3 * H, 1, 2), p("A", 4 * H, 1, 3))
        val plan = Series.plan(rule("t:a", false), list, taken = setOf(4 * H), recordedEpisodes = emptySet(), now = 0)
        assertEquals(listOf(H, 3 * H), plan.map { it.start })
    }

    @Test fun newOnlySkipsRepeatsAndEpisodesAlreadyRecorded() {
        val list = listOf(
            p("A", H, 1, 1, flags = EpisodeFlags.REPEAT),   // a repeat
            p("A", 2 * H, 1, 2),                            // recorded before
            p("A", 3 * H, 1, 3, flags = EpisodeFlags.NEW),  // new
            p("A", 4 * H, 1, 3),                            // the same episode again: once is enough
            p("A", 5 * H),                                  // nothing to tell it by: recorded
        )
        val plan = Series.plan(rule("t:a", true), list, emptySet(), recordedEpisodes = setOf("s1e2"), now = 0)
        assertEquals(listOf(3 * H, 5 * H), plan.map { it.start })
    }

    @Test fun clashCountsOtherChannelsAgainstTheLimit() {
        fun rec(ch: Long, s: Long, e: Long, t: String) = RecordingEntity(providerId = 1, channelId = ch, channelName = "", channelLogo = null, title = t,
            description = null, scheduledStart = s, scheduledEnd = e, programmeStart = s)
        val others = listOf(rec(2, 0, 2 * H, "Match"), rec(5, 0, H, "Same channel"))
        assertEquals(listOf("Match"), clashesWith(H, 2 * H, 5, others, limit = 1))
        assertEquals(listOf("Match"), clashesWith(H, 2 * H, 5, others, limit = null)) // unknown: taken as 1
        assertTrue(clashesWith(H, 2 * H, 5, others, limit = 2).isEmpty())
        assertTrue(clashesWith(2 * H, 3 * H, 5, others, limit = 1).isEmpty()) // back to back: no overlap
        val two = listOf(rec(2, 0, 2 * H, "X"), rec(3, H, 3 * H, "Y"))
        assertEquals(listOf("X", "Y"), clashesWith(H, 2 * H, 5, two, limit = 2))
    }
}
