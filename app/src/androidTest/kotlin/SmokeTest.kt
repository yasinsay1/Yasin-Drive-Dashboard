import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.media3.session.MediaConstants
import java.util.concurrent.atomic.AtomicInteger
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
    private val wav = wav(seconds = 120)
    private val png = ByteArrayOutputStream().also {
        Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
            .compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()
    private val failures = AtomicInteger()

    @Before
    fun setUp() {
        context.getSharedPreferences("library", 0).edit().clear().commit()
        failures.set(0)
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
    fun rootHasTheFourCarTabs() {
        assertEquals(listOf("Radyo", "Podcast", "Favoriler", "Son Dinlenen"), children(browser.root).map { it.description.title.toString() })
        children(browser.root).forEach { assertEquals("android.resource", it.description.iconUri?.scheme) }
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

    /** The car only accepts local artwork addresses and loads them itself. */
    @Test
    fun artworkIsServedLocally() {
        val logo = "http://127.0.0.1:${server.localPort}/logo.png"
        val missing = "http://127.0.0.1:${server.localPort}/missing.png"
        Store(context).toggleFavorite(Track("radio:a", "Logolu", "test", "file:///a", logo))
        Store(context).toggleFavorite(Track("radio:b", "Bozuk", "test", "file:///b", missing))
        Store(context).toggleFavorite(Track("radio:c", "Logosuz", "test", "file:///c"))
        val items = children(PlaybackService.FAVORITES)
        val widths = items.map { item ->
            val uri = item.description.iconUri!!
            assertEquals("content", uri.scheme)
            assertEquals("rows must not carry bitmaps", null, item.description.iconBitmap)
            context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }.width
        }
        // Real logo, then the drawn placeholder for the broken and the absent one.
        assertEquals(listOf(64, 320, 320), widths)
    }

    @Test
    fun recentlyPlayedIsNewestFirst() {
        seedFavorites("Deneme Bir", "Deneme İki")
        val items = children(PlaybackService.FAVORITES)
        controller.transportControls.playFromMediaId(items[0].mediaId, null)
        awaitPlaying("Deneme Bir")
        controller.transportControls.skipToNext()
        awaitPlaying("Deneme İki")
        await("recents") { Store(context).recents().size == 2 }
        assertEquals(
            listOf("Deneme İki", "Deneme Bir"),
            children(PlaybackService.RECENTS).map { it.description.title.toString() }
        )
    }

    @Test
    fun podcastEpisodeContinuesWhereItStopped() {
        Store(context).togglePodcast(Podcast("http://127.0.0.1:${server.localPort}/feed.xml", "Deneme Podcast"))
        val episodes = children(children(PlaybackService.PODCASTS).single().mediaId!!)
        controller.transportControls.playFromMediaId(episodes[0].mediaId, null)
        awaitPlaying("Bölüm 1")
        controller.transportControls.seekTo(60_000)
        await("seek") { controller.playbackState!!.position >= 60_000 }
        controller.transportControls.playFromMediaId(episodes[1].mediaId, null)
        awaitPlaying("Bölüm 2")
        await("progress saved") { (Store(context).progress(episodes[0].mediaId!!)?.positionMs ?: 0) >= 60_000 }
        val listed = children(children(PlaybackService.PODCASTS).single().mediaId!!)[0]
        val fraction = listed.description.extras!!.getDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE)
        assertTrue("completion bar $fraction", fraction in 0.45..0.65)
        controller.transportControls.playFromMediaId(episodes[0].mediaId, null)
        awaitPlaying("Bölüm 1")
        await("resumed") { controller.playbackState!!.position >= 59_000 }
    }

    @Test
    fun keepsPlayingWithScreenOff() {
        seedFavorites("Deneme Bir")
        ActivityScenario.launch(DashboardActivity::class.java).use {
            controller.transportControls.playFromMediaId(children(PlaybackService.FAVORITES)[0].mediaId, null)
            awaitPlaying("Deneme Bir")
        }
        shell("input keyevent KEYCODE_HOME")
        shell("input keyevent KEYCODE_SLEEP")
        try {
            Thread.sleep(45_000)
            assertEquals(PlaybackState.STATE_PLAYING, controller.playbackState?.state)
            val state = controller.playbackState!!
            val position = state.position + (SystemClock.elapsedRealtime() - state.lastPositionUpdateTime)
            Log.i("DRIVETEST", "screen off 45 s, position $position ms")
            assertTrue("position $position", position >= 40_000)
        } finally {
            shell("input keyevent KEYCODE_WAKEUP")
        }
    }

    /** A stream that is unreachable for a while starts once the server answers again. */
    @Test
    fun reconnectsAfterServerErrors() {
        failures.set(6)
        val url = "http://127.0.0.1:${server.localPort}/flaky.wav"
        Store(context).toggleFavorite(Track("radio:flaky", "Kopan Yayın", "test", url))
        controller.transportControls.playFromMediaId(children(PlaybackService.FAVORITES)[0].mediaId, null)
        assertTrue("never recovered", poll(90) { controller.playbackState?.state == PlaybackState.STATE_PLAYING })
        assertEquals("server errors were not all used", 0, failures.get().coerceAtLeast(0))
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
                val tags = listOf("RADYO", "PODCAST", "FAVORİLER", "SON DİNLENEN", "SPOTIFY", "YOUTUBE MUSIC", "ASİSTAN", "AYARLAR")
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

    private fun shell(command: String) {
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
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
                        val out = it.getOutputStream()
                        val broken = path.startsWith("/missing") || path.startsWith("/flaky") && failures.getAndDecrement() > 0
                        if (broken) {
                            out.write("HTTP/1.1 503 Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            return@use
                        }
                        val (type, body) = if (path.startsWith("/feed")) {
                            "application/rss+xml" to (
                                "<rss><channel><title>Deneme Podcast</title>" +
                                    "<item><title>Bölüm 1</title><enclosure url=\"$base/1.wav\"/></item>" +
                                    "<item><title>Bölüm 2</title><enclosure url=\"$base/2.wav\"/></item>" +
                                    "</channel></rss>"
                                ).toByteArray()
                        } else if (path.startsWith("/logo")) {
                            "image/png" to png
                        } else {
                            "audio/wav" to wav
                        }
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
