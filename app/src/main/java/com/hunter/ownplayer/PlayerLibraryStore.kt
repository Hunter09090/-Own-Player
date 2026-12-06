package com.hunter.ownplayer

import android.content.Context
import org.json.JSONArray

/** Small, offline-only library metadata store. Media files stay on the device. */
class PlayerLibraryStore(context: Context) {
    private val prefs = context.getSharedPreferences("own_player_library_v2", Context.MODE_PRIVATE)

    fun favorites(): Set<String> = prefs.getStringSet("favorites", emptySet())?.toSet() ?: emptySet()
    fun isFavorite(uri: String): Boolean = favorites().contains(uri)
    fun toggleFavorite(uri: String): Boolean {
        val set = favorites().toMutableSet()
        val nowFavorite = if (set.contains(uri)) { set.remove(uri); false } else { set.add(uri); true }
        prefs.edit().putStringSet("favorites", set).apply()
        return nowFavorite
    }

    fun recent(): List<String> = readList("recent")
    fun addRecent(uri: String) {
        val list = (listOf(uri) + recent().filterNot { it == uri }).take(100)
        writeList("recent", list)
    }

    fun playlists(): Map<String, List<String>> {
        val raw = prefs.getString("playlists", "{}") ?: "{}"
        return try {
            val obj = org.json.JSONObject(raw)
            obj.keys().asSequence().associateWith { key ->
                val arr = obj.optJSONArray(key) ?: JSONArray()
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            }
        } catch (_: Exception) { emptyMap() }
    }

    fun savePlaylist(name: String, uris: List<String>) {
        val all = org.json.JSONObject()
        playlists().forEach { (key, values) -> all.put(key, JSONArray(values)) }
        all.put(name, JSONArray(uris.distinct()))
        prefs.edit().putString("playlists", all.toString()).apply()
    }

    fun removeFromPlaylist(name: String, uri: String) {
        val all = playlists().toMutableMap()
        all[name] = all[name].orEmpty().filterNot { it == uri }
        savePlaylist(name, all[name].orEmpty())
    }

    fun lastPosition(uri: String): Long = prefs.getLong("position:$uri", 0L)
    fun savePosition(uri: String, position: Long) {
        prefs.edit().putLong("position:$uri", position.coerceAtLeast(0L)).apply()
    }

    private fun readList(key: String): List<String> {
        val arr = try { JSONArray(prefs.getString(key, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
    }
    private fun writeList(key: String, values: List<String>) {
        prefs.edit().putString(key, JSONArray(values).toString()).apply()
    }
}
