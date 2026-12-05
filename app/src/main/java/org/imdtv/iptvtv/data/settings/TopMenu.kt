package org.imdtv.iptvtv.data.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * One top menu item as the user set it (Settings › Top menu): [id] is the item's stable identity (the tab's name, e.g.
 * "LIVE"), never its position or label; [name] a custom name (null = the translated default); its style: icon + name
 * (both false), [iconOnly] or [nameOnly]; [hidden]: not in the menu (still reachable from elsewhere, e.g. full screen's Guide).
 * New fields default to the old behaviour, so menus saved by an older version read as before.
 */
@Serializable
data class TopMenuEntry(val id: String, val name: String? = null, val iconOnly: Boolean = false, val nameOnly: Boolean = false, val hidden: Boolean = false) {
    val style: MenuStyle get() = when { iconOnly -> MenuStyle.ICON; nameOnly -> MenuStyle.NAME; else -> MenuStyle.BOTH }
    fun withStyle(s: MenuStyle) = copy(iconOnly = s == MenuStyle.ICON, nameOnly = s == MenuStyle.NAME)
}

/** A top menu item's display style. */
enum class MenuStyle { BOTH, ICON, NAME }

/** Why an item can't be hidden (null = it can). */
enum class HideBlock { SETTINGS, LAST_VISIBLE }

object TopMenu {
    /** A custom name's longest (the menu ends a long one with "…" anyway). */
    const val MAX_NAME = 16
    /** Can be renamed and restyled but never removed: always in the menu. */
    const val SETTINGS_ID = "SETTINGS"
    /** The Home tab: first in every menu that doesn't have it yet. */
    const val HOME_ID = "HOME"

    private val json = Json { ignoreUnknownKeys = true }
    private val ser = ListSerializer(TopMenuEntry.serializer())

    /**
     * The saved list made whole for [ids] (every item the app has, in its default order): saved items in their saved
     * order, unknown ones dropped, duplicates removed, items new to the app added at the end with default name and style.
     */
    fun normalized(saved: List<TopMenuEntry>, ids: List<String>): List<TopMenuEntry> {
        val kept = saved.filter { it.id in ids }.distinctBy { it.id }
        val added = ids.filter { id -> kept.none { it.id == id } }.map { TopMenuEntry(it) }
        // Home is new in an existing menu: it goes first, as in a new install's (the others new to the app go last).
        val (lead, rest) = added.partition { it.id == HOME_ID && kept.isNotEmpty() }
        return lead + kept + rest
    }

    /** A typed name: trimmed, at most [MAX_NAME] characters; blank = back to the default (null). */
    fun cleanName(text: String?): String? = text?.trim()?.replace(Regex("\\s+"), " ")?.take(MAX_NAME)?.trim()?.ifEmpty { null }

    /** Moves [id] [delta] places within [list]. */
    fun move(list: List<TopMenuEntry>, id: String, delta: Int): List<TopMenuEntry> {
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return list
        val j = (i + delta).coerceIn(0, list.lastIndex)
        return if (i == j) list else list.toMutableList().apply { add(j, removeAt(i)) }
    }

    /**
     * Whether [id] may be hidden in [list] (normalised, [shown] = the ids the menu would show at all): never Settings, and
     * never the last other item still visible (the menu must always lead somewhere besides Settings).
     */
    fun hideBlock(list: List<TopMenuEntry>, id: String, shown: Set<String>): HideBlock? = when {
        id == SETTINGS_ID -> HideBlock.SETTINGS
        list.none { it.id != id && it.id != SETTINGS_ID && !it.hidden && it.id in shown } -> HideBlock.LAST_VISIBLE
        else -> null
    }

    fun encode(list: List<TopMenuEntry>): String = json.encodeToString(ser, list)
    fun decode(text: String?): List<TopMenuEntry> = text?.let { runCatching { json.decodeFromString(ser, it) }.getOrNull() }.orEmpty()
}
