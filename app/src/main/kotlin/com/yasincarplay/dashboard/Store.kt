package com.yasincarplay.dashboard

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Favourite tracks and subscribed podcasts, kept on the device. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)

    fun favorites(): List<Track> = read("favorites", ::track)

    /** The list that was playing last, so the car or a headset button can resume it. */
    fun lastQueue(): Pair<List<Track>, Int> = read("lastQueue", ::track) to prefs.getInt("lastIndex", 0)

    fun saveLastQueue(tracks: List<Track>, index: Int) {
        write("lastQueue", tracks, ::json)
        prefs.edit().putInt("lastIndex", index).apply()
    }

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keepScreenOn", true)
        set(value) = prefs.edit().putBoolean("keepScreenOn", value).apply()

    var resumeOnOpen: Boolean
        get() = prefs.getBoolean("resumeOnOpen", false)
        set(value) = prefs.edit().putBoolean("resumeOnOpen", value).apply()

    /** SharedPreferences keeps listeners weakly: the caller has to hold on to [listener]. */
    fun watch(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(listener)

    fun unwatch(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(listener)

    private fun track(o: JSONObject) =
        Track(o.getString("id"), o.getString("title"), o.getString("subtitle"), o.getString("url"), o.getString("art"))

    private fun json(t: Track) =
        JSONObject().put("id", t.id).put("title", t.title).put("subtitle", t.subtitle).put("url", t.url).put("art", t.art)

    fun podcasts(): List<Podcast> = read("podcasts") {
        Podcast(it.getString("feed"), it.getString("title"), it.getString("art"))
    }

    fun isFavorite(track: Track) = favorites().any { it.id == track.id }

    fun toggleFavorite(track: Track) {
        val list = favorites()
        val updated = if (list.any { it.id == track.id }) list.filterNot { it.id == track.id } else list + track
        write("favorites", updated, ::json)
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
