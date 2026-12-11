package org.imdtv.iptvtv.ui.vod

import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.source.StremioAddon
import org.imdtv.iptvtv.data.source.StremioCatalog

/**
 * One add-on in the Movies / Shows categories panel: its catalogs of this tab's type, those that list on their own and
 * those that only list by genre ([StremioCatalog.needsGenre], e.g. Cinemeta's New, by year). Each catalog's own genre
 * options are its filters (Cinemeta's New takes years, a "by language" catalog languages), so they stay per catalog.
 */
data class AddonGroup(val addon: StremioAddon, val catalogs: List<StremioCatalog>) {
    /** Stable across launches (the manifest's own id, else its address). */
    val key get() = addon.id.ifBlank { addon.manifestUrl }
}

/** A choice from the panel's add-on part. [label]: the "Category ◀ …" line ("Cinemeta · Popular", "Cinemeta · Popular · Action"). */
sealed interface AddonPick {
    val label: String
    /** One catalog ([genre]: only that genre), as a poster grid that pages as it's scrolled. */
    data class Catalog(val group: String, val catalog: StremioCatalog, val addon: StremioAddon, val genre: String?, override val label: String) : AddonPick
    /** "Genres (all sources)": a row per catalog, of every add-on, that takes [genre]. */
    data class Genre(val genre: String, val rows: List<VodViewModel.AddonRow>, override val label: String) : AddonPick

    fun encode(): String = when (this) {
        is Catalog -> "c\t$group\t${catalog.key}\t${genre.orEmpty()}"
        is Genre -> "g\t\t\t$genre"
    }

    companion object {
        /** A saved choice back, against the add-ons there are now; null when its add-on, catalog or genre is gone. */
        fun decode(s: String, groups: List<AddonGroup>): AddonPick? {
            val p = s.split('\t')
            if (p.size != 4) return null
            return when (p[0]) {
                "c" -> groups.find { it.key == p[1] }?.let { g -> g.catalogs.find { it.key == p[2] }?.let { catalog(g, it, p[3].ifEmpty { null }) } }
                "g" -> allGenre(groups, p[3])
                else -> null
            }
        }
        /** [c] of [g], all of it or [genre] only (null for a catalog that needs a genre and has none, or a genre it lacks). */
        fun catalog(g: AddonGroup, c: StremioCatalog, genre: String? = null): Catalog? {
            if (genre == null) return if (c.needsGenre) null else Catalog(g.key, c, g.addon, null, "${g.addon.name} · ${c.name}")
            // The catalog's own spelling: it's what its address takes.
            val own = c.genres.firstOrNull { it.equals(genre, ignoreCase = true) } ?: return null
            return Catalog(g.key, c, g.addon, own, "${g.addon.name} · ${c.name} · $own")
        }
        /** A row per catalog, of every add-on, that takes [genre] (case-insensitive). */
        fun allGenre(groups: List<AddonGroup>, genre: String): Genre? = groups.flatMap { g ->
            g.catalogs.filter { c -> c.genres.any { it.equals(genre, ignoreCase = true) } }
                .map { VodViewModel.AddonRow("${g.key}/${it.key}/$genre", "${g.addon.name} – ${it.name} · $genre", g.addon, it, it.genres.first { o -> o.equals(genre, ignoreCase = true) }) }
        }.takeIf { it.isNotEmpty() }?.let { Genre(genre, it, genre) }
    }
}

/** The add-on groups for [k]'s tab: add-ons with a catalog of that type, in their order. */
fun addonGroupsOf(addons: List<StremioAddon>, k: Kind): List<AddonGroup> = addons.mapNotNull { a ->
    a.allCatalogs.filter { it.kind == k && (it.browse || it.needsGenre) }.takeIf { it.isNotEmpty() }?.let { AddonGroup(a, it) }
}

/**
 * Every genre of every catalog, for "Genres (all sources)": case-insensitive duplicates merged (first spelling kept);
 * years left out (catalogs "by year" use the genre filter for them: they aren't genres).
 */
fun allGenres(groups: List<AddonGroup>): List<String> = groups.flatMap { g -> g.catalogs.flatMap { it.genres } }
    .filter { o -> !o.all(Char::isDigit) }.distinctBy { it.lowercase() }
