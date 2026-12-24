package io.github.nitsuya.aa.display.ui.aa

import android.content.Context
import android.graphics.Bitmap
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import io.github.nitsuya.aa.display.service.MediaNotificationListenerService
import io.github.nitsuya.aa.display.util.MediaBarPolicy
import io.github.nitsuya.aa.display.util.MediaSessionCandidate
import io.github.nitsuya.aa.display.util.ResolvedPlaybackMode
import io.github.nitsuya.aa.display.util.RestoreAction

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
    val repeatSupported: Boolean,
    val repeatMode: Int,
    val packageName: String? = null,
)

class MediaSessionBridge(
    private val context: Context,
    private val onStateChanged: (MediaUiState) -> Unit,
) {
    companion object {
        private const val TAG = "AADisplay_MediaBridge"
        private const val PLAYBACK_MODES_PREFS_NAME = "media_playback_modes"
        private const val KEY_SHUFFLE_PREFIX = "shuffle:"
        private const val KEY_REPEAT_PREFIX = "repeat:"
        private const val RESTORE_COOLDOWN_MS = 700L
        private const val RESTORE_RETRY_DELAY_MS = 900L
        private const val RESTORE_CONFIRM_GRACE_MS = 12_000L
        private const val MAX_RESTORE_ATTEMPTS = 4
    }

    private data class AxisRestoreState(
        var targetMode: Int,
        var done: Boolean = false,
        var attempts: Int = 0,
        var lastAttemptAtMs: Long = 0L,
        var ignoredFailedMode: Int? = null,
        var wasPlayingWhenAttempted: Boolean = false,
    )

    private data class SessionRestoreState(
        val packageName: String,
        val attachedAtMs: Long,
        val shuffle: AxisRestoreState,
        val repeat: AxisRestoreState,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val playbackModePrefs = context.getSharedPreferences(PLAYBACK_MODES_PREFS_NAME, Context.MODE_PRIVATE)
    private val mediaSessionManager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private val listenerComponent = MediaNotificationListenerService.componentName(context)

    @Volatile
    private var restorePlaybackModes = true
    private var awaitingCarReconnectRestore = false

    private var started = false
    private var listenerRegistered = false
    private var activeController: MediaControllerCompat? = null
    private var activePlatformToken: android.media.session.MediaSession.Token? = null
    private var activeShuffleMode = ResolvedPlaybackMode(
        supported = false,
        mode = MediaBarPolicy.SHUFFLE_MODE_INVALID,
        usesCustomAction = false,
        customActionId = null,
    )
    private var activeRepeatMode = ResolvedPlaybackMode(
        supported = false,
        mode = MediaBarPolicy.REPEAT_MODE_INVALID,
        usesCustomAction = false,
        customActionId = null,
    )
    private var sessionRestoreState: SessionRestoreState? = null

    private val restoreCheckRunnable = Runnable {
        if (started && activeController != null) {
            emitCurrentState()
        }
    }

    private val activeSessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        mainHandler.post {
            bindControllers(controllers.orEmpty())
        }
    }

    private val controllerCallback = object : MediaControllerCompat.Callback() {
        override fun onSessionReady() {
            emitCurrentState()
        }

        override fun onPlaybackStateChanged(state: PlaybackStateCompat?) {
            emitCurrentState()
        }

        override fun onMetadataChanged(metadata: MediaMetadataCompat?) {
            emitCurrentState()
        }

        override fun onShuffleModeChanged(shuffleMode: Int) {
            emitCurrentState()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            emitCurrentState()
        }

        override fun onSessionDestroyed() {
            refresh()
        }
    }

    fun setRestorePlaybackModes(enabled: Boolean) {
        val wasEnabled = restorePlaybackModes
        restorePlaybackModes = enabled
        if (!wasEnabled && enabled && started && activeController != null) {
            emitCurrentState()
        }
    }

    fun onCarDisconnected() {
        awaitingCarReconnectRestore = true
    }

    fun onCarConnected() {
        if (!awaitingCarReconnectRestore) return
        awaitingCarReconnectRestore = false
        val currentPkg = sessionRestoreState?.packageName ?: activeController?.packageName
        if (currentPkg != null) {
            sessionRestoreState = createSessionRestoreState(currentPkg)
            Log.i(TAG, "Re-armed playback mode restore on car reconnect for $currentPkg")
        }
        if (started && activeController != null) {
            emitCurrentState()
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
                    repeatSupported = false,
                    repeatMode = MediaBarPolicy.REPEAT_MODE_INVALID,
                    packageName = null,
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
        mainHandler.removeCallbacks(restoreCheckRunnable)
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
        val resolved = activeShuffleMode
        val pkg = sessionRestoreState?.packageName ?: controller.packageName
        sessionRestoreState?.shuffle?.let { axis ->
            axis.done = true
            axis.ignoredFailedMode = null
        }
        runCatching {
            when {
                !resolved.usesCustomAction && resolved.supported -> {
                    val nextMode = MediaBarPolicy.nextShuffleMode(resolved.mode)
                    saveShuffleMode(pkg, nextMode)
                    sessionRestoreState?.shuffle?.targetMode = nextMode
                    controller.transportControls.setShuffleMode(nextMode)
                }
                resolved.customActionId != null -> {
                    if (MediaBarPolicy.isValidShuffleMode(resolved.mode)) {
                        val nextMode = MediaBarPolicy.nextShuffleMode(resolved.mode)
                        saveShuffleMode(pkg, nextMode)
                        sessionRestoreState?.shuffle?.targetMode = nextMode
                    }
                    controller.transportControls.sendCustomAction(resolved.customActionId, null)
                }
                else -> {
                    val nextMode = MediaBarPolicy.nextShuffleMode(controller.shuffleMode)
                    saveShuffleMode(pkg, nextMode)
                    sessionRestoreState?.shuffle?.targetMode = nextMode
                    controller.transportControls.setShuffleMode(nextMode)
                }
            }
        }.onFailure { Log.w(TAG, "toggleShuffle failed", it) }
    }

    fun toggleRepeat() {
        val controller = activeController ?: return
        val resolved = activeRepeatMode
        val pkg = sessionRestoreState?.packageName ?: controller.packageName
        sessionRestoreState?.repeat?.let { axis ->
            axis.done = true
            axis.ignoredFailedMode = null
        }
        runCatching {
            when {
                !resolved.usesCustomAction && resolved.supported -> {
                    val nextMode = MediaBarPolicy.nextRepeatMode(resolved.mode)
                    saveRepeatMode(pkg, nextMode)
                    sessionRestoreState?.repeat?.targetMode = nextMode
                    controller.transportControls.setRepeatMode(nextMode)
                }
                resolved.customActionId != null -> {
                    controller.transportControls.sendCustomAction(resolved.customActionId, null)
                }
                else -> {
                    val nextMode = MediaBarPolicy.nextRepeatMode(controller.repeatMode)
                    saveRepeatMode(pkg, nextMode)
                    sessionRestoreState?.repeat?.targetMode = nextMode
                    controller.transportControls.setRepeatMode(nextMode)
                }
            }
        }.onFailure { Log.w(TAG, "toggleRepeat failed", it) }
    }

    private fun loadSavedShuffleMode(pkg: String): Int {
        val saved = playbackModePrefs.getInt(KEY_SHUFFLE_PREFIX + pkg, MediaBarPolicy.SHUFFLE_MODE_INVALID)
        return if (MediaBarPolicy.isValidShuffleMode(saved)) saved else MediaBarPolicy.SHUFFLE_MODE_INVALID
    }

    private fun saveShuffleMode(pkg: String, mode: Int) {
        if (!MediaBarPolicy.isValidShuffleMode(mode)) return
        playbackModePrefs.edit().putInt(KEY_SHUFFLE_PREFIX + pkg, mode).apply()
    }

    private fun loadSavedRepeatMode(pkg: String): Int {
        val saved = playbackModePrefs.getInt(KEY_REPEAT_PREFIX + pkg, MediaBarPolicy.REPEAT_MODE_INVALID)
        return if (MediaBarPolicy.isValidRepeatMode(saved)) saved else MediaBarPolicy.REPEAT_MODE_INVALID
    }

    private fun saveRepeatMode(pkg: String, mode: Int) {
        if (!MediaBarPolicy.isValidRepeatMode(mode)) return
        playbackModePrefs.edit().putInt(KEY_REPEAT_PREFIX + pkg, mode).apply()
    }

    private fun createSessionRestoreState(packageName: String): SessionRestoreState {
        return SessionRestoreState(
            packageName = packageName,
            attachedAtMs = SystemClock.elapsedRealtime(),
            shuffle = AxisRestoreState(targetMode = loadSavedShuffleMode(packageName)),
            repeat = AxisRestoreState(targetMode = loadSavedRepeatMode(packageName)),
        )
    }

    private fun scheduleRestoreCheck(delayMs: Long) {
        mainHandler.removeCallbacks(restoreCheckRunnable)
        mainHandler.postDelayed(restoreCheckRunnable, delayMs.coerceAtLeast(200L))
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
        mainHandler.removeCallbacks(restoreCheckRunnable)
        activeController?.let { prev ->
            runCatching { prev.unregisterCallback(controllerCallback) }
        }
        activeController = null
        activePlatformToken = null
        sessionRestoreState = null
        activeShuffleMode = ResolvedPlaybackMode(
            supported = false,
            mode = MediaBarPolicy.SHUFFLE_MODE_INVALID,
            usesCustomAction = false,
            customActionId = null,
        )
        activeRepeatMode = ResolvedPlaybackMode(
            supported = false,
            mode = MediaBarPolicy.REPEAT_MODE_INVALID,
            usesCustomAction = false,
            customActionId = null,
        )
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

        if (selected != null && selected.sessionToken == activePlatformToken && activeController != null) {
            emitCurrentState()
            return
        }

        clearActiveController()
        if (selected != null) {
            runCatching {
                val compat = MediaControllerCompat(context, MediaSessionCompatTokenHelper.fromPlatformToken(selected.sessionToken))
                compat.registerCallback(controllerCallback, mainHandler)
                activeController = compat
                activePlatformToken = selected.sessionToken
                sessionRestoreState = createSessionRestoreState(selected.packageName)
            }.onFailure { e ->
                Log.w(TAG, "Failed to bind MediaControllerCompat for ${selected.packageName}", e)
            }
        }
        emitCurrentState()
    }

    private fun processAxisRestoreAndPersist(
        axisLabel: String,
        pkg: String,
        axis: AxisRestoreState,
        attachedAtMs: Long,
        resolved: ResolvedPlaybackMode,
        isPlaybackActiveOrPaused: Boolean,
        isPlaying: Boolean,
        isValidMode: (Int) -> Boolean,
        modesMatch: (Int, Int) -> Boolean,
        sendStandard: (Int) -> Unit,
        sendCustom: (String) -> Unit,
        saveMode: (String, Int) -> Unit,
    ): Long? {
        val now = SystemClock.elapsedRealtime()
        val elapsedSinceAttachMs = (now - attachedAtMs).coerceAtLeast(0L)

        // Allow fresh restore attempts once playback actually starts if earlier attempts ran while stopped.
        if (isPlaying && !axis.done && axis.attempts > 0 && !axis.wasPlayingWhenAttempted &&
            resolved.mode >= 0 && axis.targetMode >= 0 && !modesMatch(resolved.mode, axis.targetMode)
        ) {
            axis.attempts = 0
            axis.lastAttemptAtMs = 0L
            axis.wasPlayingWhenAttempted = true
        }

        val action = MediaBarPolicy.evaluateRestoreAction(
            restoreEnabled = restorePlaybackModes,
            targetMode = axis.targetMode,
            resolved = resolved,
            isPlaybackActiveOrPaused = isPlaybackActiveOrPaused,
            isPlaying = isPlaying,
            alreadyRestored = axis.done,
            attempts = axis.attempts,
            maxAttempts = MAX_RESTORE_ATTEMPTS,
            elapsedSinceAttachMs = elapsedSinceAttachMs,
            confirmGraceMs = RESTORE_CONFIRM_GRACE_MS,
            modesMatch = modesMatch,
        )

        var nextCheckDelayMs: Long? = null
        when (action) {
            RestoreAction.MARK_DONE -> {
                if (!axis.done) {
                    axis.done = true
                    if (restorePlaybackModes && isValidMode(resolved.mode) && axis.targetMode >= 0 &&
                        !modesMatch(resolved.mode, axis.targetMode)
                    ) {
                        axis.ignoredFailedMode = resolved.mode
                        Log.i(TAG, "Restore $axisLabel gave up for $pkg (current=${resolved.mode}, target=${axis.targetMode})")
                    }
                }
            }
            RestoreAction.WAIT -> {
                val remainingGrace = (RESTORE_CONFIRM_GRACE_MS - elapsedSinceAttachMs).coerceAtLeast(250L)
                nextCheckDelayMs = minOf(1_000L, remainingGrace)
            }
            RestoreAction.SEND_STANDARD -> {
                val sinceLast = now - axis.lastAttemptAtMs
                if (axis.lastAttemptAtMs > 0L && sinceLast < RESTORE_COOLDOWN_MS) {
                    nextCheckDelayMs = (RESTORE_COOLDOWN_MS - sinceLast).coerceAtLeast(200L)
                } else {
                    runCatching {
                        sendStandard(axis.targetMode)
                        axis.attempts += 1
                        axis.lastAttemptAtMs = now
                        axis.wasPlayingWhenAttempted = isPlaying
                        Log.i(TAG, "Restoring $axisLabel (standard) for $pkg: ${resolved.mode} -> ${axis.targetMode} (attempt ${axis.attempts})")
                    }.onFailure { e ->
                        axis.attempts += 1
                        axis.lastAttemptAtMs = now
                        Log.w(TAG, "Restore $axisLabel (standard) failed for $pkg", e)
                    }
                    nextCheckDelayMs = RESTORE_RETRY_DELAY_MS
                }
            }
            RestoreAction.SEND_CUSTOM -> {
                val customId = resolved.customActionId
                if (customId == null) {
                    axis.done = true
                } else {
                    val sinceLast = now - axis.lastAttemptAtMs
                    if (axis.lastAttemptAtMs > 0L && sinceLast < RESTORE_COOLDOWN_MS) {
                        nextCheckDelayMs = (RESTORE_COOLDOWN_MS - sinceLast).coerceAtLeast(200L)
                    } else {
                        runCatching {
                            sendCustom(customId)
                            axis.attempts += 1
                            axis.lastAttemptAtMs = now
                            axis.wasPlayingWhenAttempted = isPlaying
                            Log.i(TAG, "Restoring $axisLabel (custom=$customId) for $pkg: ${resolved.mode} -> ${axis.targetMode} (attempt ${axis.attempts})")
                        }.onFailure { e ->
                            axis.attempts += 1
                            axis.lastAttemptAtMs = now
                            Log.w(TAG, "Restore $axisLabel (custom=$customId) failed for $pkg", e)
                        }
                        nextCheckDelayMs = RESTORE_RETRY_DELAY_MS
                    }
                }
            }
        }

        val shouldPersist = MediaBarPolicy.shouldPersistObservedMode(
            observedMode = resolved.mode,
            isValid = isValidMode(resolved.mode),
            restoreEnabled = restorePlaybackModes,
            alreadyRestored = axis.done,
            targetMode = axis.targetMode,
            ignoredFailedMode = axis.ignoredFailedMode,
            modesMatch = modesMatch,
        )
        if (shouldPersist) {
            if (axis.ignoredFailedMode != null && !modesMatch(resolved.mode, axis.ignoredFailedMode!!)) {
                axis.ignoredFailedMode = null
            }
            saveMode(pkg, resolved.mode)
            if (axis.done) {
                axis.targetMode = resolved.mode
            }
        }

        return nextCheckDelayMs
    }

    private fun emitCurrentState() {
        val controller = activeController
        if (controller == null) {
            activeShuffleMode = ResolvedPlaybackMode(
                supported = false,
                mode = MediaBarPolicy.SHUFFLE_MODE_INVALID,
                usesCustomAction = false,
                customActionId = null,
            )
            activeRepeatMode = ResolvedPlaybackMode(
                supported = false,
                mode = MediaBarPolicy.REPEAT_MODE_INVALID,
                usesCustomAction = false,
                customActionId = null,
            )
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
                    repeatSupported = false,
                    repeatMode = MediaBarPolicy.REPEAT_MODE_INVALID,
                    packageName = null,
                )
            )
            return
        }

        val metadata = controller.metadata
        val playbackState = controller.playbackState
        val state = playbackState?.state
        val isPlaying = state == PlaybackStateCompat.STATE_PLAYING || state == PlaybackStateCompat.STATE_BUFFERING
        val isPlaybackActiveOrPaused = isPlaying || state == PlaybackStateCompat.STATE_PAUSED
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
        val resolvedShuffle = MediaBarPolicy.resolveShuffleMode(actions, controller.shuffleMode, customActions)
        val resolvedRepeat = MediaBarPolicy.resolveRepeatMode(actions, controller.repeatMode, customActions)
        activeShuffleMode = resolvedShuffle
        activeRepeatMode = resolvedRepeat

        val restoreState = sessionRestoreState
        if (restoreState != null) {
            val shuffleDelay = processAxisRestoreAndPersist(
                axisLabel = "shuffle",
                pkg = restoreState.packageName,
                axis = restoreState.shuffle,
                attachedAtMs = restoreState.attachedAtMs,
                resolved = resolvedShuffle,
                isPlaybackActiveOrPaused = isPlaybackActiveOrPaused,
                isPlaying = isPlaying,
                isValidMode = MediaBarPolicy::isValidShuffleMode,
                modesMatch = MediaBarPolicy::shuffleModesMatch,
                sendStandard = { mode -> controller.transportControls.setShuffleMode(mode) },
                sendCustom = { actionId -> controller.transportControls.sendCustomAction(actionId, null) },
                saveMode = ::saveShuffleMode,
            )
            val repeatDelay = processAxisRestoreAndPersist(
                axisLabel = "repeat",
                pkg = restoreState.packageName,
                axis = restoreState.repeat,
                attachedAtMs = restoreState.attachedAtMs,
                resolved = resolvedRepeat,
                isPlaybackActiveOrPaused = isPlaybackActiveOrPaused,
                isPlaying = isPlaying,
                isValidMode = MediaBarPolicy::isValidRepeatMode,
                modesMatch = MediaBarPolicy::repeatModesMatch,
                sendStandard = { mode -> controller.transportControls.setRepeatMode(mode) },
                sendCustom = { actionId -> controller.transportControls.sendCustomAction(actionId, null) },
                saveMode = ::saveRepeatMode,
            )
            val nextDelay = listOfNotNull(shuffleDelay, repeatDelay).minOrNull()
            if (nextDelay != null) {
                scheduleRestoreCheck(nextDelay)
            } else {
                mainHandler.removeCallbacks(restoreCheckRunnable)
            }
        }

        val shuffleSupported = resolvedShuffle.supported
        val shuffleEnabled = MediaBarPolicy.isShuffleEnabled(resolvedShuffle.mode)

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
                repeatSupported = resolvedRepeat.supported,
                repeatMode = resolvedRepeat.mode,
                packageName = controller.packageName,
            )
        )
    }

    private object MediaSessionCompatTokenHelper {
        fun fromPlatformToken(token: android.media.session.MediaSession.Token): android.support.v4.media.session.MediaSessionCompat.Token {
            return android.support.v4.media.session.MediaSessionCompat.Token.fromToken(token)
        }
    }
}
