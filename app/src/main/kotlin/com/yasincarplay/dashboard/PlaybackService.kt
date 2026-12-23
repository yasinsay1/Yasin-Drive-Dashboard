package com.yasincarplay.dashboard

import android.app.PendingIntent
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Plays radio and podcasts, and exposes the browse tree that Android Auto shows. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaLibrarySession
    private lateinit var store: Store
    private val executor = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(3))

    /** Lists already sent to a browser, so a chosen item can be queued with its neighbours. */
    private val lists = ConcurrentHashMap<String, List<MediaItem>>()

    private val handler = Handler(Looper.getMainLooper())
    private var retries = 0
    private val favoriteCommand = SessionCommand(COMMAND_FAVORITE, Bundle.EMPTY)

    /** Episode lengths seen while playing; needed after the player has already moved on. */
    private val durations = HashMap<String, Long>()

    private val progressTick = object : Runnable {
        override fun run() {
            saveProgress()
            handler.postDelayed(this, PROGRESS_MS)
        }
    }

    private fun saveProgress() {
        val id = player.currentMediaItem?.mediaId ?: return
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: return
        durations[id] = duration
        saveProgress(id, player.currentPosition, duration)
    }

    private fun saveProgress(id: String, positionMs: Long, durationMs: Long) {
        if (id.startsWith("pod:") && positionMs > 0 && durationMs > 0) {
            store.saveProgress(id, Progress(positionMs, durationMs))
        }
    }

    private val storeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "favorites") {
            updateFavoriteButton()
            session.notifyChildrenChanged(FAVORITES, store.favorites().size, null)
        } else if (key == "podcasts") {
            session.notifyChildrenChanged(PODCASTS, store.podcasts().size, null)
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        val attributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(attributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(object : Player.Listener {
            override fun onMetadata(metadata: Metadata) = showSongName(metadata)

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED)) {
                    saveQueue()
                    updateFavoriteButton()
                }
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED) &&
                    player.isPlaying
                ) {
                    player.currentMediaItem?.toTrack()?.let {
                        store.addRecent(it)
                        session.notifyChildrenChanged(RECENTS, store.recents().size, null)
                    }
                }
                if (player.playbackState == Player.STATE_READY) retries = 0
            }

            override fun onPlayerError(error: PlaybackException) = retry(error)

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                handler.removeCallbacks(progressTick)
                if (isPlaying) handler.postDelayed(progressTick, PROGRESS_MS) else saveProgress()
            }

            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                // The position of the episode being left is only available here.
                val id = old.mediaItem?.mediaId ?: return
                if (id != new.mediaItem?.mediaId) {
                    saveProgress(id, old.positionMs, durations[id] ?: 0L)
                }
            }

            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_SEEK || item == null) return
                val resume = store.progress(item.mediaId)?.resumeMs ?: 0L
                if (resume > 0) player.seekTo(resume)
            }
        })
        val artwork = CarArtworkLoader(this) { player.currentMediaItem?.mediaMetadata?.artworkUri }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, DashboardActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        session = MediaLibrarySession.Builder(this, player, Callback()).setSessionActivity(open).setBitmapLoader(artwork).build()
        updateFavoriteButton()
        store.watch(storeListener)
    }

    /** Live streams drop when the car loses signal; reconnect a few times with growing pauses. */
    private fun retry(error: PlaybackException) {
        if (!player.playWhenReady || retries >= MAX_RETRIES) return
        retries++
        val live = error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW
        handler.postDelayed({
            if (player.playWhenReady && player.playbackState == Player.STATE_IDLE) {
                if (live) player.seekToDefaultPosition()
                player.prepare()
            }
        }, retries * 2_000L)
    }

    private fun saveQueue() {
        if (player.mediaItemCount == 0) return
        val items = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
        val current = items[player.currentMediaItemIndex].mediaId
        val tracks = items.mapNotNull { it.toTrack() }
        store.saveLastQueue(tracks, tracks.indexOfFirst { it.id == current }.coerceAtLeast(0))
    }

    /** The heart button shown next to the transport controls in the car and notification. */
    private fun updateFavoriteButton() {
        val track = player.currentMediaItem?.toTrack()
        val saved = track != null && store.isFavorite(track)
        val button = CommandButton.Builder(
            if (saved) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
        )
            .setDisplayName(if (saved) "Favorilerden çıkar" else "Favorilere ekle")
            .setSessionCommand(favoriteCommand)
            .build()
        session.setMediaButtonPreferences(ImmutableList.of(button))
    }

    /** Stations that send ICY data get the current song as the subtitle. */
    private fun showSongName(metadata: Metadata) {
        val song = (0 until metadata.length())
            .mapNotNull { (metadata.get(it) as? IcyInfo)?.title }
            .firstOrNull { it.isNotBlank() } ?: return
        val item = player.currentMediaItem ?: return
        if (item.mediaMetadata.artist?.toString() == song) return
        val updated = item.mediaMetadata.buildUpon().setArtist(song).build()
        player.replaceMediaItem(player.currentMediaItemIndex, item.buildUpon().setMediaMetadata(updated).build())
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        store.unwatch(storeListener)
        session.release()
        player.release()
        executor.shutdown()
        super.onDestroy()
    }

    private fun item(track: Track) = track.toMediaItem(store.progress(track.id))

    private fun icon(name: String) = Uri.parse("android.resource://$packageName/drawable/$name")

    private fun children(parentId: String): List<MediaItem>? {
        val items = when {
            // Android Auto shows at most four root entries, as tabs with these icons.
            parentId == ROOT -> return listOf(
                folder(RADIO, "Radyo", icon("ic_radio")),
                folder(PODCASTS, "Podcast", icon("ic_podcast"), grid = true),
                folder(FAVORITES, "Favoriler", icon("ic_star")),
                folder(RECENTS, "Son Dinlenen", icon("ic_history"))
            )
            parentId == RECENTS -> store.recents().map { item(it) }
            parentId == FAVORITES -> store.favorites().map { item(it) }
            parentId == RADIO -> Net.stations().map { it.toMediaItem() }
            // Without subscriptions the car would show an empty screen, so offer some Turkish shows.
            parentId == PODCASTS -> return store.podcasts().ifEmpty { Net.searchPodcasts("türkçe") }
                .map { folder(FEED + it.feedUrl, it.title, Art.uri(it.art, true)) }
            parentId.startsWith(FEED) -> Net.feed(parentId.removePrefix(FEED)).second.map { item(it) }
            else -> return null
        }
        lists[parentId] = items
        return items
    }

    /** Looks in the lists already loaded, then reloads: the process may have restarted since browsing. */
    private fun find(mediaId: String): Pair<List<MediaItem>, Int>? {
        fun search(list: List<MediaItem>) = list.indexOfFirst { it.mediaId == mediaId }.takeIf { it >= 0 }?.let { list to it }
        val saved = listOf(store.favorites(), store.recents(), store.lastQueue().first)
            .map { tracks -> tracks.map { it.toMediaItem() } }
        (lists.values + saved).forEach { list -> search(list)?.let { return it } }
        return try {
            if (mediaId.startsWith("radio:")) {
                search(children(RADIO).orEmpty())
            } else {
                store.podcasts().firstNotNullOfOrNull { search(children(FEED + it.feedUrl).orEmpty()) }
            }
        } catch (_: Exception) {
            null
        }
    }

    /** What to play for a spoken request. */
    private fun voiceResults(raw: String): List<Track> {
        val query = parseVoiceQuery(raw)
        fun matches(name: String) = name.contains(query.term, ignoreCase = true)
        return when (query.kind) {
            VoiceKind.ANYTHING -> {
                val (last, index) = store.lastQueue()
                if (last.isNotEmpty()) last.drop(index) + last.take(index)
                else store.favorites().ifEmpty { Net.stations() }
            }
            VoiceKind.FAVORITES -> store.favorites().let { all -> all.filter { matches(it.title) }.ifEmpty { all } }
            VoiceKind.PODCAST -> {
                val show = store.podcasts().firstOrNull { matches(it.title) }
                    ?: Net.searchPodcasts(query.term.ifEmpty { "türkçe" }).firstOrNull()
                show?.let { Net.feed(it.feedUrl).second }.orEmpty()
            }
            VoiceKind.RADIO -> store.favorites().filter { matches(it.title) }
                .ifEmpty { Net.stations(query.term) }
                .ifEmpty { Net.stations(raw.trim()) }
        }
    }

    /** Turns what a controller sent (an id, an address or a voice query) into playable items. */
    private fun resolve(item: MediaItem): List<MediaItem> {
        item.requestMetadata.mediaUri?.let { return listOf(item.buildUpon().setUri(it).build()) }
        item.requestMetadata.searchQuery?.let { query -> return voiceResults(query).map { it.toMediaItem() } }
        return find(item.mediaId)?.let { listOf(it.first[it.second]) } ?: emptyList()
    }

    private fun page(all: List<MediaItem>, page: Int, pageSize: Int): List<MediaItem> {
        val from = (page.toLong() * pageSize).coerceAtMost(all.size.toLong()).toInt()
        val to = (from.toLong() + pageSize).coerceAtMost(all.size.toLong()).toInt()
        return all.subList(from, to)
    }

    /** A podcast episode picked again continues where it stopped. */
    private fun startAt(items: List<MediaItem>, index: Int, positionMs: Long): MediaSession.MediaItemsWithStartPosition {
        val at = if (index in items.indices) index else 0
        val start = positionMs.takeIf { it > 0 }
            ?: items.getOrNull(at)?.let { store.progress(it.mediaId)?.resumeMs }?.takeIf { it > 0 }
        return MediaSession.MediaItemsWithStartPosition(items, at, start ?: C.TIME_UNSET)
    }

    private inner class Callback : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(
                LibraryResult.ofItem(folder(ROOT, "Yasin Drive"), params)
            )

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = executor.submit(Callable {
            try {
                val all = children(parentId)
                if (all == null) {
                    LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                } else {
                    LibraryResult.ofItemList(page(all, page, pageSize), params)
                }
            } catch (e: Exception) {
                LibraryResult.ofError(SessionError.ERROR_IO)
            }
        })

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(
                MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                    .add(favoriteCommand).build()
            )
            .build()

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            val track = player.currentMediaItem?.toTrack()
            if (customCommand.customAction != COMMAND_FAVORITE || track == null) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
            }
            store.toggleFavorite(track)
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<Void>> {
            executor.execute {
                val found = runCatching { voiceResults(query).map { it.toMediaItem() } }.getOrDefault(emptyList())
                lists[SEARCH + query] = found
                session.notifySearchResultChanged(browser, query, found.size, params)
            }
            return Futures.immediateFuture(LibraryResult.ofVoid(params))
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = Futures.immediateFuture(
            LibraryResult.ofItemList(page(lists[SEARCH + query].orEmpty(), page, pageSize), params)
        )

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = executor.submit(Callable {
            val (tracks, index) = store.lastQueue()
            if (tracks.isEmpty()) throw UnsupportedOperationException("Nothing to resume")
            startAt(tracks.map { it.toMediaItem() }, index, C.TIME_UNSET)
        })

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> = executor.submit(Callable {
            val items = mediaItems.flatMap { resolve(it) }
            // Failing leaves the current playback alone; an empty list would clear it.
            if (items.isEmpty()) throw UnsupportedOperationException("Nothing found")
            items.toMutableList()
        })

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = executor.submit(Callable {
            // A single id picked in the car queues its whole list, so next/previous work.
            val single = mediaItems.singleOrNull()
                ?.takeIf { it.requestMetadata.mediaUri == null && it.requestMetadata.searchQuery == null }
            val found = single?.let { find(it.mediaId) }
            if (found != null) {
                startAt(found.first, found.second, startPositionMs)
            } else {
                val items = mediaItems.flatMap { resolve(it) }
                if (items.isEmpty()) throw UnsupportedOperationException("Nothing found")
                startAt(items, startIndex, startPositionMs)
            }
        })
    }

    companion object {
        const val ROOT = "root"
        const val FAVORITES = "favorites"
        const val RADIO = "radio"
        const val PODCASTS = "podcasts"
        const val RECENTS = "recents"
        const val FEED = "feed:"
        private const val PROGRESS_MS = 5_000L
        const val COMMAND_FAVORITE = "toggle_favorite"
        private const val SEARCH = "search:"
        private const val MAX_RETRIES = 5
    }
}
