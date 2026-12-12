package org.imdtv.iptvtv.data.backup

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.imdtv.iptvtv.data.addons.AddonClient
import org.imdtv.iptvtv.data.addons.AddonFavourite
import org.imdtv.iptvtv.data.addons.AddonFavourites
import org.imdtv.iptvtv.data.addons.AddonRepository
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.db.ProgressEntity
import org.imdtv.iptvtv.data.db.inMemoryDb
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.repo.CatalogueSync
import org.imdtv.iptvtv.data.repo.FakeSource
import org.imdtv.iptvtv.data.repo.ProviderRepository
import org.imdtv.iptvtv.data.settings.SettingsRepository
import org.imdtv.iptvtv.data.source.StremioAddon
import org.imdtv.iptvtv.data.source.xtreamJson
import org.imdtv.iptvtv.ui.vod.VodViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Add-ons in backups (the list sealed with a passphrase) and in Master/Follower sync (inside its encrypted snapshot). */
@RunWith(RobolectricTestRunner::class)
class AddonBackupTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dbs = mutableListOf<AppDatabase>()
    @After fun tearDown() { dbs.forEach { it.close() } }

    private val json = xtreamJson()
    private val token = "s3cret-token-123"
    private val cineUrl = "https://cine.example/manifest.json"
    private val nuvioUrl = "https://nuvio.example/$token/manifest.json"
    private fun res(name: String) = javaClass.getResource("/addons/$name")!!.readText()

    private class Env(val db: AppDatabase, val addons: AddonRepository, val favs: AddonFavourites, val backup: BackupRepository)
    private fun TestScope.env(): Env {
        val db = inMemoryDb().also { dbs += it }
        val prefs = PreferenceDataStoreFactory.create(scope = backgroundScope) { java.io.File(tmp.newFolder(), "s.preferences_pb") }
        val providers = ProviderRepository(db, CatalogueSync(db), { FakeSource() }, prefs)
        val addons = AddonRepository(prefs, AddonClient(OkHttpClient(), null, json), json)
        val favs = AddonFavourites(prefs, json)
        return Env(db, addons, favs, BackupRepository(db, SettingsRepository(prefs), providers, addons, favs))
    }
    private suspend fun Env.withAddons() {
        for ((file, url) in listOf("cinemeta_manifest.json" to cineUrl, "nuvio_manifest.json" to nuvioUrl)) {
            val raw = res(file); addons.install(StremioAddon.of(url, json.parseToJsonElement(raw)), raw)
        }
        addons.setEnabled(cineUrl, false)
        favs.toggle(AddonFavourite(Kind.MOVIE, "tt1", "Film One", "http://p/1.jpg", 2024))
        db.progressDao().upsert(ProgressEntity(VodViewModel.ADDONS_PROVIDER, Kind.SERIES, 77, 0, 0, 1_000, completed = true, episode = "e1", title = "Show", remoteId = "tt7"))
    }

    @Test fun passphraseSealsTheListAndOnlyItOpens() {
        val sealed = AddonSeal.seal("hello", "pass1")
        assertEquals("hello", AddonSeal.open(sealed, "pass1"))
        assertNull(AddonSeal.open(sealed, "pass2"))
        assertNull(AddonSeal.open("not sealed", "pass1"))
    }

    @Test fun backupFileHidesAddressesAndRestoresEverything() = runTest {
        val a = env(); a.withAddons()
        val file = encodeBackup(a.backup.create("open sesame"))
        // The token is nowhere in the file; favourites and watched marks are (no secrets).
        assertFalse(file.contains(token)); assertFalse(file.contains("nuvio.example"))
        assertTrue(file.contains("Film One"))
        val back = decodeBackup(file)
        assertNull(a.backup.openAddons(back.addons!!, "wrong"))
        val list = a.backup.openAddons(back.addons!!, "open sesame")!!
        assertEquals(listOf(cineUrl, nuvioUrl), list.map { it.url })
        // Onto another box: list (order, switched off), favourites, progress.
        val b = env()
        b.backup.applyAddons(back.addons!!, list, mirror = false)
        val got = b.addons.installed()
        assertEquals(listOf(cineUrl, nuvioUrl), got.map { it.url }); assertFalse(got.first().enabled)
        assertEquals("Film One", b.favs.list().single().name)
        assertTrue(b.db.progressDao().all(VodViewModel.ADDONS_PROVIDER).single().completed)
    }

    @Test fun withoutPassphraseTheListIsLeftOutButMarksStay() = runTest {
        val a = env(); a.withAddons()
        val back = decodeBackup(encodeBackup(a.backup.create(null)))
        assertNull(back.addons!!.sealed); assertNull(back.addons!!.plain)
        val b = env()
        b.backup.applyAddons(back.addons!!, null, mirror = false)
        assertTrue(b.addons.installed().isEmpty())
        assertEquals(1, b.favs.list().size)
    }

    @Test fun syncCarriesTheListAndFollowersMirrorIt() = runTest {
        val master = env(); master.withAddons()
        val snap = master.backup.syncSnapshot()
        assertEquals(2, snap.backup.addons!!.plain!!.size)
        // A follower with an add-on of its own and an older mark: it ends up with exactly the master's add-ons.
        val f = env()
        val raw = res("cinemeta_manifest.json")
        f.addons.install(StremioAddon.of("https://other.example/manifest.json", json.parseToJsonElement(raw)), raw)
        f.backup.applyAddons(snap.backup.addons!!, snap.backup.addons!!.plain, mirror = true)
        assertEquals(listOf(cineUrl, nuvioUrl), f.addons.installed().map { it.url })
        assertEquals("tt1", f.favs.list().single().remoteId)
        // An older master (no add-ons in its snapshot) changes nothing.
        assertNull(org.imdtv.iptvtv.data.sync.decodeSnapshot("""{"backup":{"playlists":[],"settings":{}},"logins":[]}""").backup.addons)
    }
}
