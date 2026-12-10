package io.github.nitsuya.aa.display.ui.aa

import android.content.Context
import android.graphics.Bitmap
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import io.github.nitsuya.aa.display.service.MediaNotificationListenerService
import io.github.nitsuya.aa.display.util.MediaBarPolicy
import io.github.nitsuya.aa.display.util.MediaSessionCandidate

data class MediaUiState(
    val hasPermission: Boolean,
    val hasSession: Boolean,
    val title: String?,
    val artist: String?,
    val artwork: Bitmap?,
    val isPlaying: Boolean,
    val canSkipPrevious: Boolean,
    val canSkipNext: Boolean,
    val shuffleSupported: Boolean,
    val shuffleEnabled: Boolean,
)

class MediaSessionBridge(
    private val context: Context,
    private val onStateChanged: (MediaUiState) -> Unit,
) {
    companion object {
        private const val TAG = "AADisplay_MediaBridge"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mediaSessionManager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private val listenerComponent = MediaNotificationListenerService.componentName(context)

    private var started = false
    private var listenerRegistered = false
    private var activeController: MediaControllerCompat? = null
    private var activeShuffleCustomAction: String? = null

    private val activeSessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        mainHandler.post {
            bindControllers(controllers.orEmpty())
        }
    }

    private val controllerCallback = object : MediaControllerCompat.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackStateCompat?) {
            emitCurrentState()
        }

        override fun onMetadataChanged(metadata: MediaMetadataCompat?) {
            emitCurrentState()
        }

        override fun onShuffleModeChanged(shuffleMode: Int) {
            emitCurrentState()
        }

        override fun onSessionDestroyed() {
            refresh()
        }
    }

    fun start() {
        if (started) {
            refresh()
            return
        }
        started = true
        refresh()
    }

    fun refresh() {
        if (!started) return
        val hasPermission = MediaNotificationListenerService.isEnabled(context)
        val manager = mediaSessionManager
        if (!hasPermission || manager == null) {
            unregisterSessionListener()
            clearActiveController()
            onStateChanged(
                MediaUiState(
                    hasPermission = hasPermission,
                    hasSession = false,
                    title = null,
                    artist = null,
                    artwork = null,
                    isPlaying = false,
                    canSkipPrevious = false,
                    canSkipNext = false,
                    shuffleSupported = false,
                    shuffleEnabled = false,
                )
            )
            return
        }

        ensureSessionListenerRegistered()
        val controllers = runCatching {
            manager.getActiveSessions(listenerComponent)
        }.onFailure { e ->
            Log.w(TAG, "getActiveSessions failed", e)
        }.getOrNull() ?: emptyList()

        bindControllers(controllers)
    }

    fun stop() {
        started = false
        unregisterSessionListener()
        clearActiveController()
    }

    fun togglePlayPause() {
        val controller = activeController ?: return
        val state = controller.playbackState?.state
        val controls = controller.transportControls
        runCatching {
            if (state == PlaybackStateCompat.STATE_PLAYING || state == PlaybackStateCompat.STATE_BUFFERING) {
                controls.pause()
            } else {
                controls.play()
            }
        }.onFailure { Log.w(TAG, "togglePlayPause failed", it) }
    }

    fun skipToPrevious() {
        val controller = activeController ?: return
        runCatching {
            controller.transportControls.skipToPrevious()
        }.onFailure { Log.w(TAG, "skipToPrevious failed", it) }
    }

    fun skipToNext() {
        val controller = activeController ?: return
        runCatching {
            controller.transportControls.skipToNext()
        }.onFailure { Log.w(TAG, "skipToNext failed", it) }
    }

    fun toggleShuffle() {
        val controller = activeController ?: return
        val actions = controller.playbackState?.actions ?: 0L
        val customShuffle = activeShuffleCustomAction
        runCatching {
            when {
                (actions and PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE) != 0L ||
                    (actions and PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE_ENABLED) != 0L -> {
                    val nextMode = MediaBarPolicy.nextShuffleMode(controller.shuffleMode)
                    controller.transportControls.setShuffleMode(nextMode)
                }
                customShuffle != null -> {
                    controller.transportControls.sendCustomAction(customShuffle, null)
                }
                else -> {
                    val nextMode = MediaBarPolicy.nextShuffleMode(controller.shuffleMode)
                    controller.transportControls.setShuffleMode(nextMode)
                }
            }
        }.onFailure { Log.w(TAG, "toggleShuffle failed", it) }
    }

    private fun ensureSessionListenerRegistered() {
        val manager = mediaSessionManager ?: return
        if (listenerRegistered) return
        runCatching {
            manager.addOnActiveSessionsChangedListener(
                activeSessionsListener,
                listenerComponent,
                mainHandler,
            )
            listenerRegistered = true
        }.onFailure { e ->
            Log.w(TAG, "addOnActiveSessionsChangedListener failed", e)
        }
    }

    private fun unregisterSessionListener() {
        val manager = mediaSessionManager ?: return
        if (!listenerRegistered) return
        runCatching {
            manager.removeOnActiveSessionsChangedListener(activeSessionsListener)
        }
        listenerRegistered = false
    }

    private fun clearActiveController() {
        activeController?.let { prev ->
            runCatching { prev.unregisterCallback(controllerCallback) }
        }
        activeController = null
        activeShuffleCustomAction = null
    }

    private fun bindControllers(controllers: List<MediaController>) {
        val candidates = controllers.map { c ->
            val state = c.playbackState?.state
            val isPlaying = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
            val meta = c.metadata
            val title = meta?.getString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                ?: meta?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)
            MediaSessionCandidate(
                packageName = c.packageName,
                isPlaying = isPlaying,
                hasTitle = !title.isNullOrBlank(),
            )
        }
        val selectedIndex = MediaBarPolicy.selectActiveSessionIndex(candidates)
        val selected = selectedIndex?.let { controllers[it] }

        clearActiveController()
        if (selected != null) {
            runCatching {
                val compat = MediaControllerCompat(context, MediaSessionCompatTokenHelper.fromPlatformToken(selected.sessionToken))
                compat.registerCallback(controllerCallback, mainHandler)
                activeController = compat
            }.onFailure { e ->
                Log.w(TAG, "Failed to bind MediaControllerCompat for ${selected.packageName}", e)
            }
        }
        emitCurrentState()
    }

    private fun emitCurrentState() {
        val controller = activeController
        if (controller == null) {
            activeShuffleCustomAction = null
            onStateChanged(
                MediaUiState(
                    hasPermission = MediaNotificationListenerService.isEnabled(context),
                    hasSession = false,
                    title = null,
                    artist = null,
                    artwork = null,
                    isPlaying = false,
                    canSkipPrevious = false,
                    canSkipNext = false,
                    shuffleSupported = false,
                    shuffleEnabled = false,
                )
            )
            return
        }

        val metadata = controller.metadata
        val playbackState = controller.playbackState
        val state = playbackState?.state
        val isPlaying = state == PlaybackStateCompat.STATE_PLAYING || state == PlaybackStateCompat.STATE_BUFFERING
        val actions = playbackState?.actions ?: 0L

        val title = metadata?.getString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: metadata?.getString(MediaMetadataCompat.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }

        val artist = metadata?.getString(MediaMetadataCompat.METADATA_KEY_ARTIST)
            ?.takeIf { it.isNotBlank() }
            ?: metadata?.getString(MediaMetadataCompat.METADATA_KEY_ALBUM_ARTIST)
                ?.takeIf { it.isNotBlank() }
            ?: metadata?.getString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE)
                ?.takeIf { it.isNotBlank() }

        val artwork = metadata?.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadataCompat.METADATA_KEY_ART)
            ?: metadata?.getBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON)

        val customActions = playbackState?.customActions
            ?.map { it.action.orEmpty() to it.name?.toString().orEmpty() }
            .orEmpty()
        val shuffleCustomId = MediaBarPolicy.findShuffleCustomActionId(customActions)
        activeShuffleCustomAction = shuffleCustomId

        val supportsStandardShuffle =
            (actions and PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE) != 0L ||
                (actions and PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE_ENABLED) != 0L ||
                controller.shuffleMode != PlaybackStateCompat.SHUFFLE_MODE_INVALID
        val shuffleSupported = supportsStandardShuffle || shuffleCustomId != null
        val shuffleEnabled = MediaBarPolicy.isShuffleEnabled(controller.shuffleMode)

        val canPrev = actions == 0L || (actions and PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS) != 0L
        val canNext = actions == 0L || (actions and PlaybackStateCompat.ACTION_SKIP_TO_NEXT) != 0L

        onStateChanged(
            MediaUiState(
                hasPermission = true,
                hasSession = true,
                title = title,
                artist = artist,
                artwork = artwork,
                isPlaying = isPlaying,
                canSkipPrevious = canPrev,
                canSkipNext = canNext,
                shuffleSupported = shuffleSupported,
                shuffleEnabled = shuffleEnabled,
            )
        )
    }

    private object MediaSessionCompatTokenHelper {
        fun fromPlatformToken(token: android.media.session.MediaSession.Token): android.support.v4.media.session.MediaSessionCompat.Token {
            return android.support.v4.media.session.MediaSessionCompat.Token.fromToken(token)
        }
    }
}
