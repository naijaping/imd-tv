package org.imdtv.iptvtv.ui.live

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.MainActivity
import org.imdtv.iptvtv.data.db.CategoryEntity
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.imdtv.iptvtv.data.db.EpgLinkEntity
import org.imdtv.iptvtv.data.db.EpgSourceEntity
import org.imdtv.iptvtv.data.db.ProgrammeEntity
import org.imdtv.iptvtv.data.db.ProviderEntity
import org.imdtv.iptvtv.data.db.ProviderType
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.model.StreamFormat
import org.imdtv.iptvtv.ui.clockTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real app: Multiview from a live channel, the picker, the 2x2 grid, Back to full screen. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-xhdpi")
class MultiviewTest {
    private val half = 30 * 60_000L
    private val now = System.currentTimeMillis()
    private val base = now - now % half // the half hour on now
    val rule = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() = runBlocking {
            val app = ApplicationProvider.getApplicationContext<IptvApp>()
            runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
            val c = app.container
            c.prefs.edit { it.clear() }
            val p = c.db.providerDao().insert(ProviderEntity(name = "Test", type = ProviderType.M3U, url = "http://127.0.0.1:9/x.m3u", username = null, password = null,
                userAgent = null, streamFormat = StreamFormat.TS, epgOverrideUrls = emptyList(), lastSync = System.currentTimeMillis()))
            // The same playlist as the other app-level tests (they share one database in this process): 12 categories,
            // 60 channels; Category 1 holds Channel 1, 13, 25, 37, 49.
            c.db.categoryDao().upsert((1..12).map { CategoryEntity(id = it.toLong(), providerId = p, kind = Kind.LIVE, remoteId = "$it", name = "Category $it", sortOrder = it) })
            c.db.channelDao().upsert((1..60).map { ChannelEntity(id = it.toLong(), providerId = p, categoryId = ((it - 1) % 12 + 1).toLong(), remoteId = "$it", name = "Channel $it",
                logo = null, number = it, tvgId = null, streamUrl = "http://127.0.0.1:9/$it.ts") })
            c.db.channelDao().setEpgOffset(25, 120) // shown 2 hours later than the guide file says
            val s = c.db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "http://127.0.0.1:9/g.xml", priority = 0))
            c.db.epgDao().upsertLinks(listOf(1, 13, 25).map { EpgLinkEntity(it.toLong(), s, "x$it", manual = true) })
            fun prog(ch: Int, start: Long, title: String, season: Int? = null, ep: Int? = null) = ProgrammeEntity(sourceId = s, epgChannelKey = ProgrammeEntity.key(s, "x$ch"),
                start = start, stop = start + half, title = title, desc = null, episodeNum = null, icon = null, season = season, episode = ep)
            c.db.programmeDao().insertAll(listOf(
                prog(1, base, "Now One"), prog(1, base + half, "Drama", 1, 5), prog(1, base + 2 * half, "Drama", 1, 6),
                prog(13, base, "Now Two"), prog(13, base + half, "Film"),
                // Channel 25 at +2 h: these aired 2 h ago in the file; on the channel's clock the second is next.
                prog(25, base - 4 * half, "Now Three"), prog(25, base - 3 * half, "Late Show", 2, 1),
            ))
            c.providerRepository.setActive(p)
            c.settings.update { it.copy(startScreen = org.imdtv.iptvtv.data.settings.StartScreen.GUIDE, lastLiveChannelId = null) }
        }
        // The app-level tests share one database in this process: leave no reminders, recordings or offset behind.
        override fun after(): Unit = runBlocking {
            val c = ApplicationProvider.getApplicationContext<IptvApp>().container
            c.db.recordingDao().withStatus(*org.imdtv.iptvtv.recording.RecStatus.entries.toTypedArray()).forEach { c.db.recordingDao().delete(it.id) }
            c.db.seriesRuleDao().deleteAll()
            c.db.reminderDao().all().forEach { c.db.reminderDao().deleteId(it.id) }
            c.db.channelDao().setEpgOffset(25, null)
            c.db.recentDao().clearAll()
            c.settings.update { it.copy(topMenu = emptyList(), topMenuPreview = true, lastLiveChannelId = null) }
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
    private fun shown(text: String) = rule.onAllNodes(SemanticsMatcher("text") { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true }, true)
        .fetchSemanticsNodes().isNotEmpty()
    private fun shownContaining(text: String) = rule.onAllNodes(SemanticsMatcher("text") { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text.contains(text) } == true }, true)
        .fetchSemanticsNodes().isNotEmpty()
    private fun s(id: Int) = rule.activity.getString(id)
    private fun back() { rule.runOnUiThread { org.robolectric.shadows.ShadowDialog.getLatestDialog().onBackPressed() }; rule.waitForIdle() }
    private val c get() = ApplicationProvider.getApplicationContext<IptvApp>().container

    /** Draws the windows into PNGs for a look (not part of the checks; only with HOME_SCREENS set). */
    private fun screenshot(name: String) = runCatching {
        val dir = System.getenv("HOME_SCREENS") ?: return@runCatching
        java.io.File(dir).mkdirs()
        val views = listOfNotNull(rule.activity.window.decorView, runCatching { org.robolectric.shadows.ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView }.getOrNull())
        val main = views.first()
        val b = android.graphics.Bitmap.createBitmap(main.width, main.height, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(b)
        rule.runOnUiThread {
            main.draw(canvas)
            views.drop(1).forEach { v -> canvas.save(); canvas.translate((main.width - v.width) / 2f, (main.height - v.height) / 2f); v.draw(canvas); canvas.restore() }
        }
        java.io.File(dir, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun start() {
        val appVm = androidx.lifecycle.ViewModelProvider(rule.activity)[org.imdtv.iptvtv.ui.AppViewModel::class.java]
        waitFor(150_000) {
            if (appVm.stack.value != listOf(org.imdtv.iptvtv.ui.Screen.Live)) rule.runOnUiThread { appVm.selectTab(org.imdtv.iptvtv.ui.Tab.LIVE) }
            focused().contains("Channel ") // whichever category the last test left the guide on
        }
    }
    private val appVm get() = androidx.lifecycle.ViewModelProvider(rule.activity)[org.imdtv.iptvtv.ui.AppViewModel::class.java]
    private fun settle(ms: Long = 1_500) { val end = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < end) { rule.waitForIdle(); Thread.sleep(20) } }

    @Test fun pickChannelsWatchAndLeave() {
        start()
        val ch1 = runBlocking { c.db.channelDao().get(1)!! }
        rule.runOnUiThread { appVm.addToMulti(ch1) }
        waitFor(15_000) { appVm.stack.value.last() == org.imdtv.iptvtv.ui.Screen.MultiWatch }
        // One channel and "Add a channel" side by side; focus on the channel.
        waitFor(15_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("multiviewAdd")).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasTestTag("multiviewTile_1")).fetchSemanticsNodes().isNotEmpty())
        settle(); shotIf("multiview-one")
        press(Key.DirectionRight); press(Key.DirectionCenter) // Add a channel
        waitFor(15_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("multiviewPicker")).fetchSemanticsNodes().isNotEmpty() }
        settle(); shotIf("multiview-picker")
        // The title on one line.
        val title = rule.onAllNodes(androidx.compose.ui.test.hasTestTag("multiviewTitle")).fetchSemanticsNodes().first()
        assertTrue(with(rule.density) { title.size.height.toDp().value } < 30f)
        // Here the box reports no hardware decoders, so Multiview allows 2 (MultiviewLimits): the cap is what's checked.
        val max = org.imdtv.iptvtv.ui.MultiviewLimits.of(rule.activity, null).max
        assertEquals(2, max)
        // Selected (the playing channel), the category line, then the category's channels: Channel 1 (ticked), Channel 13.
        press(Key.DirectionDown); press(Key.DirectionDown); press(Key.DirectionDown); press(Key.DirectionDown)
        waitFor(5_000) { focused().contains("multiviewCard_13") }
        press(Key.DirectionCenter) // tick it: two
        press(Key.DirectionDown); press(Key.DirectionCenter) // a third: refused with a message
        waitFor(15_000) { shown(rule.activity.getString(org.imdtv.iptvtv.R.string.mv_max, max)) }
        // Browse another category: the selection stays, each with its own category; the playing tile isn't touched.
        waitFor(15_000) { if (!focused().contains("multiviewCategory")) press(Key.DirectionUp); focused().contains("multiviewCategory") }
        press(Key.DirectionRight)
        waitFor(15_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("multiviewCard_2")).fetchSemanticsNodes().isNotEmpty() }
        fun text(tag: String) = rule.onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().first()
            .config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty().joinToString { it.text }
        for (id in listOf(1, 13)) assertTrue(text("multiviewSelected_$id"), text("multiviewSelected_$id").contains("Category 1"))
        assertTrue(text("multiviewCard_2"), text("multiviewCard_2").contains("Category 2"))
        // The playing channel isn't added into another category's list.
        assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasTestTag("multiviewCard_1")).fetchSemanticsNodes().isEmpty())
        assertEquals(listOf(1L), appVm.multi.value.map { it.id })
        // Up to Watch in Multiview (2).
        val watch = rule.activity.getString(org.imdtv.iptvtv.R.string.mv_watch, 2)
        waitFor(15_000) { if (!focused().contains(watch)) press(Key.DirectionUp); focused().contains(watch) }
        press(Key.DirectionCenter)
        waitFor(15_000) { appVm.multi.value.size == 2 }
        waitFor(15_000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("multiviewPicker")).fetchSemanticsNodes().isEmpty() }
        // Two tiles side by side; the box's limit reached, so no Add tile.
        assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasTestTag("multiviewAdd")).fetchSemanticsNodes().isEmpty())
        assertTrue(rule.onAllNodes(androidx.compose.ui.test.hasTestTag("multiviewTile_13")).fetchSemanticsNodes().isNotEmpty())
        // Back: full screen on the focused channel, Multiview left.
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor(15_000) { (appVm.stack.value.last() as? org.imdtv.iptvtv.ui.Screen.Player)?.live == true && org.imdtv.iptvtv.ui.Screen.MultiWatch !in appVm.stack.value }
    }

    private fun shotIf(name: String) = runCatching {
        val dir = System.getenv("HOME_SCREENS") ?: return@runCatching
        val v = rule.activity.window.decorView
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
        java.io.File(dir).mkdirs()
        java.io.File(dir, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
