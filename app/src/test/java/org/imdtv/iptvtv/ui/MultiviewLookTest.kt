package org.imdtv.iptvtv.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import org.imdtv.iptvtv.data.db.ChannelEntity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A look at Multiview (only with HOME_SCREENS set): 1 + Add, 3 + Add (2×2), the picker. Not part of the checks. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-xhdpi")
class MultiviewLookTest {
    val rule = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()
    @get:Rule val chain: org.junit.rules.RuleChain = org.junit.rules.RuleChain.outerRule(object : org.junit.rules.ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<android.app.Application>()
            org.robolectric.Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(android.content.ComponentName(app, androidx.activity.ComponentActivity::class.java))
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
            runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        }
    }).around(rule)

    private fun ch(id: Long, n: String) = ChannelEntity(id = id, providerId = 1, categoryId = null, remoteId = "$id", name = n, logo = null, number = id.toInt(), tvgId = null, streamUrl = "http://127.0.0.1:9/$id.ts")

    @Test fun look() {
        if (System.getenv("HOME_SCREENS") == null) return
        val live = org.imdtv.iptvtv.ui.live.LiveViewModel(ApplicationProvider.getApplicationContext())
        var list by androidx.compose.runtime.mutableStateOf(listOf(ch(101, "BBC One FHD")))
        rule.setContent { MultiviewScreen(list, live, onSet = { list = it }, onFull = {}, onRemove = {}, onMain = {}) }
        settle(); shot("mv-one")
        list = listOf(ch(101, "BBC One FHD"), ch(103, "ITV1 HD"), ch(104, "Channel 4 HD")); settle(); shot("mv-three")
        rule.onRoot().performKeyInput { pressKey(Key.DirectionDown) }; settle()
        rule.onRoot().performKeyInput { pressKey(Key.DirectionRight) }; settle()
        rule.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }; settle(); shot("mv-picker")
    }

    private fun settle() { repeat(20) { rule.mainClock.advanceTimeBy(100); rule.waitForIdle() } }
    private fun shot(name: String) {
        val v = rule.activity.window.decorView
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(b)) }
        val dir = java.io.File(System.getenv("HOME_SCREENS")!!); dir.mkdirs()
        java.io.File(dir, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
