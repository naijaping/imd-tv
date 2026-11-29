package org.imdtv.iptvtv.recording

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.insertTestProvider
import org.imdtv.iptvtv.data.epg.EpisodeFlags
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.repo.GuideProgramme
import org.imdtv.iptvtv.data.settings.AppSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Series recording and recording clashes, on the real database. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class RecordingSeriesTest {
    private lateinit var db: AppDatabase
    private val H = 3_600_000L
    private val now = 1_000_000_000L
    private var limit: Int? = 1
    private val armed = mutableListOf<Long>(); private val disarmed = mutableListOf<Long>()
    private var guide: Map<Long, List<GuideProgramme>> = emptyMap()

    @Before fun setUp() {
        db = androidx.room.Room.inMemoryDatabaseBuilder(androidx.test.core.app.ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries().setQueryExecutor { it.run() }.setTransactionExecutor { it.run() }.build()
    }
    @After fun tearDown() { db.close() }

    private fun TestScope.repo() = RecordingRepository(
        db, settings = { AppSettings(recordingOn = true, startEarlyMin = 0, endLateMin = 0) }, arm = { armed += it.id }, disarm = { disarmed += it },
        limitOf = { limit }, storedLimit = { limit }, activeProviderId = { 1L }, startService = {}, stopService = {}, stopPlayer = {},
        watching = { false }, scope = this, now = { now },
        programmes = { ch, from, to -> guide[ch.id].orEmpty().filter { it.stop > from && it.start < to } },
    )

    private suspend fun channels(): List<ChannelEntity> {
        val p = db.insertTestProvider()
        db.categoryDao().upsert(listOf(CategoryEntity(providerId = p, kind = Kind.LIVE, remoteId = "c", name = "c")))
        val cat = db.categoryDao().byRemoteIds(p, Kind.LIVE).single().id
        db.channelDao().upsert((1..2).map { ChannelEntity(providerId = p, categoryId = cat, remoteId = "$it", name = "Ch $it", logo = null,
            number = it, tvgId = null, streamUrl = "http://s/$it.ts") })
        return db.channelDao().byProvider(p).sortedBy { it.number }
    }
    private fun ep(start: Long, e: Int, flags: Int = 0, title: String = "Drama") = GuideProgramme(title, "d$e", null, start, start + H, season = 1, episode = e, flags = flags)
    private suspend fun scheduled() = db.recordingDao().withStatus(RecStatus.SCHEDULED).sortedBy { it.programmeStart }

    @Test fun everyEpisodeSchedulesAllShowingsAndLaterOnesAfterAGuideUpdate() = runTest {
        val (a, _) = channels()
        guide = mapOf(a.id to listOf(ep(now + H, 1), ep(now + 2 * H, 1, title = "News"), ep(now + 3 * H, 2)))
        val r = repo()
        r.recordSeries(a, "Ch 1", guide.getValue(a.id)[0], newOnly = false)
        assertEquals(listOf(now + H, now + 3 * H), scheduled().map { it.programmeStart })
        assertTrue(scheduled().all { it.seriesRuleId != null })
        // A guide update brings the next week's showing.
        guide = mapOf(a.id to guide.getValue(a.id) + ep(now + 26 * H, 3))
        r.refreshSeries()
        assertEquals(listOf(now + H, now + 3 * H, now + 26 * H), scheduled().map { it.programmeStart })
    }

    @Test fun newOnlySkipsRepeatsAndEpisodesAlreadyRecorded() = runTest {
        val (a, _) = channels()
        guide = mapOf(a.id to listOf(ep(now + H, 1, EpisodeFlags.REPEAT), ep(now + 2 * H, 2, EpisodeFlags.NEW), ep(now + 3 * H, 2), ep(now + 4 * H, 3)))
        repo().recordSeries(a, "Ch 1", guide.getValue(a.id)[1], newOnly = true)
        assertEquals(listOf(now + 2 * H, now + 4 * H), scheduled().map { it.programmeStart })
        assertEquals(listOf("s1e2", "s1e3"), scheduled().map { it.episodeKey })
    }

    @Test fun cancellingOneShowingKeepsItCancelledAndCancelSeriesRemovesTheRest() = runTest {
        val (a, _) = channels()
        guide = mapOf(a.id to listOf(ep(now + H, 1), ep(now + 3 * H, 2)))
        val r = repo()
        r.recordSeries(a, "Ch 1", guide.getValue(a.id)[0], newOnly = false)
        val first = scheduled().first()
        r.cancel(first.id)
        db.recordingDao().get(first.id)!!.let { assertEquals(RecStatus.SKIPPED, it.status); assertEquals("Cancelled", it.statusReason) }
        r.refreshSeries() // not scheduled again
        assertEquals(listOf(now + 3 * H), scheduled().map { it.programmeStart })
        r.cancelSeries(db.seriesRuleDao().all().single().id)
        assertTrue(scheduled().isEmpty())
        assertTrue(db.seriesRuleDao().all().isEmpty())
        assertTrue(db.recordingDao().withStatus(*RecStatus.entries.toTypedArray()).isEmpty())
    }

    @Test fun aClashAsksFirstAndRecordAnywaySchedules() = runTest {
        val (a, b) = channels()
        val r = repo()
        r.schedule(a, "Ch 1", ep(now + H, 1, title = "Match"))
        r.schedule(b, "Ch 2", ep(now + H, 1, title = "Film"))
        val q = r.prompt.value as Prompt.Clash
        assertEquals(listOf("Match"), q.with)
        assertEquals(1, scheduled().size) // nothing yet
        q.onRecord(); advanceUntilIdle()
        assertEquals(2, scheduled().size)
        limit = 2 // room for both: no question
        r.schedule(b, "Ch 2", ep(now + 5 * H, 2, title = "Film"))
        r.schedule(a, "Ch 1", ep(now + 5 * H, 2, title = "Match"))
        assertTrue(r.prompt.value is Prompt.Notice)
    }

    @Test fun seriesClashesAreAskedOnceAndSkippedOnesSayWhy() = runTest {
        val (a, b) = channels()
        guide = mapOf(b.id to listOf(ep(now + H, 1), ep(now + 3 * H, 2)))
        val r = repo()
        r.schedule(a, "Ch 1", ep(now + H, 9, title = "Match"))
        r.recordSeries(b, "Ch 2", guide.getValue(b.id)[0], newOnly = false)
        val q = r.prompt.value as Prompt.SeriesClash
        assertEquals(1, q.count); assertEquals(listOf("Match"), q.with)
        q.onSkip(); advanceUntilIdle()
        val skipped = db.recordingDao().withStatus(RecStatus.SKIPPED).single()
        assertEquals(now + H, skipped.programmeStart); assertEquals("Skipped — clashes with Match", skipped.statusReason)
        assertEquals(listOf("Match", "Drama"), scheduled().map { it.title })
        r.refreshSeries() // the skipped one isn't asked about again
        assertEquals(1, db.recordingDao().withStatus(RecStatus.SKIPPED).size)
    }

    @Test fun turningRecordingOffDropsSeriesRules() = runTest {
        val (a, _) = channels()
        guide = mapOf(a.id to listOf(ep(now + H, 1)))
        val r = repo()
        r.recordSeries(a, "Ch 1", guide.getValue(a.id)[0], newOnly = false)
        r.turnOff()
        assertTrue(db.seriesRuleDao().all().isEmpty())
    }
}
