import android.content.ComponentName
import android.graphics.Rect
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yasincarplay.dashboard.DashboardActivity
import com.yasincarplay.dashboard.Net
import com.yasincarplay.dashboard.PlaybackService
import com.yasincarplay.dashboard.Podcast
import com.yasincarplay.dashboard.Store
import com.yasincarplay.dashboard.Track
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Talks to the service through the platform MediaBrowser and MediaController, the same legacy
 * protocol Android Auto and Google Assistant use. Audio comes from the device itself, so only
 * [liveRadioPlays] depends on the internet.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var browser: MediaBrowser
    private lateinit var controller: MediaController
    private lateinit var server: ServerSocket
    private val wav = wav(seconds = 30)

    @Before
    fun setUp() {
        context.getSharedPreferences("library", 0).edit().clear().commit()
        server = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) { serve() }
        val connected = CountDownLatch(1)
        instrumentation.runOnMainSync {
            browser = MediaBrowser(
                context, ComponentName(context, PlaybackService::class.java),
                object : MediaBrowser.ConnectionCallback() {
                    override fun onConnected() = connected.countDown()
                }, null
            )
            browser.connect()
        }
        assertTrue("service connection", connected.await(20, TimeUnit.SECONDS))
        instrumentation.runOnMainSync { controller = MediaController(context, browser.sessionToken) }
    }

    @After
    fun tearDown() {
        controller.transportControls.stop()
        instrumentation.runOnMainSync { browser.disconnect() }
        server.close()
    }

    @Test
    fun rootHasTheThreeCarCategories() {
        assertEquals(listOf("Radyo", "Podcast", "Favoriler"), children(browser.root).map { it.description.title.toString() })
    }

    @Test
    fun favoritesAreListedPlayedAndSkipped() {
        seedFavorites("Deneme Bir", "Deneme İki")
        val items = children(PlaybackService.FAVORITES)
        assertEquals(listOf("Deneme Bir", "Deneme İki"), items.map { it.description.title.toString() })
        controller.transportControls.playFromMediaId(items[0].mediaId, null)
        awaitPlaying("Deneme Bir")
        controller.transportControls.skipToNext()
        awaitPlaying("Deneme İki")
        controller.transportControls.skipToPrevious()
        awaitPlaying("Deneme Bir")
        controller.transportControls.pause()
        await("pause") { controller.playbackState?.state == PlaybackState.STATE_PAUSED }
    }

    /** The same call Google Assistant makes for "play ... on Yasin Drive". */
    @Test
    fun voiceSearchPlaysTheMatch() {
        seedFavorites("Deneme Bir", "Deneme İki")
        controller.transportControls.playFromSearch("Deneme İki radyosunu aç", Bundle.EMPTY)
        awaitPlaying("Deneme İki")
    }

    @Test
    fun heartButtonAddsAndRemovesFavorite() {
        seedFavorites("Deneme Bir")
        controller.transportControls.playFromMediaId(children(PlaybackService.FAVORITES)[0].mediaId, null)
        awaitPlaying("Deneme Bir")
        await("button") { controller.playbackState?.customActions?.any { it.action == PlaybackService.COMMAND_FAVORITE } == true }
        controller.transportControls.sendCustomAction(PlaybackService.COMMAND_FAVORITE, Bundle.EMPTY)
        await("removed") { Store(context).favorites().isEmpty() }
        controller.transportControls.sendCustomAction(PlaybackService.COMMAND_FAVORITE, Bundle.EMPTY)
        await("added") { Store(context).favorites().size == 1 }
    }

    @Test
    fun podcastEpisodesAreListedAndPlayed() {
        val feed = "http://127.0.0.1:${server.localPort}/feed.xml"
        Store(context).togglePodcast(Podcast(feed, "Deneme Podcast"))
        val show = children(PlaybackService.PODCASTS).single()
        assertEquals("Deneme Podcast", show.description.title.toString())
        val episodes = children(show.mediaId!!)
        assertEquals(listOf("Bölüm 1", "Bölüm 2"), episodes.map { it.description.title.toString() })
        controller.transportControls.playFromMediaId(episodes[0].mediaId, null)
        awaitPlaying("Bölüm 1")
        await("position advances") { controller.playbackState!!.position > 0 }
    }

    /** Real stations: passes when at least one of the most popular ones starts. */
    @Test
    fun liveRadioPlays() {
        val items = children(PlaybackService.RADIO)
        assertTrue("station list is empty", items.isNotEmpty())
        for (item in items.take(8)) {
            controller.transportControls.playFromMediaId(item.mediaId, null)
            val started = poll(12) {
                controller.playbackState?.state == PlaybackState.STATE_PLAYING &&
                    controller.metadata?.description?.title?.toString() == item.description.title.toString()
            }
            Log.i("DRIVETEST", "station '${item.description.title}' playing=$started")
            if (started) return
        }
        throw AssertionError("none of the first 8 stations started")
    }

    /** Every menu key and control must be fully on screen and large enough to press. */
    @Test
    fun cockpitFitsTheScreen() {
        ActivityScenario.launch(DashboardActivity::class.java).use { scenario ->
            Thread.sleep(3_000)
            scenario.onActivity { activity ->
                val root = activity.window.decorView
                val density = activity.resources.displayMetrics.density
                val tags = listOf("RADYO", "PODCAST", "FAVORİLER", "SPOTIFY", "YOUTUBE MUSIC", "ASİSTAN", "AYARLAR")
                    .map { "menu:$it" } +
                    listOf("Favori", "Sesi kıs", "Önceki", "Oynat veya duraklat", "Sonraki", "Sesi aç", "speedometer")
                Log.i("DRIVETEST", "screen ${root.width / density}x${root.height / density} dp")
                for (tag in tags) {
                    val view = root.findViewWithTag<View>(tag) ?: throw AssertionError("$tag missing")
                    val visible = Rect()
                    view.getGlobalVisibleRect(visible)
                    Log.i("DRIVETEST", "$tag ${view.width / density}x${view.height / density} dp")
                    assertEquals("$tag width clipped", view.width, visible.width())
                    assertEquals("$tag height clipped", view.height, visible.height())
                    assertTrue("$tag too small", view.height / density >= 40 && view.width / density >= 44)
                }
                val dial = root.findViewWithTag<View>("speedometer")
                assertTrue("speedometer too small", minOf(dial.width, dial.height) / density >= 170)
                assertNoClippedLabels(root as ViewGroup)
            }
        }
    }

    private fun assertNoClippedLabels(group: ViewGroup) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child is ViewGroup) assertNoClippedLabels(child)
            if (child is android.widget.TextView && child.isShown && (child.parent as View).tag?.toString()?.startsWith("menu:") == true) {
                val layout = child.layout
                for (line in 0 until layout.lineCount) assertEquals("menu text cut: ${child.text}", 0, layout.getEllipsisCount(line))
            }
        }
    }

    private fun seedFavorites(vararg names: String) {
        val file = File(context.cacheDir, "tone.wav").apply { writeBytes(wav) }
        names.forEachIndexed { i, name ->
            Store(context).toggleFavorite(Track("radio:test$i", name, "test", "file://${file.absolutePath}?$i"))
        }
    }

    private fun children(id: String): List<MediaBrowser.MediaItem> {
        val loaded = CountDownLatch(1)
        var result: List<MediaBrowser.MediaItem> = emptyList()
        instrumentation.runOnMainSync {
            browser.subscribe(id, object : MediaBrowser.SubscriptionCallback() {
                override fun onChildrenLoaded(parentId: String, children: List<MediaBrowser.MediaItem>) {
                    result = children
                    loaded.countDown()
                }
            })
        }
        assertTrue("children of $id", loaded.await(45, TimeUnit.SECONDS))
        instrumentation.runOnMainSync { browser.unsubscribe(id) }
        return result
    }

    private fun awaitPlaying(title: String) = await("playing $title") {
        controller.playbackState?.state == PlaybackState.STATE_PLAYING &&
            controller.metadata?.description?.title?.toString() == title
    }

    private fun poll(seconds: Int, done: () -> Boolean): Boolean {
        repeat(seconds * 10) {
            if (done()) return true
            Thread.sleep(100)
        }
        return false
    }

    private fun await(what: String, done: () -> Boolean) = assertTrue("timed out: $what", poll(20, done))

    /** A minimal local web server for the podcast feed and its audio. */
    private fun serve() {
        while (!server.isClosed) {
            val socket = runCatching { server.accept() }.getOrNull() ?: return
            thread(isDaemon = true) {
                runCatching {
                    socket.use {
                        val path = it.getInputStream().bufferedReader().readLine().orEmpty().split(" ").getOrElse(1) { "/" }
                        val base = "http://127.0.0.1:${server.localPort}"
                        val (type, body) = if (path.startsWith("/feed")) {
                            "application/rss+xml" to (
                                "<rss><channel><title>Deneme Podcast</title>" +
                                    "<item><title>Bölüm 1</title><enclosure url=\"$base/1.wav\"/></item>" +
                                    "<item><title>Bölüm 2</title><enclosure url=\"$base/2.wav\"/></item>" +
                                    "</channel></rss>"
                                ).toByteArray()
                        } else {
                            "audio/wav" to wav
                        }
                        val out = it.getOutputStream()
                        out.write("HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        out.write(body)
                    }
                }
            }
        }
    }

    /** Silent 8 kHz mono PCM. */
    private fun wav(seconds: Int): ByteArray {
        val data = 8_000 * 2 * seconds
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + data).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(16_000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(data)
        return ByteArrayOutputStream().apply {
            write(header.array())
            write(ByteArray(data))
        }.toByteArray()
    }
}
