package com.yasincarplay.dashboard

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.util.LruCache
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import androidx.car.app.connection.CarConnection
import androidx.lifecycle.Observer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.yasincarplay.dashboard.Cockpit.dp
import com.yasincarplay.dashboard.Cockpit.iconButton
import com.yasincarplay.dashboard.Cockpit.menuKey
import com.yasincarplay.dashboard.Cockpit.metalBar
import com.yasincarplay.dashboard.Cockpit.metalButton
import com.yasincarplay.dashboard.Cockpit.panel
import com.yasincarplay.dashboard.Cockpit.text
import java.util.concurrent.Executors

/** Phone cockpit: menu on the left, media in the middle, speed on the right, controls below. */
class DashboardActivity : Activity() {

    private class Row(
        val title: String,
        val detail: String,
        val open: () -> Unit,
        val star: (() -> Unit)? = null,
        val starred: () -> Boolean = { false },
        val art: Uri? = null
    )

    private lateinit var store: Store
    private lateinit var speedometer: SpeedometerView
    private lateinit var heading: TextView
    private lateinit var status: TextView
    private lateinit var nowPlaying: TextView
    private lateinit var nowDetail: TextView
    private lateinit var artwork: ImageView
    private lateinit var playButton: ImageButton
    private lateinit var favoriteButton: ImageButton
    private lateinit var search: EditText
    private lateinit var connectionLabel: TextView
    private lateinit var gpsLabel: TextView
    private lateinit var carLabel: TextView
    private val menuKeys = mutableMapOf<String, View>()
    private var rows: List<Row> = emptyList()
    private val adapter = Rows()
    private var artAddress: Uri? = null
    private val artExecutor = Executors.newFixedThreadPool(4)
    private val pictures = LruCache<Uri, Bitmap>(120)
    private var carType: androidx.lifecycle.LiveData<Int>? = null
    private val carObserver = Observer<Int> {
        carLabel.text = if (it == CarConnection.CONNECTION_TYPE_PROJECTION) "● Android Auto bağlı" else "○ Android Auto yok"
        carLabel.setTextColor(if (it == CarConnection.CONNECTION_TYPE_PROJECTION) Cockpit.green else Cockpit.dim)
    }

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
            refreshStatus()
            refreshBar()
            handler.postDelayed(this, 1_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        applyKeepScreenOn()
        volumeControlStream = AudioManager.STREAM_MUSIC
        setContentView(buildLayout())
        carType = CarConnection(this).type.also { it.observeForever(carObserver) }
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
                if (voiceQuery == null && store.resumeOnOpen && controller?.mediaItemCount == 0) resumeLast()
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
        artExecutor.shutdownNow()
        carType?.removeObserver(carObserver)
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                it.hide(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    private fun applyKeepScreenOn() {
        if (store.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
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

    private fun buildLayout(): View {
        val menu = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listOf(
            Triple("RADYO", R.drawable.ic_radio, ::showStations),
            Triple("PODCAST", R.drawable.ic_podcast, ::showPodcasts),
            Triple("FAVORİLER", R.drawable.ic_star, ::showFavorites),
            Triple("SON DİNLENEN", R.drawable.ic_history, ::showRecents),
            Triple("SPOTIFY", R.drawable.ic_note, { openExternal(ExternalMedia.SPOTIFY) }),
            Triple("YOUTUBE MUSIC", R.drawable.ic_video, { openExternal(ExternalMedia.YOUTUBE_MUSIC) }),
            Triple("ASİSTAN", R.drawable.ic_mic, ::openAssistant),
            Triple("AYARLAR", R.drawable.ic_settings, ::showSettings)
        ).forEach { (name, icon, action) ->
            val key = menuKey(icon, name) {
                // Assistant only opens an overlay, so the shown page stays selected.
                if (name != "ASİSTAN") select(name)
                action()
            }
            menuKeys[name] = key
            menu.addView(key, LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(0, dp(2), 0, dp(2)) })
        }

        val clock = TextClock(this).apply {
            format24Hour = "HH:mm"
            format12Hour = "HH:mm"
            textSize = 20f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val date = TextClock(this).apply {
            format24Hour = "d MMMM EEEE"
            format12Hour = "d MMMM EEEE"
            textSize = 12f
            setTextColor(Cockpit.dim)
            setPadding(dp(10), 0, 0, 0)
        }
        connectionLabel = text(12f, Cockpit.dim)
        gpsLabel = text(12f, Cockpit.dim).apply { setPadding(dp(14), 0, dp(14), 0) }
        carLabel = text(12f, Cockpit.dim).apply { text = "○ Android Auto yok" }
        val statusBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(clock)
            addView(date)
            addView(text(13f, Cockpit.metal, true).apply {
                text = "YASIN DRIVE"
                letterSpacing = 0.35f
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(connectionLabel)
            addView(gpsLabel)
            addView(carLabel)
        }

        heading = text(18f, Color.WHITE, true)
        status = text(12f, Cockpit.dim)
        search = EditText(this).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            setHintTextColor(Cockpit.dim)
            background = panel(10)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
                    runSearch()
                }
                actionId == EditorInfo.IME_ACTION_SEARCH
            }
        }
        val list = ListView(this).apply {
            adapter = this@DashboardActivity.adapter
            divider = ColorDrawable(Cockpit.graphite)
            dividerHeight = dp(1)
            // Keeps the text field from grabbing the keyboard when the screen opens.
            isFocusableInTouchMode = true
            setOnItemClickListener { _, _, position, _ -> rows.getOrNull(position)?.open?.invoke() }
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
            addView(status)
        }
        val middle = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = panel()
            setPadding(dp(12), dp(8), dp(12), dp(4))
            addView(header)
            addView(search, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(4), 0, dp(4)) })
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }

        speedometer = SpeedometerView(this).apply { tag = "speedometer" }
        val upper = LinearLayout(this).apply {
            addView(middle, LinearLayout.LayoutParams(0, -1, 1.25f))
            addView(speedometer, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
        }
        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(upper, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(buildControls(), LinearLayout.LayoutParams(-1, dp(76)).apply { topMargin = dp(8) })
        }
        val body = LinearLayout(this).apply {
            addView(menu, LinearLayout.LayoutParams(dp(148), -1))
            addView(right, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8) })
        }

        select("RADYO")
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Cockpit.black)
            // Stay clear of the camera cut-out; the hidden system bars need no room.
            setOnApplyWindowInsetsListener { view, insets ->
                val cutout = insets.displayCutout
                view.setPadding(
                    dp(8) + (cutout?.safeInsetLeft ?: 0), dp(4) + (cutout?.safeInsetTop ?: 0),
                    dp(8) + (cutout?.safeInsetRight ?: 0), dp(6) + (cutout?.safeInsetBottom ?: 0)
                )
                insets
            }
            addView(statusBar, LinearLayout.LayoutParams(-1, dp(32)))
            addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }

    private fun buildControls(): View {
        artwork = ImageView(this).apply {
            background = panel(10)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        nowPlaying = text(16f, Color.WHITE, true)
        nowDetail = text(12f, Cockpit.metal)
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(6), 0)
            addView(nowPlaying)
            addView(nowDetail)
        }
        favoriteButton = iconButton(R.drawable.ic_star_outline, "Favori", false, ::toggleCurrentFavorite)
        playButton = iconButton(R.drawable.ic_play, "Oynat veya duraklat", true, ::playPause)
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = metalBar()
            setPadding(dp(10), dp(6), dp(10), dp(6))
            addView(artwork, LinearLayout.LayoutParams(dp(56), dp(56)))
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            fun add(button: View, width: Int, height: Int) =
                addView(button, LinearLayout.LayoutParams(dp(width), dp(height)).apply { marginStart = dp(6) })
            add(favoriteButton, 52, 52)
            add(iconButton(R.drawable.ic_volume_down, "Sesi kıs", false) { volume(AudioManager.ADJUST_LOWER) }, 52, 52)
            add(iconButton(R.drawable.ic_prev, "Önceki", false) { skip(false) }, 60, 56)
            add(playButton, 64, 64)
            add(iconButton(R.drawable.ic_next, "Sonraki", false) { skip(true) }, 60, 56)
            add(iconButton(R.drawable.ic_volume_up, "Sesi aç", false) { volume(AudioManager.ADJUST_RAISE) }, 52, 52)
        }
    }

    private fun select(name: String) {
        menuKeys.forEach { (key, view) -> view.background = metalButton(key == name) }
    }

    private fun volume(direction: Int) = getSystemService(AudioManager::class.java)
        .adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)

    private fun refreshStatus() {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val network = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
        connectionLabel.text = when {
            network == null -> "○ İnternet yok"
            network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "● Wi-Fi"
            network.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "● Mobil veri"
            else -> "● Bağlı"
        }
        connectionLabel.setTextColor(if (network == null) Cockpit.red else Cockpit.green)
        val fix = speedometer.speedKmh != null
        gpsLabel.text = if (fix) "● GPS" else "○ GPS"
        gpsLabel.setTextColor(if (fix) Cockpit.green else Cockpit.dim)
    }

    // ---- Lists ----

    private inner class Rows : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val view = recycled as? LinearLayout ?: newRow()
            val row = rows[position]
            (view.getChildAt(0) as ImageView).apply {
                visibility = if (row.art == null) View.GONE else View.VISIBLE
                loadPicture(this, row.art)
            }
            val texts = view.getChildAt(1) as LinearLayout
            (texts.getChildAt(0) as TextView).text = row.title
            (texts.getChildAt(1) as TextView).apply {
                text = row.detail
                visibility = if (row.detail.isBlank()) View.GONE else View.VISIBLE
            }
            (view.getChildAt(2) as ImageButton).apply {
                visibility = if (row.star == null) View.GONE else View.VISIBLE
                setImageResource(if (row.starred()) R.drawable.ic_star else R.drawable.ic_star_outline)
                imageTintList = ColorStateList.valueOf(if (row.starred()) Cockpit.red else Cockpit.metal)
                setOnClickListener { row.star?.invoke() }
            }
            return view
        }

        private fun newRow() = LinearLayout(this@DashboardActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(54)
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            addView(ImageView(context).apply {
                background = panel(8)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(10) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(16f, Color.WHITE))
                addView(text(12f, Cockpit.dim))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageButton(context).apply {
                contentDescription = "Favoriye ekle veya çıkar"
                background = null
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }, LinearLayout.LayoutParams(dp(50), dp(50)))
        }
    }

    private fun show(title: String, hint: String, newRows: List<Row>) {
        heading.text = title
        status.text = hint
        rows = newRows
        adapter.notifyDataSetChanged()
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

    private fun trackRows(tracks: List<Track>, changed: () -> Unit): List<Row> = tracks.mapIndexed { index, track ->
        Row(track.title, track.subtitle, { play(tracks, index) }, {
            store.toggleFavorite(track)
            changed()
        }, { store.isFavorite(track) }, Art.uri(track.art, track.id.startsWith("pod:")))
    }

    private fun showTracks(title: String, hint: String, tracks: List<Track>) {
        show(title, hint, trackRows(tracks) { showTracks(title, hint, tracks) })
    }

    private fun showStations() {
        podcastMode = false
        search.visibility = View.VISIBLE
        search.hint = "Radyo ara"
        search.text.clear()
        stations("")
    }

    private fun stations(query: String) = load("Radyo", { Net.stations(query) }) {
        showTracks("Radyo", if (it.isEmpty()) "Sonuç yok" else "${it.size} istasyon", it)
    }

    private fun showFavorites() {
        request++
        search.visibility = View.GONE
        val favorites = store.favorites()
        show("Favoriler", if (favorites.isEmpty()) "Yıldıza dokunarak ekleyin" else "${favorites.size} kayıt",
            trackRows(favorites, ::showFavorites))
    }

    private fun showRecents() {
        request++
        search.visibility = View.GONE
        val recents = store.recents()
        showTracks("Son Dinlenen", if (recents.isEmpty()) "Henüz bir şey çalınmadı" else "${recents.size} kayıt", recents)
    }

    private fun showPodcasts() {
        request++
        podcastMode = true
        search.visibility = View.VISIBLE
        search.hint = "Podcast ara veya RSS adresi yaz"
        search.text.clear()
        val podcasts = store.podcasts()
        show("Podcast", if (podcasts.isEmpty()) "Arayın, yıldızla abone olun" else "Abonelikler",
            podcastRows(podcasts) { showPodcasts() })
    }

    private fun podcastRows(podcasts: List<Podcast>, changed: () -> Unit): List<Row> = podcasts.map { podcast ->
        Row(podcast.title, "", { showEpisodes(podcast) }, {
            toast(if (store.togglePodcast(podcast)) "Abone olundu" else "Abonelik kaldırıldı")
            changed()
        }, { store.podcasts().any { it.feedUrl == podcast.feedUrl } }, Art.uri(podcast.art, true))
    }

    private fun showPodcastResults(title: String, hint: String, podcasts: List<Podcast>) {
        show(title, hint, podcastRows(podcasts) { showPodcastResults(title, hint, podcasts) })
    }

    private fun showEpisodes(podcast: Podcast) = load(podcast.title, { Net.feed(podcast.feedUrl).second }) {
        showTracks(podcast.title, if (it.isEmpty()) "Bölüm bulunamadı" else "${it.size} bölüm", it)
    }

    private fun showSettings() {
        request++
        search.visibility = View.GONE
        fun onOff(value: Boolean) = if (value) "Açık" else "Kapalı"
        show("Ayarlar", "Sürüm $version", listOf(
            Row("Ekran açık kalsın", onOff(store.keepScreenOn), {
                store.keepScreenOn = !store.keepScreenOn
                applyKeepScreenOn()
                showSettings()
            }),
            Row("Açılışta son yayını çal", onOff(store.resumeOnOpen), {
                store.resumeOnOpen = !store.resumeOnOpen
                showSettings()
            }),
            Row("Konum izni", "Hız göstergesi için", {
                startSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }),
            Row("Spotify / YouTube Music kontrolü", "Bildirim erişimi ayarını açar", {
                startSafely(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }),
            Row("Android Auto'da görünmüyorsa", "Kurulum adımlarını göster", {
                AlertDialog.Builder(this)
                    .setTitle("Android Auto")
                    .setMessage(
                        "1. Telefonda Android Auto ayarlarını açın.\n" +
                            "2. En alttaki sürüm yazısına 10 kez dokunun.\n" +
                            "3. Sağ üst menüden Geliştirici ayarları → Bilinmeyen kaynaklar'ı açın.\n" +
                            "4. Telefonu araca yeniden bağlayın."
                    )
                    .setPositiveButton("Tamam", null)
                    .show()
            })
        ))
    }

    private fun runSearch() {
        val query = search.text.toString().trim()
        when {
            !podcastMode -> stations(query)
            query.isEmpty() -> showPodcasts()
            query.startsWith("http://") || query.startsWith("https://") ->
                load("Podcast", { Podcast(query, Net.feed(query).first.ifEmpty { query }) }) {
                    showPodcastResults("Podcast", "Yıldızla abone olun", listOf(it))
                }
            else -> load("Podcast", { Net.searchPodcasts(query) }) {
                showPodcastResults("Podcast", if (it.isEmpty()) "Sonuç yok" else "Yıldızla abone olun", it)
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
        val playing: Boolean
        var address: Uri? = null
        var cover: Bitmap? = null
        if (pkg != null) {
            val other = ExternalMedia.controller(this, pkg)
            nowPlaying.text = other?.let { ExternalMedia.describe(it) }?.ifEmpty { null } ?: "Harici uygulama"
            nowDetail.text = if (pkg == ExternalMedia.SPOTIFY) "Spotify" else "YouTube Music"
            playing = other != null && ExternalMedia.isPlaying(other)
            cover = other?.let { ExternalMedia.cover(it) }
        } else {
            val metadata = controller?.mediaMetadata
            nowPlaying.text = metadata?.title?.toString()?.ifBlank { null } ?: "Bir istasyon veya bölüm seçin"
            nowDetail.text = if (controller?.playbackState == Player.STATE_BUFFERING) "Bağlanıyor…"
            else metadata?.artist?.toString().orEmpty()
            playing = controller?.isPlaying == true
            address = metadata?.artworkUri
        }
        playButton.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        val track = if (pkg == null) controller?.currentMediaItem?.toTrack() else null
        val saved = track != null && store.isFavorite(track)
        favoriteButton.setImageResource(if (saved) R.drawable.ic_star else R.drawable.ic_star_outline)
        favoriteButton.imageTintList = ColorStateList.valueOf(if (saved) Cockpit.red else Color.WHITE)
        if (cover != null) {
            artAddress = null
            artwork.tag = null
            artwork.setImageBitmap(cover)
        } else if (address != artAddress || artwork.drawable == null) {
            artAddress = address
            loadPicture(artwork, address ?: Art.uri("", false))
        }
    }

    /** Station logos and covers come from the same cache the car reads. */
    private fun loadPicture(view: ImageView, address: Uri?) {
        view.tag = address
        val known = address?.let { pictures.get(it) }
        view.setImageBitmap(known)
        if (address == null || known != null || artExecutor.isShutdown) return
        artExecutor.execute {
            val bitmap = runCatching {
                contentResolver.openInputStream(address)?.use { BitmapFactory.decodeStream(it) }
            }.getOrNull() ?: return@execute
            handler.post {
                pictures.put(address, bitmap)
                if (view.tag == address) view.setImageBitmap(bitmap)
            }
        }
    }

    private fun toggleCurrentFavorite() {
        val track = if (external == null) controller?.currentMediaItem?.toTrack() else null
        if (track == null) return toast("Önce bir yayın seçin")
        store.toggleFavorite(track)
        toast(if (store.isFavorite(track)) "Favorilere eklendi" else "Favorilerden çıkarıldı")
        if (heading.text == "Favoriler") showFavorites() else adapter.notifyDataSetChanged()
        refreshBar()
    }

    private fun resumeLast() {
        val (tracks, index) = store.lastQueue()
        if (tracks.isNotEmpty()) play(tracks, index.coerceIn(tracks.indices))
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

    private val version: String
        get() = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
