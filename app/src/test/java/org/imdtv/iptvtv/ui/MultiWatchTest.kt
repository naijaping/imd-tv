package org.imdtv.iptvtv.ui

import org.imdtv.iptvtv.data.db.ChannelEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #65 Multi-Watch: four channels at most, each once; leaving for a tile's channel drops a stale live player. */
class MultiWatchTest {
    private fun ch(id: Long) = ChannelEntity(id = id, providerId = 1, categoryId = null, remoteId = "$id", name = "c$id", logo = null, number = null, tvgId = null, streamUrl = "u$id")

    @Test fun addsOnceAndAFifthReplacesTheLast() {
        var l = emptyList<ChannelEntity>()
        for (i in 1L..4) l = withMulti(l, ch(i))
        assertEquals(listOf(1L, 2, 3, 4), l.map { it.id })
        assertEquals(l, withMulti(l, ch(2)))
        assertEquals(listOf(1L, 2, 3, 5), withMulti(l, ch(5)).map { it.id })
    }

    /** Multiview: 16:9 tiles on screen, none over another; one or two side by side, three or four in a 2×2 grid; centred. */
    @Test fun tilesFitTheScreen() {
        for ((w, h) in listOf(960f to 540f, 1280f to 720f)) for (n in 1..4) {
            val r = (0 until n).map { multiviewRect(it, n, w, h) }
            assertTrue(r.all { it.x >= 0 && it.y >= 0 && it.x + it.w <= w + .1f && it.y + it.h <= h + .1f })
            assertTrue(r.all { kotlin.math.abs(it.w / it.h - 16f / 9) < .01f })
            for (a in r.indices) for (b in r.indices) if (a < b)
                assertTrue(r[a].x + r[a].w <= r[b].x || r[b].x + r[b].w <= r[a].x || r[a].y + r[a].h <= r[b].y || r[b].y + r[b].h <= r[a].y)
        }
        // Two: one row, same top. Three and four: two rows.
        assertEquals(multiviewRect(0, 2, 960f, 540f).y, multiviewRect(1, 2, 960f, 540f).y)
        assertTrue(multiviewRect(2, 3, 960f, 540f).y > multiviewRect(0, 3, 960f, 540f).y)
        // Centred: equal space left and right.
        multiviewRect(1, 2, 960f, 540f).let { assertEquals(multiviewRect(0, 2, 960f, 540f).x, 960f - it.x - it.w, .1f) }
    }

    @Test fun leavingFromFullScreenGoesBackToTheGuide() {
        assertEquals(listOf(Screen.Live), leftMulti(listOf(Screen.Live, Screen.Player("A", live = true), Screen.MultiWatch)))
        assertEquals(listOf(Screen.Live), leftMulti(listOf(Screen.Live, Screen.MultiWatch)))
        assertEquals(listOf(Screen.Player("A", live = true)), leftMulti(listOf(Screen.Player("A", live = true), Screen.MultiWatch))) // never empty
    }
}
