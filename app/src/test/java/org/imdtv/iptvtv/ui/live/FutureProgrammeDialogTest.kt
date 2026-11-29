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

/**
 * The real app on a seeded guide: OK on a programme that hasn't started opens the future-programme dialog (record,
 * series, remind me), with only what can work; a programme on now still plays; a +2 h channel uses its own clock.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-xhdpi")
class FutureProgrammeDialogTest {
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
            c.db.recentDao().clearAll() // the guide starts on the last watched channel: not one an earlier test watched
            val p = c.db.providerDao().insert(ProviderEntity(name = "Test", type = ProviderType.M3U, url = "http://127.0.0.1:9/x.m3u", username = null, password = null,
                userAgent = null, streamFormat = StreamFormat.TS, epgOverrideUrls = emptyList(), lastSync = System.currentTimeMillis()))
            // The same playlist as the other app-level tests (they share one database in this process): 12 categories,
            // 60 channels; Category 1 holds Channel 1, 13, 25, 37, 49.
            c.db.categoryDao().upsert((1..12).map { CategoryEntity(id = it.toLong(), providerId = p, kind = Kind.LIVE, remoteId = "$it", name = "Category $it", sortOrder = it) })
            c.db.channelDao().upsert((1..60).map { ChannelEntity(id = it.toLong(), providerId = p, categoryId = ((it - 1) % 12 + 1).toLong(), remoteId = "$it", name = "Channel $it",
                logo = null, number = it, tvgId = null, streamUrl = "http://127.0.0.1:9/$it.ts") })
            c.db.channelDao().setEpgOffset(25, 120) // shown 2 hours later than the guide file says
            val s = c.db.epgDao().insertSource(EpgSourceEntity(providerId = p, url = "http://127.0.0.1:9/g.xml", priority = 0))
            c.db.epgDao().upsertLinks(listOf(1, 13, 25).map { EpgLinkEntity(it.toLong(), s, "x$it", manual = true) /* kept by the app's own guide matching */ })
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
            focused().contains("Channel 1,")
        }
    }

    @Test fun okOnALaterProgrammeOpensTheDialog() {
        start()
        // Recording off (the default): only Remind me and Cancel; focus on the first.
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        waitFor(15_000) { shown(s(org.imdtv.iptvtv.R.string.live_fut_remind)) }
        assertTrue(shown(s(org.imdtv.iptvtv.R.string.live_fut_cancel)))
        assertFalse(shown(s(org.imdtv.iptvtv.R.string.live_fut_record)))
        assertTrue(shownContaining("${clockTime(base + half)} – ${clockTime(base + 2 * half)}"))
        assertTrue(shownContaining("S1 E5"))
        waitFor(15_000) { focused().contains(s(org.imdtv.iptvtv.R.string.live_fut_remind) + "|") }
        screenshot("future-recording-off")
        // Remind me: set, and the dialog now offers Cancel reminder.
        press(Key.DirectionCenter)
        waitFor(15_000) { runBlocking { c.db.reminderDao().all() }.map { it.title } == listOf("Drama") }
        waitFor(15_000) { !shown(s(org.imdtv.iptvtv.R.string.live_fut_cancel)) }
        press(Key.DirectionCenter)
        waitFor(15_000) { shown(s(org.imdtv.iptvtv.R.string.live_fut_cancel_remind)) }
        back()
        waitFor(15_000) { !shown(s(org.imdtv.iptvtv.R.string.live_fut_cancel_remind)) }

        // Recording on: all five, in order; series options because the guide gives season/episode.
        runBlocking { c.settings.update { it.copy(recordingOn = true) } }
        press(Key.DirectionCenter)
        waitFor(15_000) { shown(s(org.imdtv.iptvtv.R.string.live_fut_record)) }
        listOf(org.imdtv.iptvtv.R.string.live_fut_series_all, org.imdtv.iptvtv.R.string.live_fut_series_new, org.imdtv.iptvtv.R.string.live_fut_cancel_remind,
            org.imdtv.iptvtv.R.string.live_fut_cancel).forEach { assertTrue(s(it), shown(s(it))) }
        waitFor(15_000) { focused().contains(s(org.imdtv.iptvtv.R.string.live_fut_record) + "|") }
        press(Key.DirectionCenter) // Record this programme
        waitFor(15_000) { runBlocking { c.db.recordingDao().withStatus(org.imdtv.iptvtv.recording.RecStatus.SCHEDULED) }.map { it.programmeStart } == listOf(base + half) }
        press(Key.DirectionCenter)
        waitFor(15_000) { shown(s(org.imdtv.iptvtv.R.string.live_fut_cancel_rec)) }
        // Record series: every episode (second now): the next Drama is scheduled as part of it.
        waitFor(15_000) { focused().contains(s(org.imdtv.iptvtv.R.string.live_fut_cancel_rec) + "|") }
        press(Key.DirectionDown); press(Key.DirectionCenter)
        waitFor(15_000) { runBlocking { c.db.recordingDao().withStatus(org.imdtv.iptvtv.recording.RecStatus.SCHEDULED) }.mapNotNull { it.seriesRuleId?.let { _ -> it.programmeStart } } == listOf(base + 2 * half) }
        press(Key.DirectionCenter)
        waitFor(15_000) { shown(s(org.imdtv.iptvtv.R.string.live_fut_cancel_series)) }
        assertFalse(shown(s(org.imdtv.iptvtv.R.string.live_fut_series_all)))
        rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        screenshot("future-all-set")
        back()
        rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        screenshot("future-guide-marks")

        // A programme without series info: no series options.
        press(Key.DirectionDown)
        waitFor(15_000) { focused().contains("Channel 13,") }
        press(Key.DirectionCenter)
        waitFor(15_000) { shown(s(org.imdtv.iptvtv.R.string.live_fut_record)) }
        assertFalse(shown(s(org.imdtv.iptvtv.R.string.live_fut_series_all)))
        assertTrue(shownContaining("Film"))
        back()

        // Channel 25 at +2 h: its next programme on its own clock.
        press(Key.DirectionDown)
        waitFor(15_000) { focused().contains("Channel 25,") }
        press(Key.DirectionCenter)
        waitFor(15_000) { shown(s(org.imdtv.iptvtv.R.string.live_fut_record)) }
        assertTrue(shownContaining("${clockTime(base + half)} – ${clockTime(base + 2 * half)}"))
        assertTrue(shownContaining("S2 E1"))
        back()
    }

    @Test fun okOnNowStillPlays() {
        start()
        press(Key.DirectionCenter)
        val appVm = androidx.lifecycle.ViewModelProvider(rule.activity)[org.imdtv.iptvtv.ui.AppViewModel::class.java]
        // On now: OK plays as before (preview / full screen), no dialog.
        rule.mainClock.advanceTimeBy(1_000); rule.waitForIdle()
        assertFalse(shown(s(org.imdtv.iptvtv.R.string.live_fut_remind)))
        assertFalse(shown(s(org.imdtv.iptvtv.R.string.live_fut_cancel)))
        assertTrue(appVm.stack.value.last() is org.imdtv.iptvtv.ui.Screen.Player || appVm.stack.value.last() == org.imdtv.iptvtv.ui.Screen.Live)
    }
}
