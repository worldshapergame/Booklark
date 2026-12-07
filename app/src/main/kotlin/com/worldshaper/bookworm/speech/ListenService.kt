package com.worldshaper.bookworm.speech

import android.app.PendingIntent
import android.content.Intent
import android.os.Looper
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.worldshaper.bookworm.BookwormApp
import com.worldshaper.bookworm.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Reading aloud, for the rest of the phone: the notification with its buttons, the lock screen, headset and car
 * buttons. The voice itself is the [Narrator]'s; this only shows it and passes the buttons on.
 */
class ListenService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val narrator = (application as BookwormApp).graph.narrator
        val player = Buttons(NarratorPlayer(narrator, Looper.getMainLooper()), narrator)
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        narrator.state.value?.let { open.putExtra(MainActivity.EXTRA_BOOK, it.book) }
        session = MediaSession.Builder(this, player)
            .setSessionActivity(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        scope.launch {
            narrator.state.collect { s ->
                (player.wrappedPlayer as NarratorPlayer).update()
                // nothing being read any more: the service goes too
                if (s == null) stopSelf()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // the app swiped away while paused: nothing to keep going for
        val player = session?.player
        if (player == null || !player.playWhenReady || player.playbackState == Player.STATE_ENDED) stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    /** Next and previous are sentences, which a player with one item would not pass on. */
    private class Buttons(player: Player, private val narrator: Narrator) : ForwardingPlayer(player) {
        override fun seekToNext() = narrator.skip(1)
        override fun seekToNextMediaItem() = narrator.skip(1)
        override fun seekToPrevious() = narrator.skip(-1)
        override fun seekToPreviousMediaItem() = narrator.skip(-1)
        override fun seekForward() = narrator.skip(3)
        override fun seekBack() = narrator.skip(-3)
    }
}

/** The narrator as a media player: one item, the book, playing or paused, with sentences to skip. */
internal class NarratorPlayer(private val narrator: Narrator, looper: Looper) : SimpleBasePlayer(looper) {
    fun update() = invalidateState()

    override fun getState(): State {
        val s = narrator.state.value
        val commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP, Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_METADATA, Player.COMMAND_GET_TIMELINE, Player.COMMAND_RELEASE,
            )
            .apply {
                if (s != null) addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_FORWARD, Player.COMMAND_SEEK_BACK)
            }
            .build()
        val b = State.Builder().setAvailableCommands(commands)
        if (s == null) return b.setPlaybackState(Player.STATE_IDLE).setPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST).build()
        val metadata = MediaMetadata.Builder()
            .setTitle(s.title)
            .setArtist(s.author)
            .setAlbumTitle(s.title)
            .setDisplayTitle(s.title)
            .setSubtitle(s.utterance?.text?.take(120))
            .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
            .build()
        val item = MediaItem.Builder().setMediaId("book:${s.book}").setMediaMetadata(metadata).build()
        val state = when {
            s.ended -> Player.STATE_ENDED
            s.waiting && s.playing -> Player.STATE_BUFFERING
            else -> Player.STATE_READY
        }
        return b
            .setPlaylist(listOf(MediaItemData.Builder(s.book).setMediaItem(item).setMediaMetadata(metadata).build()))
            .setCurrentMediaItemIndex(0)
            .setPlaybackState(state)
            .setPlayWhenReady(s.playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) narrator.play() else narrator.pause()
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleStop(): ListenableFuture<*> {
        narrator.stop()
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> narrator.skip(1)
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> narrator.skip(-1)
        }
        return Futures.immediateVoidFuture()
    }
}
