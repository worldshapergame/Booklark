package com.brainiac.booklark.speech

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.brainiac.booklark.BooklarkApp
import com.brainiac.booklark.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Reading aloud, for the rest of the phone: the notification with its buttons (the page before, pause and carry on,
 * the next page, stop), the lock screen, headset and car buttons. The voice itself is the [Narrator]'s; this only
 * shows it and passes the buttons on.
 */
class ListenService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val narrator = (application as BooklarkApp).graph.narrator
        val player = Buttons(NarratorPlayer(narrator, Looper.getMainLooper()), narrator)
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        narrator.state.value?.let { open.putExtra(MainActivity.EXTRA_BOOK, it.book) }
        session = MediaSession.Builder(this, player)
            .setSessionActivity(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setMediaButtonPreferences(BUTTONS)
            .setCallback(StopButton(narrator))
            // held for a call: pause shows, to stop it carrying on by itself after
            .setShowPlayButtonIfPlaybackIsSuppressed(false)
            .build()
            // the notification is shown only for sessions the service has: added here, since the service is started by
            // the reader rather than by something connecting to it
            .also(::addSession)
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

    /** Next and previous are pages, which a player with one item would not pass on; forward and back sentences. */
    private class Buttons(player: Player, private val narrator: Narrator) : ForwardingPlayer(player) {
        override fun seekToNext() = narrator.page(1)
        override fun seekToNextMediaItem() = narrator.page(1)
        override fun seekToPrevious() = narrator.page(-1)
        override fun seekToPreviousMediaItem() = narrator.page(-1)
        override fun seekForward() = narrator.skip(3)
        override fun seekBack() = narrator.skip(-3)
    }

    /** The notification's stop button, which the phone shows only as a button of the app's own. */
    private class StopButton(private val narrator: Narrator) : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(STOP).build())
                .build()

        override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            if (customCommand.customAction == STOP.customAction) narrator.stop()
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    companion object {
        val STOP = SessionCommand("com.brainiac.booklark.STOP", Bundle.EMPTY)

        /** The page before, the next page (either side of play and pause), and stop. */
        val BUTTONS: List<CommandButton> = listOf(
            CommandButton.Builder(CommandButton.ICON_PREVIOUS).setPlayerCommand(Player.COMMAND_SEEK_TO_PREVIOUS)
                .setDisplayName("Previous page").setSlots(CommandButton.SLOT_BACK).build(),
            CommandButton.Builder(CommandButton.ICON_NEXT).setPlayerCommand(Player.COMMAND_SEEK_TO_NEXT)
                .setDisplayName("Next page").setSlots(CommandButton.SLOT_FORWARD).build(),
            CommandButton.Builder(CommandButton.ICON_STOP).setSessionCommand(STOP)
                .setDisplayName("Stop reading").setSlots(CommandButton.SLOT_OVERFLOW).build(),
        )
    }
}

/** The narrator as a media player: one item, the book, playing or paused (or held for a call), with pages to skip. */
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
            .setPlayWhenReady(s.playing || s.held, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackSuppressionReason(if (s.held) Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS else Player.PLAYBACK_SUPPRESSION_REASON_NONE)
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
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> narrator.page(1)
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> narrator.page(-1)
        }
        return Futures.immediateVoidFuture()
    }
}
