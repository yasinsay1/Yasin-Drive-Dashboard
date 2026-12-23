package com.yasincarplay.dashboard

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executors

/** Phone dashboard: shortcuts on the left, library in the middle, speed on the right. */
class DashboardActivity : Activity() {

    private class Row(val label: String, val open: () -> Unit, val hold: (() -> Unit)? = null)

    private lateinit var store: Store
    private lateinit var speedometer: SpeedometerView
    private lateinit var heading: TextView
    private lateinit var status: TextView
    private lateinit var nowPlaying: TextView
    private lateinit var playButton: Button
    private lateinit var search: EditText
    private lateinit var adapter: ArrayAdapter<String>
    private var rows: List<Row> = emptyList()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    /** Package of Spotify or YouTube Music while the bottom bar controls it, else null. */
    private var external: String? = null

    /** Which search the text field runs, and a counter that drops late network replies. */
    private var podcastMode = false
    private var request = 0
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var lastFix = 0L

    /** A "play X" voice request waiting for the player to connect. */
    private var voiceQuery: String? = null

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!location.hasSpeed()) return
            lastFix = System.currentTimeMillis()
            val kmh = location.speed * 3.6f
            speedometer.speedKmh = if (kmh < 2f) 0f else kmh
        }

        override fun onProviderDisabled(provider: String) {
            speedometer.speedKmh = null
        }

        override fun onProviderEnabled(provider: String) = Unit

        @Deprecated("Needed on Android 9 and 10")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private val tick = object : Runnable {
        override fun run() {
            if (System.currentTimeMillis() - lastFix > 5_000) speedometer.speedKmh = null
            refreshBar()
            handler.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildLayout())
        showStations()
        readVoiceQuery(intent)
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1
            )
        }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            if (controllerFuture === future && !future.isCancelled) {
                controller = future.get()
                controller?.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) = refreshBar()
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) =
                        toast("Yayın açılamadı")
                })
                refreshBar()
                playVoiceQuery()
            }
        }, mainExecutor)
        startGps()
        handler.post(tick)
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        getSystemService(LocationManager::class.java).removeUpdates(locationListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readVoiceQuery(intent)
        playVoiceQuery()
    }

    private fun readVoiceQuery(intent: Intent) {
        if (intent.action != MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        voiceQuery = intent.getStringExtra(SearchManager.QUERY).orEmpty()
    }

    /** The service turns a search query into matching stations. */
    private fun playVoiceQuery() {
        val query = voiceQuery ?: return
        val player = controller ?: return
        voiceQuery = null
        external = null
        val item = MediaItem.Builder()
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery(query).build())
            .build()
        player.setMediaItem(item)
        player.prepare()
        player.play()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        startGps()
    }

    private fun startGps() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        val manager = getSystemService(LocationManager::class.java)
        if (LocationManager.GPS_PROVIDER in manager.allProviders) {
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, locationListener)
        }
    }

    // ---- Layout ----

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        setTextColor(Color.WHITE)
        background = panel(Color.rgb(34, 36, 42), Color.rgb(14, 15, 18))
        setOnClickListener { action() }
    }

    private fun panel(top: Int, bottom: Int) =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)).apply {
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), Color.rgb(90, 94, 104))
        }

    private fun label(size: Float, color: Int) = TextView(this).apply {
        textSize = size
        setTextColor(color)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun buildLayout(): View {
        val menu = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listOf(
            "Radyo" to ::showStations,
            "Podcast" to ::showPodcasts,
            "Favoriler" to ::showFavorites,
            "Spotify" to { openExternal(ExternalMedia.SPOTIFY) },
            "YT Music" to { openExternal(ExternalMedia.YOUTUBE_MUSIC) },
            "Asistan" to ::openAssistant
        ).forEach { (name, action) ->
            menu.addView(button(name) { action() }, LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(0, dp(2), 0, dp(2)) })
        }

        heading = label(20f, Color.WHITE)
        status = label(13f, Color.GRAY)
        search = EditText(this).apply {
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) runSearch()
                actionId == EditorInfo.IME_ACTION_SEARCH
            }
        }
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf<String>())
        val list = ListView(this).apply {
            adapter = this@DashboardActivity.adapter
            setOnItemClickListener { _, _, position, _ -> rows.getOrNull(position)?.open?.invoke() }
            setOnItemLongClickListener { _, _, position, _ ->
                rows.getOrNull(position)?.hold?.invoke()
                true
            }
        }
        val middle = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
            addView(heading)
            addView(search, LinearLayout.LayoutParams(-1, -2))
            addView(status)
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }

        speedometer = SpeedometerView(this)
        val top = LinearLayout(this).apply {
            addView(menu, LinearLayout.LayoutParams(dp(110), -1))
            addView(middle, LinearLayout.LayoutParams(0, -1, 1.2f))
            addView(speedometer, LinearLayout.LayoutParams(0, -1, 1f))
        }

        nowPlaying = label(17f, Color.WHITE).apply { setPadding(dp(12), 0, dp(12), 0) }
        playButton = button("▶") { playPause() }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = panel(Color.rgb(120, 124, 134), Color.rgb(28, 30, 36))
            setPadding(dp(6), dp(4), dp(6), dp(4))
            addView(nowPlaying, LinearLayout.LayoutParams(0, -2, 1f))
            addView(button("⏮") { skip(false) }, LinearLayout.LayoutParams(dp(72), dp(52)))
            addView(playButton, LinearLayout.LayoutParams(dp(72), dp(52)))
            addView(button("⏭") { skip(true) }, LinearLayout.LayoutParams(dp(72), dp(52)))
        }

        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            fitsSystemWindows = true
            addView(top, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(-1, -2))
        }
    }

    // ---- Lists ----

    private fun show(title: String, hint: String, newRows: List<Row>) {
        heading.text = title
        status.text = hint
        rows = newRows
        adapter.clear()
        adapter.addAll(newRows.map { it.label })
    }

    private fun <T> load(title: String, work: () -> T, done: (T) -> Unit) {
        val id = ++request
        show(title, "Yükleniyor…", emptyList())
        executor.execute {
            val result = runCatching(work)
            handler.post {
                if (id != request || isDestroyed) return@post
                result.onSuccess(done).onFailure { show(title, "Alınamadı. İnternet bağlantısını kontrol edin.", emptyList()) }
            }
        }
    }

    private fun trackRows(tracks: List<Track>) = tracks.mapIndexed { index, track ->
        Row(
            (if (store.isFavorite(track)) "★ " else "") + track.title,
            { play(tracks, index) },
            {
                store.toggleFavorite(track)
                toast(if (store.isFavorite(track)) "Favorilere eklendi" else "Favorilerden çıkarıldı")
            }
        )
    }

    private fun showStations() {
        podcastMode = false
        search.visibility = View.VISIBLE
        search.hint = "Radyo ara"
        stations("")
    }

    private fun stations(query: String) = load("Radyo", { Net.stations(query) }) {
        show("Radyo", if (it.isEmpty()) "Sonuç yok" else "Dokun: çal • Basılı tut: favori", trackRows(it))
    }

    private fun showFavorites() {
        request++
        search.visibility = View.GONE
        val favorites = store.favorites()
        show("Favoriler", if (favorites.isEmpty()) "Henüz favori yok" else "Basılı tut: çıkar", favorites.mapIndexed { index, track ->
            Row(track.title, { play(favorites, index) }, {
                store.toggleFavorite(track)
                showFavorites()
            })
        })
    }

    private fun showPodcasts() {
        request++
        podcastMode = true
        search.visibility = View.VISIBLE
        search.hint = "Podcast ara veya RSS adresi yaz"
        val podcasts = store.podcasts()
        show("Podcast", if (podcasts.isEmpty()) "Arayın; basılı tutarak abone olun" else "Basılı tut: aboneliği kaldır",
            podcastRows(podcasts) { showPodcasts() })
    }

    private fun podcastRows(podcasts: List<Podcast>, changed: () -> Unit) = podcasts.map { podcast ->
        Row(podcast.title, { showEpisodes(podcast) }, {
            toast(if (store.togglePodcast(podcast)) "Abone olundu" else "Abonelik kaldırıldı")
            changed()
        })
    }

    private fun showEpisodes(podcast: Podcast) = load(podcast.title, { Net.feed(podcast.feedUrl).second }) {
        show(podcast.title, if (it.isEmpty()) "Bölüm bulunamadı" else "Dokun: çal • Basılı tut: favori", trackRows(it))
    }

    private fun runSearch() {
        val query = search.text.toString().trim()
        when {
            !podcastMode -> stations(query)
            query.isEmpty() -> showPodcasts()
            query.startsWith("http://") || query.startsWith("https://") ->
                load("Podcast", { Podcast(query, Net.feed(query).first.ifEmpty { query }) }) {
                    show("Podcast", "Basılı tut: abone ol", podcastRows(listOf(it)) {})
                }
            else -> load("Podcast", { Net.searchPodcasts(query) }) {
                show("Podcast", if (it.isEmpty()) "Sonuç yok" else "Basılı tut: abone ol", podcastRows(it) {})
            }
        }
    }

    // ---- Playback ----

    private fun play(tracks: List<Track>, index: Int) {
        val player = controller ?: return toast("Oynatıcı hazırlanıyor")
        external?.let { ExternalMedia.controller(this, it)?.transportControls?.pause() }
        external = null
        player.setMediaItems(tracks.map { it.toMediaItem() }, index, 0L)
        player.prepare()
        player.play()
    }

    private fun playPause() {
        val pkg = external
        if (pkg != null) {
            val other = ExternalMedia.controller(this, pkg) ?: return openExternal(pkg)
            if (ExternalMedia.isPlaying(other)) other.transportControls.pause() else other.transportControls.play()
        } else {
            val player = controller ?: return
            if (player.isPlaying) {
                player.pause()
            } else {
                player.prepare()
                player.play()
            }
        }
    }

    private fun skip(forward: Boolean) {
        val pkg = external
        if (pkg != null) {
            val controls = ExternalMedia.controller(this, pkg)?.transportControls ?: return
            if (forward) controls.skipToNext() else controls.skipToPrevious()
        } else {
            if (forward) controller?.seekToNext() else controller?.seekToPrevious()
        }
    }

    private fun refreshBar() {
        val pkg = external
        if (pkg != null) {
            val other = ExternalMedia.controller(this, pkg)
            nowPlaying.text = other?.let { ExternalMedia.describe(it) }?.ifEmpty { null } ?: "Harici uygulama"
            playButton.text = if (other != null && ExternalMedia.isPlaying(other)) "⏸" else "▶"
        } else {
            val metadata = controller?.mediaMetadata
            nowPlaying.text = listOfNotNull(metadata?.title, metadata?.artist)
                .filter { it.isNotBlank() }
                .joinToString(" • ")
                .ifEmpty { "Bir istasyon veya bölüm seçin" }
            playButton.text = if (controller?.isPlaying == true) "⏸" else "▶"
        }
    }

    private fun openExternal(packageName: String) {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
            ?: return toast("Uygulama telefonda yüklü değil")
        external = packageName
        controller?.pause()
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        if (ComponentName(this, ExternalMediaListener::class.java).flattenToString() in enabled) {
            startActivity(launch)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Medya kontrolü izni")
            .setMessage("Parça adını görmek ve oynat/geç düğmelerini kullanmak için bildirim erişimi gerekir. Bildirimleriniz okunmaz.")
            .setPositiveButton("İzin ayarları") { _, _ -> startSafely(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            .setNegativeButton("Sadece aç") { _, _ -> startActivity(launch) }
            .show()
    }

    private fun openAssistant() = startSafely(Intent(Intent.ACTION_VOICE_COMMAND))

    private fun startSafely(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            toast("Bu telefonda açılamadı")
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
