package org.imdtv.iptvtv.ui.vod

import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.source.StremioAddon
import org.imdtv.iptvtv.data.source.xtreamJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The categories panel's add-on part, from the real Cinemeta and Nuvio manifests. */
class AddonCategoriesTest {
    private val json = xtreamJson()
    private fun addon(name: String, url: String) =
        StremioAddon.of(url, json.parseToJsonElement(javaClass.getResource("/addons/$name")!!.readText()))
    private val cine = addon("cinemeta_manifest.json", "https://cine.example/manifest.json")
    private val nuvio = addon("nuvio_manifest.json", "https://nuvio.example/manifest.json")

    @Test fun manifestsKeepEachCatalogsGenres() {
        val top = cine.allCatalogs.first { it.type == "movie" && it.id == "top" }
        assertTrue("Action" in top.genres); assertFalse(top.needsGenre)
        // Cinemeta's New lists only by year (its "genre" options): never on its own.
        val year = cine.allCatalogs.first { it.type == "movie" && it.id == "year" }
        assertTrue(year.needsGenre); assertTrue("2024" in year.genres); assertFalse(year.browse)
    }

    @Test fun groupsPerAddonAndType() {
        val movies = addonGroupsOf(listOf(cine, nuvio), Kind.MOVIE)
        assertEquals(listOf("Cinemeta", nuvio.name), movies.map { it.addon.name })
        val c = movies.first()
        assertEquals(listOf("Popular", "New", "Featured"), c.catalogs.map { it.name })
        assertTrue(c.catalogs.all { it.kind == Kind.MOVIE })
        // Shows: the series catalogs only (not Last videos / Calendar, which need ids).
        val shows = addonGroupsOf(listOf(cine), Kind.SERIES).single()
        assertEquals(listOf("Popular", "New", "Featured"), shows.catalogs.map { it.name })
    }

    @Test fun picksLabelsAndRules() {
        val g = addonGroupsOf(listOf(cine), Kind.MOVIE).single()
        val top = g.catalogs.first { it.name == "Popular" }
        val year = g.catalogs.first { it.name == "New" }
        assertEquals("Cinemeta · Popular", AddonPick.catalog(g, top)!!.label)
        assertEquals("Cinemeta · Popular · Action", AddonPick.catalog(g, top, "action")!!.label)
        assertNull("needs a genre: never unfiltered", AddonPick.catalog(g, year))
        assertNotNull(AddonPick.catalog(g, year, "2024"))
        assertNull("a genre the catalog lacks", AddonPick.catalog(g, top, "Polka"))
    }

    @Test fun savedChoicesComeBackOrAreDropped() {
        val groups = addonGroupsOf(listOf(cine, nuvio), Kind.MOVIE)
        val g = groups.first()
        val p = AddonPick.catalog(g, g.catalogs.first(), "Action")!!
        assertEquals(p, AddonPick.decode(p.encode(), groups))
        val all = AddonPick.allGenre(groups, "Comedy")!!
        assertEquals(all.label, AddonPick.decode(all.encode(), groups)!!.label)
        // Cinemeta removed: its choice goes.
        assertNull(AddonPick.decode(p.encode(), addonGroupsOf(listOf(nuvio), Kind.MOVIE)))
    }

    @Test fun genresFromAllSourcesMergedWithoutYears() {
        val groups = addonGroupsOf(listOf(cine, nuvio), Kind.MOVIE)
        val all = allGenres(groups)
        assertEquals(1, all.count { it.equals("action", ignoreCase = true) })
        assertTrue(all.none { it.all(Char::isDigit) })
        // Action: a row per catalog of either add-on that takes it.
        val rows = AddonPick.allGenre(groups, "Action")!!.rows
        assertTrue(rows.any { it.addon.name == "Cinemeta" } && rows.any { it.addon.name == nuvio.name })
        assertTrue(rows.all { r -> r.catalog.genres.any { it.equals("Action", ignoreCase = true) } && r.genre != null })
    }
}
