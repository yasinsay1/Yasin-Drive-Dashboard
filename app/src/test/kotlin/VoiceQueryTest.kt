import com.yasincarplay.dashboard.VoiceKind
import com.yasincarplay.dashboard.VoiceQuery
import com.yasincarplay.dashboard.parseVoiceQuery
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceQueryTest {
    @Test
    fun stripsFillerWordsFromStationRequests() {
        assertEquals(VoiceQuery(VoiceKind.RADIO, "Power FM"), parseVoiceQuery("Power FM radyosunu aç"))
        assertEquals(VoiceQuery(VoiceKind.RADIO, "TRT"), parseVoiceQuery("RADYO TRT"))
    }

    @Test
    fun recognisesFavoritesPodcastsAndOpenRequests() {
        assertEquals(VoiceKind.FAVORITES, parseVoiceQuery("favorilerimi çal").kind)
        assertEquals(VoiceQuery(VoiceKind.PODCAST, "Fularsız Entellik"), parseVoiceQuery("Fularsız Entellik podcast"))
        assertEquals(VoiceKind.ANYTHING, parseVoiceQuery("").kind)
        assertEquals(VoiceKind.ANYTHING, parseVoiceQuery("radyo çal").kind)
    }
}
