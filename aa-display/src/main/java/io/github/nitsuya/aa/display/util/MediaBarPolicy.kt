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

object MediaBarPolicy {
    const val SHUFFLE_MODE_NONE = 0
    const val SHUFFLE_MODE_ALL = 1
    const val SHUFFLE_MODE_GROUP = 2

    fun selectActiveSessionIndex(candidates: List<MediaSessionCandidate>): Int? {
        if (candidates.isEmpty()) return null
        val playingIdx = candidates.indexOfFirst { it.isPlaying }
        if (playingIdx >= 0) return playingIdx
        val titledIdx = candidates.indexOfFirst { it.hasTitle }
        if (titledIdx >= 0) return titledIdx
        return 0
    }

    fun findShuffleCustomActionId(actions: List<Pair<String, String>>): String? {
        return actions.firstOrNull { (actionId, label) ->
            actionId.contains("shuffle", ignoreCase = true) ||
                label.contains("shuffle", ignoreCase = true) ||
                label.contains("シャッフル")
        }?.first
    }

    fun isShuffleEnabled(shuffleMode: Int): Boolean {
        return shuffleMode == SHUFFLE_MODE_ALL || shuffleMode == SHUFFLE_MODE_GROUP
    }

    fun nextShuffleMode(currentMode: Int): Int {
        return if (isShuffleEnabled(currentMode)) SHUFFLE_MODE_NONE else SHUFFLE_MODE_ALL
    }
}
