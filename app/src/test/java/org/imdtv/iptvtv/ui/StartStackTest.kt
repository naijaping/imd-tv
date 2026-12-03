package org.imdtv.iptvtv.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.imdtv.iptvtv.data.settings.AppSettings

class StartStackTest {
    @Test fun lastChannelOpensFullScreenOverGuide() =
        assertEquals(listOf(Screen.Live, Screen.Player("", live = true)), startStack(true, AppSettings(lastLiveChannelId = 5), true))

    @Test fun noLastChannelOrSettingOffShowsTheStartScreen() {
        val guide = org.imdtv.iptvtv.data.settings.StartScreen.GUIDE
        assertEquals(listOf(Screen.Live), startStack(true, AppSettings(lastLiveChannelId = null, startScreen = guide), true))
        assertEquals(listOf(Screen.Live), startStack(true, AppSettings(lastChannelOnStart = false, lastLiveChannelId = 5, startScreen = guide), true))
        assertEquals(listOf(Screen.Live), startStack(true, AppSettings(lastLiveChannelId = 5, startScreen = guide), lastChannelExists = false))
        // A new install's default: Home.
        assertEquals(listOf(Screen.Home), startStack(true, AppSettings(lastLiveChannelId = null), true))
    }

    @Test fun noProviderShowsSetup() = assertEquals(listOf(Screen.Setup()), startStack(false, AppSettings(lastLiveChannelId = 5), true))

    @Test fun theOpeningLogoOnlyWhereNoChannelStartsAtOnce() {
        assertEquals(false, opensWithLogo(startStack(true, AppSettings(lastLiveChannelId = 5), true)))
        assertEquals(true, opensWithLogo(startStack(true, AppSettings(lastChannelOnStart = false, lastLiveChannelId = 5), true)))
        assertEquals(true, opensWithLogo(startStack(false, AppSettings(lastLiveChannelId = 5), true))) // first run
        assertEquals(true, opensWithLogo(startStack(true, AppSettings(lastLiveChannelId = null), true)))
    }
}
