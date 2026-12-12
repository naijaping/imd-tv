package org.imdtv.iptvtv.data.addons

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.imdtv.iptvtv.data.model.Kind

/** A favourite add-on title (Settings › Movies & Series › Favourites for add-on titles): what its card needs, kept here. */
@Serializable
data class AddonFavourite(val kind: Kind, val remoteId: String, val name: String, val poster: String? = null, val year: Int? = null,
                          val rating: Double? = null, val addedAt: Long = 0)

/**
 * Add-on titles have no playlist row for the favourites table to point at, so their favourites live here (newest
 * first), each with its name and poster for the Favourites row. Kept in the app's settings store.
 */
class AddonFavourites(private val prefs: DataStore<Preferences>, private val json: Json) {
    private val key = stringPreferencesKey("addon_favourites")
    private val ser = ListSerializer(AddonFavourite.serializer())
    private fun decode(s: String?) = s?.let { runCatching { json.decodeFromString(ser, it) }.getOrNull() }.orEmpty()

    val all: Flow<List<AddonFavourite>> = prefs.data.map { decode(it[key]) }

    /** Adds [f] (or, already there, removes it): true = it's a favourite now. */
    suspend fun toggle(f: AddonFavourite): Boolean {
        var now = false
        prefs.edit { p ->
            val l = decode(p[key])
            val has = l.any { it.kind == f.kind && it.remoteId == f.remoteId }
            now = !has
            p[key] = json.encodeToString(ser, if (has) l.filterNot { it.kind == f.kind && it.remoteId == f.remoteId } else listOf(f) + l)
        }
        return now
    }
}
