package org.imdtv.iptvtv.data.epg

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.EpgSourceEntity
import org.imdtv.iptvtv.data.db.ProgrammeEntity
import org.imdtv.iptvtv.data.db.inMemoryDb
import org.imdtv.iptvtv.data.db.insertTestProvider
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
class EpgImporterTest {
    private val server = MockWebServer()
    private lateinit var db: AppDatabase
    private val now = Instant.parse("2026-11-08T18:15:00Z").toEpochMilli()

    @Before fun setUp() { server.start(); db = inMemoryDb() }
    @After fun tearDown() { db.close(); server.shutdown() }

    private suspend fun source(path: String): EpgSourceEntity {
        val p = db.insertTestProvider()
        val id = db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = server.url(path).toString(), priority = 0))
        return db.epgDao().source(id)!!
    }

    private fun importer(sink: ((List<ProgrammeEntity>) -> Unit)? = null) =
        EpgImporter(db, OkHttpClient(), XmltvParser(), now = { now }, programmeSink = sink)

    private fun fixture() = javaClass.getResource("/xmltv/guide.xml")!!.readBytes()

    private fun gzip(bytes: ByteArray) = ByteArrayOutputStream().also { GZIPOutputStream(it).use { g -> g.write(bytes) } }.toByteArray()

    private val fmt = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC)

    private fun generated(count: Int, startMs: Long, stepMs: Long = 60_000): String = buildString {
        append("<tv><channel id=\"c\"><display-name>C</display-name></channel>")
        for (i in 0 until count) {
            val s = startMs + i * stepMs
            append("<programme start=\"${fmt.format(Instant.ofEpochMilli(s))} +0000\" stop=\"${fmt.format(Instant.ofEpochMilli(s + stepMs))} +0000\" channel=\"c\"><title>P$i</title></programme>")
        }
        append("</tv>")
    }

    @Test
    fun importsPlainFixture() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        val src = source("/guide.xml")
        val n = importer().import(src, daysToKeep = 7, pastDays = 1)
        assertEquals(3, n)
        val rows = db.programmeDao().window(listOf(ProgrammeEntity.key(src.id, "bbc1.uk")), 0, Long.MAX_VALUE)
        assertEquals(listOf("News at Six", "Regional News"), rows.map { it.title })
        val names = db.epgDao().channels(src.id).filter { it.xmltvId == "bbc1.uk" }
        assertEquals(setOf("BBC One", "BBC One HD"), names.map { it.displayName }.toSet())
        assertEquals("bbc one hd", names.single { it.displayName == "BBC One HD" }.normalisedName)
    }

    @Test
    fun asksForAFreshGuideWithThePlaylistsUserAgent() = runTest { // #76
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        val src = source("/guide.xml")
        val p = db.providerDao().get(src.providerId)!!
        db.providerDao().update(p.copy(url = server.url("/").toString(), userAgent = "Agent/1"))
        importer().import(src, daysToKeep = 7, pastDays = 1)
        val r = server.takeRequest()
        assertEquals("Agent/1", r.getHeader("User-Agent"))
        assertEquals("no-cache", r.getHeader("Cache-Control"))
    }

    @Test
    fun gzipDetected() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(gzip(fixture()))))
        val src = source("/guide.xml")
        importer().import(src, daysToKeep = 7, pastDays = 1)
        assertEquals(3, db.programmeDao().count())
    }

    @Test
    fun batchesInserts() = runTest {
        server.enqueue(MockResponse().setBody(generated(4500, now)))
        val src = source("/big.xml")
        val batches = mutableListOf<Int>()
        val dao = db.programmeDao()
        importer { batch -> batches += batch.size; dao.insertAllBlocking(batch) }.import(src, daysToKeep = 7, pastDays = 1, batchSize = 2000)
        assertEquals(4500, dao.count())
        assertEquals(listOf(2000, 2000, 500), batches)
    }

    @Test
    fun retentionWindow() = runTest {
        val day = 86_400_000L
        val old = generated(2, now - 10 * day).removeSuffix("</tv>").removePrefix("<tv>")
        val current = generated(2, now).removeSuffix("</tv>").removePrefix("<tv>").substringAfter("</channel>")
        val farFuture = generated(2, now + 9 * day).removeSuffix("</tv>").removePrefix("<tv>").substringAfter("</channel>")
        server.enqueue(MockResponse().setBody("<tv>$old$current$farFuture</tv>"))
        val src = source("/g.xml")
        val n = importer().import(src, daysToKeep = 7, pastDays = 1)
        assertEquals(2, n)
        assertEquals(2, db.programmeDao().count())
    }

    @Test
    fun replacesPreviousImport() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        val src = source("/guide.xml")
        importer().import(src, daysToKeep = 7, pastDays = 1)
        importer().import(src, daysToKeep = 7, pastDays = 1)
        assertEquals(3, db.programmeDao().count())
        assertEquals(3, db.epgDao().channels(src.id).size)
        assertEquals(now, db.epgDao().source(src.id)!!.lastFetched)
    }

    @Test
    fun channelWithoutDisplayNameKeepsItsId() = runTest {
        server.enqueue(MockResponse().setBody("<tv><channel id=\"bare.id\"/><channel id=\"empty.id\"><display-name> </display-name></channel></tv>"))
        val src = source("/g.xml")
        importer().import(src, daysToKeep = 7, pastDays = 1)
        assertEquals(setOf("bare.id", "empty.id"), db.epgDao().channels(src.id).map { it.xmltvId }.toSet())
    }

    @Test
    fun failedDownloadKeepsPreviousData() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        server.enqueue(MockResponse().setBody("<tv><programme start=\"20261108180000\" stop=\"20261108183000\" channel=\"x\"><title>T</title>"))
        val src = source("/guide.xml")
        importer().import(src, daysToKeep = 7, pastDays = 1)
        runCatching { importer().import(src, daysToKeep = 7, pastDays = 1) }
        assertEquals(3, db.programmeDao().count())
    }

    @Test
    fun guideKeepsTheOldImportUntilTheNewOneIsComplete() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        val src = source("/guide.xml")
        importer().import(src, daysToKeep = 7, pastDays = 1)
        fun shown() = db.openHelper.readableDatabase.query(
            "SELECT count(*) FROM programme p WHERE gen = (SELECT gen FROM epg_source WHERE id = p.sourceId)",
        ).use { it.moveToFirst(); it.getInt(0) }
        val seenDuringImport = mutableListOf<Int>()
        importer { batch -> db.programmeDao().insertAllBlocking(batch); seenDuringImport += shown() }
            .import(src, daysToKeep = 7, pastDays = 1, batchSize = 1)
        assertEquals(listOf(3, 3, 3), seenDuringImport) // the old 3 throughout, never a mix
        assertEquals(3, shown())
        assertEquals(3, db.programmeDao().count()) // the old generation is gone afterwards
    }

    @Test
    fun logUrlDropsCredentials() {
        assertEquals("http://h:8080/xmltv.php", EpgImporter.logUrl("http://h:8080/xmltv.php?username=alice&password=s3cret"))
        assertEquals("http://e/guide.xml.gz", EpgImporter.logUrl("http://e/guide.xml.gz"))
    }

    /**
     * The +2 h bug: a guide (half-hour programmes, the provider's 6 h back to 12 h ahead) imported with Past days = 0,
     * shown 40 minutes later on a channel at +2 h. The programme on now aired 2 h earlier on the guide's clock; it was
     * dropped at import (it had ended before the import), so the row was empty up to the import time + 2 h.
     */
    @Test
    fun positiveOffsetStillHasTheProgrammeOnNow() = runTest {
        val half = 30 * 60_000L
        server.enqueue(MockResponse().setBody(generated(36, now - 6 * 3_600_000L, half)))
        val src = source("/g.xml")
        importer().import(src, daysToKeep = 1, pastDays = 0)
        val p = src.providerId
        for (offset in listOf(120, 60, 30, 0, -60, -120)) {
            db.channelDao().upsert(listOf(org.imdtv.iptvtv.data.db.ChannelEntity(providerId = p, categoryId = null, remoteId = "ait$offset", name = "AIT",
                logo = null, number = 912, tvgId = null, streamUrl = "http://h/ait", epgOffsetMinutes = offset)))
        }
        val chans = db.channelDao().byProvider(p)
        db.epgDao().upsertLinks(chans.map { org.imdtv.iptvtv.data.db.EpgLinkEntity(it.id, src.id, "c", manual = false) })
        val shown = now + 40 * 60_000L
        val rows = org.imdtv.iptvtv.data.repo.GuideRepository(db).programmes(p, chans, shown, shown + 150 * 60_000L)
        for (ch in chans) {
            val list = rows[ch.id].orEmpty()
            assertTrue("${ch.epgOffsetMinutes}: nothing on now", list.any { it.start <= shown && shown < it.stop })
            // No holes and no overlaps across the window.
            list.zipWithNext().forEach { (a, b) -> assertEquals("${ch.epgOffsetMinutes}: gap/overlap", a.stop, b.start) }
            assertTrue(list.last().stop >= shown + 150 * 60_000L)
        }
    }

    @Test
    fun keepsTheOffsetMarginAroundTheRetentionWindow() = runTest {
        val h = 3_600_000L
        // Ended 11 h before the import (kept: a +12 h channel shows it now) and 13 h before (dropped), with Past days 0.
        val body = generated(1, now - 12 * h, h).removeSuffix("</tv>") + generated(1, now - 14 * h, h).substringAfter("</channel>")
        server.enqueue(MockResponse().setBody(body))
        importer().import(source("/m.xml"), daysToKeep = 1, pastDays = 0)
        assertEquals(1, db.programmeDao().count())
    }

    /**
     * The +2 h bug on the TV: the provider's guide starts at the moment it's downloaded. Downloaded at 13:00 it has
     * 13:00 onwards; downloaded again at 15:00 it has 15:00 onwards only, so AIT at +2 h had nothing between 15:00 and
     * 17:00. The new download now keeps the last one's earlier programmes, and its own win wherever they overlap.
     */
    @Test
    fun aDownloadStartingAtNowKeepsTheLastOnesEarlierProgrammes() = runTest {
        val half = 30 * 60_000L
        val h = 3_600_000L
        server.enqueue(MockResponse().setBody(generated(12, now - 2 * h, half)))  // the 13:00 download: P0… from 13:00
        val src = source("/g.xml")
        importer().import(src, daysToKeep = 1, pastDays = 1)
        // The 15:00 download: from 15:00 only, retitled (a changed schedule wins over the old one).
        server.enqueue(MockResponse().setBody(generated(8, now, half).replace(">P", ">New")))
        importer().import(src, daysToKeep = 1, pastDays = 1)
        val rows = db.programmeDao().window(listOf(ProgrammeEntity.key(src.id, "c")), 0, Long.MAX_VALUE)
        assertEquals(listOf("P0", "P1", "P2", "P3") + (0 until 8).map { "New$it" }, rows.map { it.title })
        rows.zipWithNext().forEach { (a, b) -> assertEquals(a.stop, b.start) } // no overlaps, no holes
        // A +2 h channel at 15:22 has the programme from 13:00 on the guide's clock.
        val p = src.providerId
        db.channelDao().upsert(listOf(org.imdtv.iptvtv.data.db.ChannelEntity(providerId = p, categoryId = null, remoteId = "ait", name = "AIT",
            logo = null, number = 912, tvgId = null, streamUrl = "http://h/ait", epgOffsetMinutes = 120)))
        val ait = db.channelDao().byProvider(p).single()
        db.epgDao().upsertLinks(listOf(org.imdtv.iptvtv.data.db.EpgLinkEntity(ait.id, src.id, "c", manual = false)))
        val shown = now + 22 * 60_000L
        val list = org.imdtv.iptvtv.data.repo.GuideRepository(db).programmes(p, listOf(ait), shown, shown + 2 * h)[ait.id].orEmpty()
        assertEquals("P0", list.first { it.start <= shown && shown < it.stop }.title)
        // Only the current generation is left in the table.
        assertEquals(rows.size, db.programmeDao().count())
    }

    /** 26 Nov: "Unable to resolve host epgshare01.online" now and then, while it resolved fine a moment later: one DNS miss is retried. */
    @Test
    fun dnsMissIsRetried() = runTest {
        server.enqueue(MockResponse().setBody(Buffer().write(fixture())))
        val src = source("/guide.xml")
        var misses = 1
        val flakyDns = object : okhttp3.Dns {
            override fun lookup(hostname: String) = if (misses-- > 0) throw java.net.UnknownHostException(hostname) else okhttp3.Dns.SYSTEM.lookup(hostname)
        }
        val n = EpgImporter(db, OkHttpClient.Builder().dns(flakyDns).build(), XmltvParser(), now = { now }).import(src, daysToKeep = 7, pastDays = 1)
        org.junit.Assert.assertTrue(n > 0)
    }

    @Test
    fun keepsACatchUpChannelsArchive() = runTest { // #75
        server.enqueue(MockResponse().setBody(generated(2, now - 3 * 86_400_000L)))
        server.enqueue(MockResponse().setBody(generated(2, now - 3 * 86_400_000L)))
        val src = source("/g.xml")
        db.channelDao().upsert(listOf(org.imdtv.iptvtv.data.db.ChannelEntity(providerId = src.providerId, categoryId = null, remoteId = "c", name = "C", logo = null,
            number = null, tvgId = null, streamUrl = "http://s/c", archiveDays = 5)))
        val ch = db.channelDao().byProvider(src.providerId).single()
        db.epgDao().upsertLinks(listOf(org.imdtv.iptvtv.data.db.EpgLinkEntity(ch.id, src.id, "c", false)))
        assertEquals(0, importer().import(src, daysToKeep = 7, pastDays = 1))
        assertEquals(2, importer().import(src, daysToKeep = 7, pastDays = 1, catchUp = true))
    }
}
