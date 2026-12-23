import com.yasincarplay.dashboard.Progress
import com.yasincarplay.dashboard.parseFeed
import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressTest {
    @Test
    fun resumesOnlyFromTheMiddle() {
        assertEquals(0L, Progress(5_000, 600_000).resumeMs)
        assertEquals(300_000L, Progress(300_000, 600_000).resumeMs)
        assertEquals(0L, Progress(590_000, 600_000).resumeMs)
        assertEquals(0.5, Progress(300_000, 600_000).fraction, 0.001)
    }

    @Test
    fun episodesUseTheirOwnCoverOrTheShows() {
        val xml = """<rss xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel><title>P</title>
            <itunes:image href="http://x/show.jpg"/>
            <item><title>A</title><itunes:image href="http://x/a.jpg"/><enclosure url="http://x/a.mp3"/></item>
            <item><title>B</title><enclosure url="http://x/b.mp3"/></item></channel></rss>"""
        assertEquals(listOf("http://x/a.jpg", "http://x/show.jpg"), parseFeed(xml.byteInputStream()).second.map { it.art })
    }
}
