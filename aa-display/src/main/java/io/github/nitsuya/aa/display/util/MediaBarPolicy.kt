package io.github.nitsuya.aa.display.util

enum class MediaBarPosition(val value: String) {
    BOTTOM("bottom"),
    TOP("top"),
    LEFT("left"),
    RIGHT("right"),
    ;

    val isHorizontalBar: Boolean
        get() = this == BOTTOM || this == TOP

    companion object {
        fun fromConfig(raw: String?): MediaBarPosition {
            val normalized = raw?.trim()?.lowercase()
            return values().firstOrNull { it.value == normalized } ?: BOTTOM
        }
    }
}

data class MediaSessionCandidate(
    val packageName: String,
    val isPlaying: Boolean,
    val hasTitle: Boolean,
)

sealed interface CustomModeHint {
    data object Unknown : CustomModeHint
    data object Disabled : CustomModeHint
    data class Mode(val mode: Int) : CustomModeHint
}

data class ResolvedPlaybackMode(
    val supported: Boolean,
    val mode: Int,
    val usesCustomAction: Boolean,
    val customActionId: String?,
)

enum class RestoreAction {
    WAIT,
    SEND_STANDARD,
    SEND_CUSTOM,
    MARK_DONE,
}

object MediaBarPolicy {
    const val SHUFFLE_MODE_INVALID = -1
    const val SHUFFLE_MODE_NONE = 0
    const val SHUFFLE_MODE_ALL = 1
    const val SHUFFLE_MODE_GROUP = 2

    const val REPEAT_MODE_INVALID = -1
    const val REPEAT_MODE_NONE = 0
    const val REPEAT_MODE_ONE = 1
    const val REPEAT_MODE_ALL = 2
    const val REPEAT_MODE_GROUP = 3

    const val ACTION_SET_REPEAT_MODE = 1L shl 18
    const val ACTION_SET_SHUFFLE_MODE_ENABLED = 1L shl 19
    const val ACTION_SET_SHUFFLE_MODE = 1L shl 21

    private val ASCII_TOKEN_SPLIT = Regex("[^a-zA-Z0-9]+")

    fun selectActiveSessionIndex(candidates: List<MediaSessionCandidate>): Int? {
        if (candidates.isEmpty()) return null
        val playingIdx = candidates.indexOfFirst { it.isPlaying }
        if (playingIdx >= 0) return playingIdx
        val titledIdx = candidates.indexOfFirst { it.hasTitle }
        if (titledIdx >= 0) return titledIdx
        return 0
    }

    fun findShuffleCustomAction(actions: List<Pair<String, String>>): Pair<String, String>? {
        return actions.firstOrNull { (actionId, label) ->
            actionId.contains("shuffle", ignoreCase = true) ||
                label.contains("shuffle", ignoreCase = true) ||
                label.contains("シャッフル") ||
                label.contains("ランダム")
        }
    }

    fun findShuffleCustomActionId(actions: List<Pair<String, String>>): String? {
        return findShuffleCustomAction(actions)?.first
    }

    fun findRepeatCustomAction(actions: List<Pair<String, String>>): Pair<String, String>? {
        return actions.firstOrNull { (actionId, label) ->
            actionId.contains("repeat", ignoreCase = true) ||
                actionId.contains("loop", ignoreCase = true) ||
                label.contains("repeat", ignoreCase = true) ||
                label.contains("loop", ignoreCase = true) ||
                label.contains("リピート") ||
                label.contains("繰り返し")
        }
    }

    fun findRepeatCustomActionId(actions: List<Pair<String, String>>): String? {
        return findRepeatCustomAction(actions)?.first
    }

    fun isValidShuffleMode(shuffleMode: Int): Boolean {
        return shuffleMode == SHUFFLE_MODE_NONE ||
            shuffleMode == SHUFFLE_MODE_ALL ||
            shuffleMode == SHUFFLE_MODE_GROUP
    }

    fun isValidRepeatMode(repeatMode: Int): Boolean {
        return repeatMode == REPEAT_MODE_NONE ||
            repeatMode == REPEAT_MODE_ONE ||
            repeatMode == REPEAT_MODE_ALL ||
            repeatMode == REPEAT_MODE_GROUP
    }

    fun isShuffleEnabled(shuffleMode: Int): Boolean {
        return shuffleMode == SHUFFLE_MODE_ALL || shuffleMode == SHUFFLE_MODE_GROUP
    }

    fun isRepeatEnabled(repeatMode: Int): Boolean {
        return repeatMode == REPEAT_MODE_ONE ||
            repeatMode == REPEAT_MODE_ALL ||
            repeatMode == REPEAT_MODE_GROUP
    }

    fun isRepeatOne(repeatMode: Int): Boolean {
        return repeatMode == REPEAT_MODE_ONE
    }

    fun nextShuffleMode(currentMode: Int): Int {
        return if (isShuffleEnabled(currentMode)) SHUFFLE_MODE_NONE else SHUFFLE_MODE_ALL
    }

    fun nextRepeatMode(currentMode: Int): Int {
        return when (currentMode) {
            REPEAT_MODE_ALL, REPEAT_MODE_GROUP -> REPEAT_MODE_ONE
            REPEAT_MODE_ONE -> REPEAT_MODE_NONE
            else -> REPEAT_MODE_ALL
        }
    }

    fun shuffleModesMatch(currentMode: Int, targetMode: Int): Boolean {
        return isValidShuffleMode(currentMode) &&
            isValidShuffleMode(targetMode) &&
            isShuffleEnabled(currentMode) == isShuffleEnabled(targetMode)
    }

    fun repeatModesMatch(currentMode: Int, targetMode: Int): Boolean {
        if (!isValidRepeatMode(currentMode) || !isValidRepeatMode(targetMode)) return false
        if (currentMode == targetMode) return true
        val currentIsAll = currentMode == REPEAT_MODE_ALL || currentMode == REPEAT_MODE_GROUP
        val targetIsAll = targetMode == REPEAT_MODE_ALL || targetMode == REPEAT_MODE_GROUP
        return currentIsAll && targetIsAll
    }

    private fun hasAsciiToken(text: String, token: String): Boolean {
        if (text.isEmpty()) return false
        return text.split(ASCII_TOKEN_SPLIT).any { it.equals(token, ignoreCase = true) }
    }

    fun parseShuffleCustomActionHint(actionId: String, label: String): CustomModeHint {
        if (hasAsciiToken(actionId, "disabled") ||
            hasAsciiToken(label, "disabled") ||
            label.contains("無効")
        ) {
            return CustomModeHint.Disabled
        }
        if (hasAsciiToken(actionId, "off") ||
            hasAsciiToken(actionId, "none") ||
            hasAsciiToken(label, "off") ||
            hasAsciiToken(label, "none") ||
            label.contains("オフ")
        ) {
            return CustomModeHint.Mode(SHUFFLE_MODE_NONE)
        }
        if (hasAsciiToken(actionId, "on") ||
            hasAsciiToken(actionId, "all") ||
            hasAsciiToken(label, "on") ||
            hasAsciiToken(label, "all") ||
            label.contains("オン")
        ) {
            return CustomModeHint.Mode(SHUFFLE_MODE_ALL)
        }
        return CustomModeHint.Unknown
    }

    fun parseRepeatCustomActionHint(actionId: String, label: String): CustomModeHint {
        if (hasAsciiToken(actionId, "disabled") ||
            hasAsciiToken(label, "disabled") ||
            label.contains("無効")
        ) {
            return CustomModeHint.Disabled
        }
        if (hasAsciiToken(actionId, "one") ||
            hasAsciiToken(actionId, "single") ||
            hasAsciiToken(actionId, "1") ||
            actionId.contains("repeat1", ignoreCase = true) ||
            hasAsciiToken(label, "one") ||
            hasAsciiToken(label, "single") ||
            hasAsciiToken(label, "1") ||
            label.contains("1曲") ||
            label.contains("1 曲") ||
            label.contains("１曲")
        ) {
            return CustomModeHint.Mode(REPEAT_MODE_ONE)
        }
        if (hasAsciiToken(actionId, "off") ||
            hasAsciiToken(actionId, "none") ||
            hasAsciiToken(label, "off") ||
            hasAsciiToken(label, "none") ||
            label.contains("オフ") ||
            label.contains("なし")
        ) {
            return CustomModeHint.Mode(REPEAT_MODE_NONE)
        }
        if (hasAsciiToken(actionId, "all") ||
            hasAsciiToken(actionId, "on") ||
            hasAsciiToken(label, "all") ||
            hasAsciiToken(label, "on") ||
            label.contains("オン") ||
            label.contains("全曲")
        ) {
            return CustomModeHint.Mode(REPEAT_MODE_ALL)
        }
        return CustomModeHint.Unknown
    }

    fun resolveShuffleMode(
        actions: Long,
        controllerShuffleMode: Int,
        customActions: List<Pair<String, String>>,
    ): ResolvedPlaybackMode {
        val custom = findShuffleCustomAction(customActions)
        val hasStandardAction =
            (actions and ACTION_SET_SHUFFLE_MODE) != 0L ||
                (actions and ACTION_SET_SHUFFLE_MODE_ENABLED) != 0L
        return when {
            hasStandardAction -> ResolvedPlaybackMode(
                supported = true,
                mode = if (isValidShuffleMode(controllerShuffleMode)) controllerShuffleMode else SHUFFLE_MODE_INVALID,
                usesCustomAction = false,
                customActionId = custom?.first,
            )
            custom != null -> when (val hint = parseShuffleCustomActionHint(custom.first, custom.second)) {
                CustomModeHint.Disabled -> ResolvedPlaybackMode(
                    supported = false,
                    mode = SHUFFLE_MODE_INVALID,
                    usesCustomAction = true,
                    customActionId = custom.first,
                )
                is CustomModeHint.Mode -> ResolvedPlaybackMode(
                    supported = true,
                    mode = hint.mode,
                    usesCustomAction = true,
                    customActionId = custom.first,
                )
                CustomModeHint.Unknown -> ResolvedPlaybackMode(
                    supported = true,
                    mode = if (isValidShuffleMode(controllerShuffleMode)) controllerShuffleMode else SHUFFLE_MODE_INVALID,
                    usesCustomAction = true,
                    customActionId = custom.first,
                )
            }
            isValidShuffleMode(controllerShuffleMode) -> ResolvedPlaybackMode(
                supported = true,
                mode = controllerShuffleMode,
                usesCustomAction = false,
                customActionId = null,
            )
            else -> ResolvedPlaybackMode(
                supported = false,
                mode = SHUFFLE_MODE_INVALID,
                usesCustomAction = false,
                customActionId = null,
            )
        }
    }

    fun resolveRepeatMode(
        actions: Long,
        controllerRepeatMode: Int,
        customActions: List<Pair<String, String>>,
    ): ResolvedPlaybackMode {
        val custom = findRepeatCustomAction(customActions)
        val hasStandardAction = (actions and ACTION_SET_REPEAT_MODE) != 0L
        return when {
            hasStandardAction -> ResolvedPlaybackMode(
                supported = true,
                mode = if (isValidRepeatMode(controllerRepeatMode)) controllerRepeatMode else REPEAT_MODE_INVALID,
                usesCustomAction = false,
                customActionId = custom?.first,
            )
            custom != null -> when (val hint = parseRepeatCustomActionHint(custom.first, custom.second)) {
                CustomModeHint.Disabled -> ResolvedPlaybackMode(
                    supported = false,
                    mode = REPEAT_MODE_INVALID,
                    usesCustomAction = true,
                    customActionId = custom.first,
                )
                is CustomModeHint.Mode -> ResolvedPlaybackMode(
                    supported = true,
                    mode = hint.mode,
                    usesCustomAction = true,
                    customActionId = custom.first,
                )
                CustomModeHint.Unknown -> ResolvedPlaybackMode(
                    supported = true,
                    mode = if (isValidRepeatMode(controllerRepeatMode)) controllerRepeatMode else REPEAT_MODE_INVALID,
                    usesCustomAction = true,
                    customActionId = custom.first,
                )
            }
            isValidRepeatMode(controllerRepeatMode) -> ResolvedPlaybackMode(
                supported = true,
                mode = controllerRepeatMode,
                usesCustomAction = false,
                customActionId = null,
            )
            else -> ResolvedPlaybackMode(
                supported = false,
                mode = REPEAT_MODE_INVALID,
                usesCustomAction = false,
                customActionId = null,
            )
        }
    }

    fun evaluateRestoreAction(
        restoreEnabled: Boolean,
        targetMode: Int,
        resolved: ResolvedPlaybackMode,
        isPlaybackActiveOrPaused: Boolean,
        isPlaying: Boolean,
        alreadyRestored: Boolean,
        attempts: Int,
        maxAttempts: Int,
        elapsedSinceAttachMs: Long,
        confirmGraceMs: Long,
        modesMatch: (Int, Int) -> Boolean,
    ): RestoreAction {
        if (!restoreEnabled || alreadyRestored || targetMode < 0) {
            return RestoreAction.MARK_DONE
        }
        if (!resolved.supported) {
            return if (elapsedSinceAttachMs >= confirmGraceMs) RestoreAction.MARK_DONE else RestoreAction.WAIT
        }
        if (resolved.mode < 0) {
            return if (resolved.usesCustomAction) {
                if (elapsedSinceAttachMs >= confirmGraceMs) RestoreAction.MARK_DONE else RestoreAction.WAIT
            } else {
                when {
                    attempts >= maxAttempts -> RestoreAction.MARK_DONE
                    isPlaybackActiveOrPaused || elapsedSinceAttachMs >= 1_000L -> RestoreAction.SEND_STANDARD
                    else -> RestoreAction.WAIT
                }
            }
        }
        if (modesMatch(resolved.mode, targetMode)) {
            return if (isPlaying || attempts > 0 || elapsedSinceAttachMs >= confirmGraceMs) {
                RestoreAction.MARK_DONE
            } else {
                RestoreAction.WAIT
            }
        }
        if (attempts >= maxAttempts) {
            return RestoreAction.MARK_DONE
        }
        if (!isPlaybackActiveOrPaused && elapsedSinceAttachMs < 1_000L) {
            return RestoreAction.WAIT
        }
        return if (resolved.usesCustomAction) RestoreAction.SEND_CUSTOM else RestoreAction.SEND_STANDARD
    }

    fun shouldPersistObservedMode(
        observedMode: Int,
        isValid: Boolean,
        restoreEnabled: Boolean,
        alreadyRestored: Boolean,
        targetMode: Int,
        ignoredFailedMode: Int?,
        modesMatch: (Int, Int) -> Boolean,
    ): Boolean {
        if (!isValid) return false
        if (restoreEnabled && !alreadyRestored && targetMode >= 0 && !modesMatch(observedMode, targetMode)) {
            return false
        }
        if (ignoredFailedMode != null && modesMatch(observedMode, ignoredFailedMode)) {
            return false
        }
        return true
    }
}
