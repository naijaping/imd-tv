package org.imdtv.iptvtv.data.settings

import org.imdtv.iptvtv.ui.Tab
import org.imdtv.iptvtv.ui.menuItems
import org.imdtv.iptvtv.ui.startTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Top menu: three styles, hiding items (never Settings, never the last other one), the start screen falling back. */
class TopMenuStyleHideTest {
    private val ids = Tab.entries.map { it.name }

    @Test fun threeStylesAndOldMenusReadAsBefore() {
        val e = TopMenuEntry("LIVE")
        assertEquals(MenuStyle.BOTH, e.style)
        assertEquals(MenuStyle.NAME, e.withStyle(MenuStyle.NAME).style)
        assertEquals(MenuStyle.ICON, e.withStyle(MenuStyle.NAME).withStyle(MenuStyle.ICON).style)
        assertFalse(e.withStyle(MenuStyle.ICON).nameOnly)
        // Saved by an older version: no nameOnly / hidden fields.
        val old = TopMenu.decode("""[{"id":"LIVE","name":"TV","iconOnly":true},{"id":"HOME"}]""")
        assertEquals(listOf(MenuStyle.ICON, MenuStyle.BOTH), old.map { it.style })
        assertTrue(old.none { it.hidden })
        // Round trip with the new fields.
        val list = listOf(TopMenuEntry("LIVE", nameOnly = true, hidden = true))
        assertEquals(list, TopMenu.decode(TopMenu.encode(list)))
    }

    @Test fun hiddenItemsLeaveTheMenuButKeepTheirPlace() {
        val saved = TopMenu.normalized(listOf(TopMenuEntry("SEARCH", hidden = true)), ids)
        val s = AppSettings(topMenu = saved)
        assertFalse(menuItems(s).any { it.tab == Tab.SEARCH })
        assertTrue(saved.single { it.id == "SEARCH" }.hidden) // still listed in Settings › Top menu, in its place
        // New items (in a later version) are visible.
        assertTrue(saved.filter { it.id != "SEARCH" }.none { it.hidden })
    }

    @Test fun settingsNeverAndTheLastOtherItemNever() {
        val shown = ids.toSet()
        val all = TopMenu.normalized(emptyList(), ids)
        assertEquals(HideBlock.SETTINGS, TopMenu.hideBlock(all, "SETTINGS", shown))
        assertNull(TopMenu.hideBlock(all, "SEARCH", shown))
        // Everything else hidden but Live: Live is the last one.
        val one = all.map { it.copy(hidden = it.id != "LIVE" && it.id != "SETTINGS") }
        assertEquals(HideBlock.LAST_VISIBLE, TopMenu.hideBlock(one, "LIVE", shown))
        // An item the menu wouldn't show anyway (Recordings with recording off) doesn't count as visible.
        val withRec = all.map { it.copy(hidden = it.id != "RECORDINGS" && it.id != "LIVE" && it.id != "SETTINGS") }
        assertEquals(HideBlock.LAST_VISIBLE, TopMenu.hideBlock(withRec, "LIVE", shown - "RECORDINGS"))
    }

    @Test fun aHiddenStartScreenOpensTheMenusFirstItem() {
        val home = AppSettings(startScreen = StartScreen.HOME)
        assertEquals(Tab.HOME, startTab(home))
        val hidden = home.copy(topMenu = TopMenu.normalized(listOf(TopMenuEntry("HOME", hidden = true)), ids))
        assertEquals(menuItems(hidden).first { it.tab != Tab.SETTINGS }.tab, startTab(hidden))
        // The guide hidden too, Search first: Search.
        val both = home.copy(startScreen = StartScreen.GUIDE, topMenu = listOf(TopMenuEntry("SEARCH"), TopMenuEntry("HOME", hidden = true), TopMenuEntry("LIVE", hidden = true)))
        assertEquals(Tab.SEARCH, startTab(both))
    }
}
