package com.yasincarplay.dashboard

import org.json.JSONArray
import org.json.JSONObject
import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import javax.xml.parsers.SAXParserFactory

fun parseStations(json: String): List<Track> {
    val array = JSONArray(json)
    return (0 until array.length()).mapNotNull { i ->
        val o = array.getJSONObject(i)
        val url = o.optString("url_resolved").ifBlank { o.optString("url") }
        val name = o.optString("name").trim()
        if (url.isBlank() || name.isEmpty()) return@mapNotNull null
        Track("radio:" + o.optString("stationuuid").ifBlank { url }, name, o.optString("tags").take(60), url, o.optString("favicon"))
    }.distinctBy { it.id }
}

fun parsePodcastSearch(json: String): List<Podcast> {
    val array = JSONObject(json).getJSONArray("results")
    return (0 until array.length()).mapNotNull { i ->
        val o = array.getJSONObject(i)
        val feed = o.optString("feedUrl")
        if (feed.isBlank()) null else Podcast(feed, o.optString("collectionName"), o.optString("artworkUrl600"))
    }
}

/** Stops the SAX parse once enough episodes are read; feeds can hold thousands. */
private class Enough : SAXException()

/** Returns the feed title and up to [limit] playable episodes. */
fun parseFeed(input: InputStream, limit: Int = 50): Pair<String, List<Track>> {
    var feedTitle = ""
    var feedArt = ""
    val episodes = mutableListOf<Track>()
    val handler = object : DefaultHandler() {
        var inItem = false
        var title = ""
        var audio = ""
        var date = ""
        var art = ""
        val text = StringBuilder()

        override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
            text.setLength(0)
            if (qName == "item") {
                inItem = true
                title = ""
                audio = ""
                date = ""
                art = ""
            } else if (qName == "itunes:image") {
                val href = attributes.getValue("href").orEmpty()
                if (inItem) art = href else feedArt = href
            } else if (inItem && qName == "enclosure") {
                audio = attributes.getValue("url").orEmpty()
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            text.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String) {
            val value = text.toString().trim()
            text.setLength(0)
            when {
                qName == "title" && inItem -> title = value
                qName == "title" && feedTitle.isEmpty() -> feedTitle = value
                qName == "pubDate" && inItem -> date = value.take(16)
                qName == "item" -> {
                    inItem = false
                    if (audio.isNotBlank()) episodes += Track("pod:$audio", title.ifEmpty { audio }, date, audio, art.ifEmpty { feedArt })
                    if (episodes.size >= limit) throw Enough()
                }
            }
        }
    }
    try {
        SAXParserFactory.newInstance().newSAXParser().parse(input, handler)
    } catch (_: Enough) {
        // Limit reached.
    }
    return feedTitle to episodes
}
