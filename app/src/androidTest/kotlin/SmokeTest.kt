import android.content.ComponentName
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yasincarplay.dashboard.DashboardActivity
import com.yasincarplay.dashboard.PlaybackService
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class SmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun dashboardOpens() {
        ActivityScenario.launch(DashboardActivity::class.java).use { instrumentation.waitForIdleSync() }
    }

    /** What Android Auto does first: connect to the service and list the root folders. */
    @Test
    fun browseTreeHasThreeFolders() {
        val context = instrumentation.targetContext
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        lateinit var future: com.google.common.util.concurrent.ListenableFuture<MediaBrowser>
        instrumentation.runOnMainSync { future = MediaBrowser.Builder(context, token).buildAsync() }
        val browser = future.get(20, TimeUnit.SECONDS)
        lateinit var children: com.google.common.util.concurrent.ListenableFuture<
            androidx.media3.session.LibraryResult<com.google.common.collect.ImmutableList<androidx.media3.common.MediaItem>>>
        instrumentation.runOnMainSync { children = browser.getChildren(PlaybackService.ROOT, 0, 100, null) }
        val titles = children.get(20, TimeUnit.SECONDS).value!!.map { it.mediaMetadata.title.toString() }
        assertEquals(listOf("Favoriler", "Radyo", "Podcast"), titles)
        instrumentation.runOnMainSync { browser.release() }
    }
}
