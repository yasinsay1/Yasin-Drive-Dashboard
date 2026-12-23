package com.yasincarplay.dashboard

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Favourite tracks and subscribed podcasts, kept on the device. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)

    fun favorites(): List<Track> = read("favorites") {
        Track(it.getString("id"), it.getString("title"), it.getString("subtitle"), it.getString("url"), it.getString("art"))
    }

    fun podcasts(): List<Podcast> = read("podcasts") {
        Podcast(it.getString("feed"), it.getString("title"), it.getString("art"))
    }

    fun isFavorite(track: Track) = favorites().any { it.id == track.id }

    fun toggleFavorite(track: Track) {
        val list = favorites()
        val updated = if (list.any { it.id == track.id }) list.filterNot { it.id == track.id } else list + track
        write("favorites", updated) {
            JSONObject().put("id", it.id).put("title", it.title).put("subtitle", it.subtitle).put("url", it.url).put("art", it.art)
        }
    }

    fun togglePodcast(podcast: Podcast): Boolean {
        val list = podcasts()
        val had = list.any { it.feedUrl == podcast.feedUrl }
        val updated = if (had) list.filterNot { it.feedUrl == podcast.feedUrl } else list + podcast
        write("podcasts", updated) {
            JSONObject().put("feed", it.feedUrl).put("title", it.title).put("art", it.art)
        }
        return !had
    }

    private fun <T> read(key: String, map: (JSONObject) -> T): List<T> {
        val array = JSONArray(prefs.getString(key, "[]"))
        return (0 until array.length()).map { map(array.getJSONObject(it)) }
    }

    private fun <T> write(key: String, list: List<T>, map: (T) -> JSONObject) {
        prefs.edit().putString(key, JSONArray(list.map(map)).toString()).apply()
    }
}
