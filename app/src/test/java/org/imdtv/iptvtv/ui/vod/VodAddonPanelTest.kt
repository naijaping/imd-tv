package org.imdtv.iptvtv.ui.vod

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import androidx.datastore.preferences.core.edit
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.MainActivity
import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.EpgLinkEntity
import org.imdtv.iptvtv.data.db.EpgSourceEntity
import org.imdtv.iptvtv.data.db.FavouriteEntity
import org.imdtv.iptvtv.data.db.MovieEntity
import org.imdtv.iptvtv.data.db.ProgrammeEntity
import org.imdtv.iptvtv.data.db.ProgressEntity
import org.imdtv.iptvtv.data.db.ProviderEntity
import org.imdtv.iptvtv.data.db.ProviderType
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.model.StreamFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Movies' categories panel with two add-ons (a local server): Cinemeta answers, Nuvio is offline. Its groups, catalogs
 * and genres; the preview while resting on one; picking a catalog, a genre and All; the choice remembered.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-xhdpi")
class VodAddonPanelTest {
    val rule = createAndroidComposeRule<MainActivity>()
    private val server = okhttp3.mockwebserver.MockWebServer()
    private val asked = mutableListOf<String>()
    private fun res(name: String) = javaClass.getResource("/addons/$name")!!.readText()
    @org.junit.After fun stopServer() { runCatching { server.shutdown() } }
    private val now = System.currentTimeMillis()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() = runBlocking {
            val app = ApplicationProvider.getApplicationContext<IptvApp>()
            // A TV box isn't in touch mode (Robolectric starts in it, where nothing takes focus before a key press).
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
            runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
            val c = app.container
            // The settings store is shared by the tests in this process: start from a new install's (no last category, channel…).
            c.prefs.edit { it.clear() }
            // Recordings other app-level tests scheduled (shared process): Home here has no Recordings row.
            c.db.openHelper.writableDatabase.execSQL("DELETE FROM recording")
            val p = c.db.providerDao().insert(ProviderEntity(name = "Test", type = ProviderType.M3U, url = "http://127.0.0.1:9/x.m3u", username = null, password = null,
                userAgent = null, streamFormat = StreamFormat.TS, epgOverrideUrls = emptyList(), lastSync = now))
            c.db.categoryDao().upsert(listOf(CategoryEntity(id = 1, providerId = p, kind = Kind.LIVE, remoteId = "1", name = "UK Entertainment"),
                CategoryEntity(id = 2, providerId = p, kind = Kind.LIVE, remoteId = "2", name = "UK Sports", sortOrder = 1),
                CategoryEntity(id = 3, providerId = p, kind = Kind.MOVIE, remoteId = "3", name = "Films")))
            c.db.channelDao().upsert((1..12).map { ChannelEntity(id = it.toLong(), providerId = p, categoryId = if (it > 8) 2 else 1, remoteId = "$it",
                name = if (it > 8) "Sport $it" else "Channel $it", logo = null, number = it, tvgId = null, streamUrl = "http://127.0.0.1:9/$it.ts") })
            (1..8).forEach { c.db.favouriteDao().add(FavouriteEntity(p, Kind.LIVE, it.toLong(), now - it)) }
            listOf(3L, 4L).forEach { c.db.recentDao().record(p, it, now - it * 1000) }
            // A guide: half-hour programmes around now for every channel.
            val s = c.db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "http://127.0.0.1:9/g.xml", priority = 0))
            c.db.epgDao().upsertLinks((1..12).map { EpgLinkEntity(it.toLong(), s, "x$it", manual = false) })
            val half = 30 * 60_000L; val base = now - now % half - half
            c.db.programmeDao().insertAll((1..12).flatMap { ch -> (0 until 6).map { i -> ProgrammeEntity(sourceId = s, epgChannelKey = ProgrammeEntity.key(s, "x$ch"),
                start = base + i * half, stop = base + (i + 1) * half, title = "Show $ch.$i", desc = "About show $ch.$i", episodeNum = null, icon = null) } })
            c.db.movieDao().upsert((1..6).map { MovieEntity(id = it.toLong(), providerId = p, categoryId = 3, remoteId = "m$it", name = "Film $it", poster = null,
                year = 2020 + it, rating = null, streamUrl = "http://127.0.0.1:9/m$it.mp4", addedAt = it.toLong()) })
            c.db.progressDao().upsert(ProgressEntity(p, Kind.MOVIE, 2, 40 * 60_000L, 120 * 60_000L, now - 1000, false, title = "Film 2"))
            c.db.progressDao().upsert(ProgressEntity(VodViewModel.ADDONS_PROVIDER, Kind.MOVIE, VodViewModel.addonItemId(Kind.MOVIE, "tt1"), 10 * 60_000L,
                100 * 60_000L, now - 5000, false, title = "Addon Film", remoteId = "tt1"))
            c.providerRepository.setActive(p)
            // Add-ons: Cinemeta answers; Nuvio's catalogs fail (offline).
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                    val path = request.requestUrl!!.encodedPath
                    synchronized(asked) { asked += path }
                    return if (path.startsWith("/cine/catalog/movie/")) okhttp3.mockwebserver.MockResponse().setHeader("Content-Type", "application/json").setBody(res("cinemeta_catalog.json"))
                        else okhttp3.mockwebserver.MockResponse().setResponseCode(500)
                }
            }
            runCatching { server.start() }
            c.prefs.edit { it.remove(androidx.datastore.preferences.core.stringPreferencesKey("stremio_addons")) }
            for ((file, dir) in listOf("cinemeta_manifest.json" to "cine", "nuvio_manifest.json" to "nuvio")) {
                val raw = res(file); val url = server.url("/$dir/manifest.json").toString()
                c.addons.install(org.imdtv.iptvtv.data.source.StremioAddon.of(url, org.imdtv.iptvtv.data.source.xtreamJson().parseToJsonElement(raw)), raw)
            }
            app.getSharedPreferences("vod_categories", android.content.Context.MODE_PRIVATE).edit().clear().commit()
            // Seeded before the first start, so it reads as an existing install (TV guide): Home picked as in Settings.
            c.settings.update { it.copy(lastLiveChannelId = null, startScreen = org.imdtv.iptvtv.data.settings.StartScreen.HOME) }
        }
    }).around(rule)

    private fun focused(): String = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Focused, true)).fetchSemanticsNodes()
        .joinToString { n -> (n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: "") + "|" + (n.config.getOrNull(SemanticsProperties.TestTag) ?: "") }

    private fun waitFor(ms: Long, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (runCatching(cond).getOrDefault(false)) return
            runCatching { rule.waitUntil(250) { cond() } }
            Thread.sleep(20)
        }
        assertTrue("timed out; focus: ${focused()}", cond())
    }

    private fun press(k: Key, times: Int = 1) = repeat(times) { rule.onAllNodes(isRoot()).onLast().performKeyInput { pressKey(k) }; rule.waitForIdle() }
    private fun has(text: String) = rule.onAllNodes(SemanticsMatcher("t") { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }, true)
        .fetchSemanticsNodes().isNotEmpty()
    /** A card of the row whose keys start with [prefix] is on screen (the row has loaded). */
    private fun loaded(prefix: String) = rule.onAllNodes(SemanticsMatcher("c") { n -> n.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("card_$prefix") == true }, true)
        .fetchSemanticsNodes().isNotEmpty()
    /** Down once the next row's cards are there (a row still loading shows placeholders, which take no focus). */
    private fun downTo(prefix: String) { waitFor(30_000) { loaded(prefix) }; press(Key.DirectionDown); waitFor(20_000) { focused().contains("card_$prefix") } }
    private fun tagLeft(tag: String) = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, tag), true).fetchSemanticsNodes().first().let {
        rule.onNode(SemanticsMatcher("id") { n -> n.id == it.id }, true).getUnclippedBoundsInRoot().left }

    private fun bounds(tag: String) = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, tag), true).fetchSemanticsNodes().first().let {
        rule.onNode(SemanticsMatcher("id") { n -> n.id == it.id }, true).getUnclippedBoundsInRoot() }

    @Test fun addonCatalogsAndGenresInThePanel() {
        val appVm = androidx.lifecycle.ViewModelProvider(rule.activity)[org.imdtv.iptvtv.ui.AppViewModel::class.java]
        val vod = androidx.lifecycle.ViewModelProvider(rule.activity)[VodViewModel::class.java]
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 60_000 && appVm.stack.value.firstOrNull() is org.imdtv.iptvtv.ui.Screen.Loading) { runCatching { rule.waitUntil(250) { false } }; Thread.sleep(20) }
        rule.runOnUiThread { appVm.selectTab(org.imdtv.iptvtv.ui.Tab.MOVIES) }
        waitFor(60_000) { focused().contains("|") && focused() != "|" }
        // The offline add-on's rows say so; Cinemeta's load.
        waitFor(30_000) { vod.addonGroups.value.size == 2 }
        // Left from a row's first poster: the panel, with an add-on group per add-on and Cinemeta's catalogs.
        press(Key.DirectionLeft)
        waitFor(10_000) { has("Cinemeta") && has("Popular") && has("Featured") }
        // Cinemeta's New lists only by year: a Genres-style section, not a choice of its own.
        fun downTo(text: String) = waitFor(20_000) { if (!focused().startsWith("$text|") && !focused().startsWith("$text,")) press(Key.DirectionDown); focused().startsWith(text) }
        downTo("Popular")
        // Resting on it shows it behind the panel (the panel stays open).
        waitFor(10_000) { vod.addonPick.value?.label == "Cinemeta · Popular" }
        waitFor(20_000) { runCatching { bounds("vodAddonGrid") }.isSuccess }
        assertTrue(has("Cinemeta"))
        Thread.sleep(800); rule.waitForIdle(); screenshot("vod-addon-panel")
        // Right picks it and closes the panel; the label says it; the hero shows its first title.
        press(Key.DirectionRight)
        waitFor(10_000) { !has("Featured") || runCatching { bounds("vodCategoryTag") }.isSuccess }
        waitFor(10_000) { rule.onAllNodes(SemanticsMatcher("t") { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains("Cinemeta · Popular") } == true }, true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(synchronized(asked) { asked.any { it == "/cine/catalog/movie/top.json" } })
        // Remembered per tab: Shows and back to Movies keeps it.
        rule.runOnUiThread { vod.setKind(Kind.SERIES); vod.setKind(Kind.MOVIE) }
        waitFor(5_000) { vod.addonPick.value?.label == "Cinemeta · Popular" }
        // A genre: Popular filtered by Action (the groups are Movies' again once the tab switch has settled).
        waitFor(5_000) { vod.addonGroups.value.firstOrNull()?.catalogs?.firstOrNull()?.kind == Kind.MOVIE }
        val g = vod.addonGroups.value.first()
        rule.runOnUiThread { vod.pickAddon(AddonPick.catalog(g, g.catalogs.first(), "Action")) }
        waitFor(10_000) { synchronized(asked) { asked.any { it == "/cine/catalog/movie/top/genre=Action.json" } } }
        waitFor(10_000) { rule.onAllNodes(SemanticsMatcher("t") { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains("Cinemeta · Popular · Action") } == true }, true).fetchSemanticsNodes().isNotEmpty() }
        // The offline add-on, chosen: "Couldn't load", the rest carries on.
        val nuvio = vod.addonGroups.value[1]
        rule.runOnUiThread { vod.pickAddon(AddonPick.catalog(nuvio, nuvio.catalogs.first { !it.needsGenre })) }
        waitFor(20_000) { runCatching { bounds("vodAddonFailed") }.isSuccess }
        // All: back to the home rows.
        rule.runOnUiThread { vod.pickAddon(null) }
        waitFor(10_000) { vod.addonPick.value == null && runCatching { bounds("vodAddonFailed") }.isFailure }
    }

    /** Back as the remote's (test key input doesn't reach the activity's Back handling). */
    private fun back() { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle() }

    /** Draws the window into a PNG for a look (not part of the checks). */
    private fun screenshot(name: String) = runCatching {
        val dir = System.getenv("HOME_SCREENS") ?: return@runCatching
        val v = rule.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(Canvas(b)) }
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
