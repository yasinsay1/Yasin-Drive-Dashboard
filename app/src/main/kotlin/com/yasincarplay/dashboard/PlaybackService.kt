package com.yasincarplay.dashboard

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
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
        })
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, DashboardActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        session = MediaLibrarySession.Builder(this, player, Callback()).setSessionActivity(open).build()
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
        session.release()
        player.release()
        executor.shutdown()
        super.onDestroy()
    }

    private fun children(parentId: String): List<MediaItem>? {
        val items = when {
            parentId == ROOT -> return listOf(
                folder(FAVORITES, "Favoriler"), folder(RADIO, "Radyo"), folder(PODCASTS, "Podcast")
            )
            parentId == FAVORITES -> store.favorites().map { it.toMediaItem() }
            parentId == RADIO -> Net.stations().map { it.toMediaItem() }
            parentId == PODCASTS -> return store.podcasts().map { folder(FEED + it.feedUrl, it.title, it.art) }
            parentId.startsWith(FEED) -> Net.feed(parentId.removePrefix(FEED)).second.map { it.toMediaItem() }
            else -> return null
        }
        lists[parentId] = items
        return items
    }

    private fun find(mediaId: String): Pair<List<MediaItem>, Int>? {
        val candidates = lists.values + listOf(store.favorites().map { it.toMediaItem() })
        for (list in candidates) {
            val index = list.indexOfFirst { it.mediaId == mediaId }
            if (index >= 0) return list to index
        }
        return null
    }

    /** Turns what a controller sent (an id, an address or a voice query) into playable items. */
    private fun resolve(item: MediaItem): List<MediaItem> {
        item.requestMetadata.mediaUri?.let { return listOf(item.buildUpon().setUri(it).build()) }
        item.requestMetadata.searchQuery?.let { query -> return Net.stations(query).map { it.toMediaItem() } }
        return find(item.mediaId)?.let { listOf(it.first[it.second]) } ?: emptyList()
    }

    private inner class Callback : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> =
            com.google.common.util.concurrent.Futures.immediateFuture(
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
                    val from = (page.toLong() * pageSize).coerceAtMost(all.size.toLong()).toInt()
                    val to = (from.toLong() + pageSize).coerceAtMost(all.size.toLong()).toInt()
                    LibraryResult.ofItemList(all.subList(from, to), params)
                }
            } catch (e: Exception) {
                LibraryResult.ofError(SessionError.ERROR_IO)
            }
        })

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> = executor.submit(Callable {
            mediaItems.flatMap { resolve(it) }.toMutableList()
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
                MediaSession.MediaItemsWithStartPosition(found.first, found.second, startPositionMs)
            } else {
                MediaSession.MediaItemsWithStartPosition(mediaItems.flatMap { resolve(it) }, startIndex, startPositionMs)
            }
        })
    }

    companion object {
        const val ROOT = "root"
        const val FAVORITES = "favorites"
        const val RADIO = "radio"
        const val PODCASTS = "podcasts"
        const val FEED = "feed:"
    }
}
