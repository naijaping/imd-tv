package org.imdtv.iptvtv.ui.home

import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.data.db.ProgressEntity
import org.imdtv.iptvtv.data.db.ProviderEntity
import org.imdtv.iptvtv.data.db.ProviderType
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.data.model.StreamFormat
import org.imdtv.iptvtv.data.settings.HomeRows
import org.imdtv.iptvtv.ui.vod.VodViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Home's lead card (the hero's card before anything is focused, where focus goes first): the first card of the first
 * row that has any; Empty (the hero's "Start watching…") when every row is empty.
 */
@OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HomeLeadTest {
    private fun setUp(): Pair<IptvApp, Long> = runBlocking {
        val app = ApplicationProvider.getApplicationContext<IptvApp>()
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        val c = app.container
        c.prefs.edit { it.clear() }
        val p = c.db.providerDao().insert(ProviderEntity(name = "P", type = ProviderType.M3U, url = "http://127.0.0.1:9/x.m3u", username = null, password = null,
            userAgent = null, streamFormat = StreamFormat.TS, epgOverrideUrls = emptyList(), lastSync = System.currentTimeMillis()))
        c.providerRepository.setActive(p)
        // No network here: the add-on rows (if any are installed) are off.
        c.settings.update { s -> s.copy(homeRows = HomeRows.normalized(emptyList()).map { if (it.id == "ADDON_CATALOGS") it.copy(on = false) else it }) }
        app to p
    }

    /** [home]'s lead once it's known, running the main thread meanwhile (the view model's flows run on it). */
    private fun settled(home: HomeViewModel): HomeLead {
        val job = kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Unconfined) { home.lead.collect { } } // a subscriber, as the screen
        try {
            val end = System.currentTimeMillis() + 60_000
            while (System.currentTimeMillis() < end) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                home.lead.value.takeIf { it != HomeLead.Loading }?.let { return it }
                Thread.sleep(20)
            }
            return home.lead.value
        } finally { job.cancel() }
    }

    @Test fun everyRowEmptyIsEmpty() {
        val (app, _) = setUp()
        assertEquals(HomeLead.Empty, settled(HomeViewModel(app)))
    }

    @Test fun firstCardOfTheFirstRowWithAny() {
        val (app, _) = setUp()
        // Only an add-on title part-way: Continue watching's first card leads.
        runBlocking { app.container.db.progressDao().upsert(ProgressEntity(VodViewModel.ADDONS_PROVIDER, Kind.MOVIE, VodViewModel.addonItemId(Kind.MOVIE, "tt9"),
            60_000, 600_000, System.currentTimeMillis(), false, title = "Addon Film", remoteId = "tt9")) }
        val lead = settled(HomeViewModel(app))
        assertTrue("$lead", lead is HomeLead.Card && (lead.card as VodCard).item.name == "Addon Film")
    }
}
