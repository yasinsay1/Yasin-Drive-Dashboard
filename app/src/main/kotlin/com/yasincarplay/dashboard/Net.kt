package com.yasincarplay.dashboard

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Blocking calls to free, key-less services. Never call on the main thread. */
object Net {
    private val radioServers = listOf("de1", "de2", "fi1")

    private fun <T> get(address: String, read: (InputStream) -> T): T {
        var url = URL(address)
        repeat(5) {
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "YasinDriveDashboard/1.0")
            try {
                val code = connection.responseCode
                if (code in 300..399) {
                    // HttpURLConnection does not follow http <-> https redirects itself.
                    url = URL(url, connection.getHeaderField("Location") ?: throw IOException("HTTP $code"))
                } else {
                    if (code != 200) throw IOException("HTTP $code")
                    return connection.inputStream.use(read)
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Çok fazla yönlendirme")
    }

    private fun text(url: String) = get(url) { it.readBytes().decodeToString() }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

    /** Popular Turkish stations, or a name search across all countries. */
    fun stations(query: String = ""): List<Track> {
        val filter = if (query.isBlank()) "countrycode=TR" else "name=${encode(query)}"
        var failure: Exception? = null
        for (server in radioServers) {
            try {
                return parseStations(
                    text("https://$server.api.radio-browser.info/json/stations/search?$filter&order=clickcount&reverse=true&hidebroken=true&limit=80")
                )
            } catch (e: Exception) {
                failure = e
            }
        }
        throw IOException("Radyo listesi alınamadı", failure)
    }

    fun searchPodcasts(query: String): List<Podcast> =
        parsePodcastSearch(text("https://itunes.apple.com/search?media=podcast&country=TR&limit=30&term=${encode(query)}"))

    fun feed(url: String): Pair<String, List<Track>> = get(url) { parseFeed(it) }
}
