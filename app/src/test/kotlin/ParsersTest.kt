import com.yasincarplay.dashboard.parseFeed
import com.yasincarplay.dashboard.parsePodcastSearch
import com.yasincarplay.dashboard.parseStations
import org.junit.Assert.assertEquals
import org.junit.Test

class ParsersTest {
    @Test
    fun stationsSkipEntriesWithoutNameOrAddress() {
        val json = """[{"stationuuid":"a","name":" Radyo A ","url_resolved":"http://a/s"},
            {"stationuuid":"b","name":"","url":"http://b"},{"stationuuid":"c","name":"C"}]"""
        val stations = parseStations(json)
        assertEquals(listOf("Radyo A"), stations.map { it.title })
        assertEquals("radio:a", stations[0].id)
    }

    @Test
    fun feedKeepsOnlyPlayableEpisodesUpToLimit() {
        val xml = """<rss><channel><title>Yayın</title>
            <item><title>Sessiz</title></item>
            <item><title>Bir</title><enclosure url="http://x/1.mp3"/></item>
            <item><title><![CDATA[İki]]></title><enclosure url="http://x/2.mp3"/></item>
            </channel></rss>"""
        val (title, episodes) = parseFeed(xml.byteInputStream(), 1)
        assertEquals("Yayın", title)
        assertEquals(listOf("Bir"), episodes.map { it.title })
        assertEquals(2, parseFeed(xml.byteInputStream()).second.size)
    }

    @Test
    fun podcastSearchSkipsResultsWithoutFeed() {
        val json = """{"results":[{"collectionName":"P","feedUrl":"http://p"},{"collectionName":"Q"}]}"""
        assertEquals(listOf("P"), parsePodcastSearch(json).map { it.title })
    }
}
