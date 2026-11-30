package org.imdtv.iptvtv.ui.live

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.imdtv.iptvtv.data.repo.GuideProgramme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-xhdpi")
class PlayerOsdTest {
    val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @get:Rule val chain: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(object : org.junit.rules.ExternalResource() {
        override fun before() {
            val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
            org.robolectric.Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app, androidx.activity.ComponentActivity::class.java))
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false) // a TV isn't in touch mode
            runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        }
    }).around(rule)
    private val calls = mutableListOf<String>()
    private fun actions() = OsdActions({ calls += "record" }, { calls += "stop" }, { calls += "play" }, { calls += "guide" }, { calls += "multi" },
        { calls += "seek$it" }, { calls += "more" }, { calls += "close" })
    private fun info(live: Boolean, record: Boolean, recording: Boolean = false) = OsdInfo(null, emptyList(), "Gangs of London", "S3:E1", listOf("18", "HD"),
        GuideProgramme("Gangs of London", null, null, System.currentTimeMillis() - 20 * 60_000, System.currentTimeMillis() + 40 * 60_000), live, recording, record, paused = false)

    @Test fun liveFocusesPlayAndButtonsActInOrder() {
        rule.setContent { PlayerOsd(info(live = true, record = true, recording = true), { 0L to 0L }, actions()) }
        rule.waitForIdle()
        rule.onNodeWithTag("osd_PLAY").assertIsFocused()
        rule.onNodeWithTag("osdRec").assertExists()
        rule.onNodeWithTag("osdEpisode").assertExists()
        fun key(k: Key) { rule.onRoot().performKeyInput { pressKey(k) }; rule.waitForIdle() }
        key(Key.DirectionCenter); key(Key.DirectionLeft); key(Key.DirectionCenter); key(Key.DirectionLeft); key(Key.DirectionCenter)
        key(Key.DirectionRight); key(Key.DirectionRight); key(Key.DirectionRight); key(Key.DirectionCenter); key(Key.DirectionRight); key(Key.DirectionCenter)
        key(Key.DirectionDown)
        assertEquals(listOf("play", "stop", "record", "guide", "multi", "more"), calls)
    }

    @Test fun noRecordButtonWhenOffAndVodSeeksFromTheBar() {
        rule.setContent { PlayerOsd(info(live = false, record = false), { 60_000L to 600_000L }, actions()) }
        rule.waitForIdle()
        rule.onNodeWithTag("osd_RECORD").assertDoesNotExist()
        fun key(k: Key) { rule.onRoot().performKeyInput { pressKey(k) }; rule.waitForIdle() }
        key(Key.DirectionUp)
        rule.onNodeWithTag("osdProgress").assertIsFocused()
        key(Key.DirectionRight); key(Key.DirectionLeft)
        assertTrue(calls.toString(), calls == listOf("seek10000", "seek-10000"))
    }
}
