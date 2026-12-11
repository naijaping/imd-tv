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
 * Movies in the real app (Home's seeded playlist): Home's top bar (logo, menu, the time outside it), everything on the
 * screen's start line, the category tag above the first row, the D-pad order and a hero that is never empty.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-xhdpi")
class VodTopBarTest {
    val rule = createAndroidComposeRule<MainActivity>()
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

    @Test fun moviesTopBarHeroAndOrder() {
        val appVm = androidx.lifecycle.ViewModelProvider(rule.activity)[org.imdtv.iptvtv.ui.AppViewModel::class.java]
        val vod = androidx.lifecycle.ViewModelProvider(rule.activity)[VodViewModel::class.java]
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 60_000 && appVm.stack.value.firstOrNull() is org.imdtv.iptvtv.ui.Screen.Loading) { runCatching { rule.waitUntil(250) { false } }; Thread.sleep(20) }
        rule.runOnUiThread { appVm.selectTab(org.imdtv.iptvtv.ui.Tab.MOVIES) }
        // Opening fills the hero straight away: the first poster of the first row is focused and shown.
        waitFor(60_000) { runCatching { bounds("vodHeroTitle") }.isSuccess && focused().contains("Film") }
        assertTrue(runCatching { bounds("vodHeroPlaceholder") }.isFailure)
        // Home's top bar: the logo, the menu and the time on its own (not inside the menu pill).
        val start = bounds("topLogo").left
        assertEquals(24f, start.value, .6f)
        assertTrue(bounds("topClock").left > bounds("topNav").right)
        // One start line: hero text, category tag and the focused first poster.
        for (tag in listOf("vodHeroTitle", "vodCategoryTag")) assertEquals(tag, start.value, bounds(tag).left.value, 1f)
        assertEquals(start.value, focusedBounds().left.value, 1f)
        // The category tag sits just above the first row.
        assertTrue(bounds("vodCategoryTag").bottom < focusedBounds().top)
        Thread.sleep(800); rule.waitForIdle()
        screenshot("movies-top")
        // D-pad: Up from the first row → the category tag → the search bar; Down back the same way, landing on the hero's title.
        val first = focused()
        press(Key.DirectionUp); waitFor(5_000) { focused().contains("vodCategoryTag") }
        // Focus off the rows: the hero still shows the title.
        assertTrue(runCatching { bounds("vodHeroTitle") }.isSuccess)
        // The search bar sits on the category row, right of the tag, in its style; the hero's text above both.
        assertEquals(bounds("vodCategoryTag").top.value, bounds("vodSearch").top.value, 3f)
        assertTrue(bounds("vodSearch").left > bounds("vodCategoryTag").right)
        assertTrue(bounds("vodHeroTitle").bottom < bounds("vodCategoryTag").top)
        assertTrue(has(rule.activity.getString(org.imdtv.iptvtv.R.string.vod_search_bar_movies)))
        /** Focus is in the search bar's text field (the field itself, under the bar's tag). */
        fun inSearch() = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Focused, true)).fetchSemanticsNodes()
            .any { it.config.contains(SemanticsProperties.EditableText) }
        // Right → the search bar, Left → the tag; Down → the rows; Up from the first row → whichever was focused last.
        press(Key.DirectionRight); waitFor(5_000) { inSearch() }
        press(Key.DirectionDown); waitFor(5_000) { focused() == first }
        // (Film 2 is also in the second row, where Down's hero card may be: Up again from there.)
        press(Key.DirectionUp); waitFor(5_000) { inSearch() || focused() == first }
        if (!inSearch()) { press(Key.DirectionUp); waitFor(5_000) { inSearch() } }
        press(Key.DirectionLeft); waitFor(5_000) { focused().contains("vodCategoryTag") }
        press(Key.DirectionUp); waitFor(5_000) { focused().contains("menu_") }
        press(Key.DirectionDown); waitFor(5_000) { focused().contains("vodCategoryTag") || inSearch() }
        if (inSearch()) press(Key.DirectionLeft)
        waitFor(5_000) { focused().contains("vodCategoryTag") }
        press(Key.DirectionDown); waitFor(5_000) { focused() == first }
        // Along the row the hero follows the focused poster (this row's six fit the screen: no scroll to check here).
        press(Key.DirectionRight, 3)
        fun heroIs(name: String?) = rule.onAllNodes(SemanticsMatcher("h") { n -> n.config.getOrNull(SemanticsProperties.TestTag) == "vodHeroTitle" && n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == name } == true }, true).fetchSemanticsNodes().isNotEmpty()
        waitFor(10_000) { heroIs(vod.focused.value?.name) }
        Thread.sleep(800); rule.waitForIdle()
        screenshot("movies-scrolled")
        // Search with no results: a message in the hero's place.
        rule.runOnUiThread { vod.query.value = "zzzz nothing" }
        waitFor(20_000) { runCatching { bounds("vodNoResults") }.isSuccess }
        rule.runOnUiThread { vod.query.value = "Film 5" }
        waitFor(20_000) { runCatching { bounds("vodNoResults") }.isFailure && heroIs("Film 5") }
        rule.runOnUiThread { vod.query.value = "" }
    }

    private fun focusedBounds() = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Focused, true)).fetchSemanticsNodes().first().let {
        with(rule.density) { androidx.compose.ui.unit.DpRect(it.boundsInRoot.left.toDp(), it.boundsInRoot.top.toDp(), it.boundsInRoot.right.toDp(), it.boundsInRoot.bottom.toDp()) }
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
