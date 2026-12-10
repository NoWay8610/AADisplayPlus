package io.github.nitsuya.aa.display.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaBarPolicyTest {

    @Test
    fun parsesMediaBarPositionWithBottomFallback() {
        assertEquals(MediaBarPosition.BOTTOM, MediaBarPosition.fromConfig("bottom"))
        assertEquals(MediaBarPosition.TOP, MediaBarPosition.fromConfig("TOP"))
        assertEquals(MediaBarPosition.LEFT, MediaBarPosition.fromConfig(" left "))
        assertEquals(MediaBarPosition.RIGHT, MediaBarPosition.fromConfig("right"))
        assertEquals(MediaBarPosition.BOTTOM, MediaBarPosition.fromConfig(null))
        assertEquals(MediaBarPosition.BOTTOM, MediaBarPosition.fromConfig("unknown"))
        assertTrue(MediaBarPosition.TOP.isHorizontalBar)
        assertTrue(MediaBarPosition.BOTTOM.isHorizontalBar)
        assertFalse(MediaBarPosition.LEFT.isHorizontalBar)
        assertFalse(MediaBarPosition.RIGHT.isHorizontalBar)
    }

    @Test
    fun selectsPlayingSessionFirstThenTitledThenFirst() {
        assertNull(MediaBarPolicy.selectActiveSessionIndex(emptyList()))

        val playingSecond = listOf(
            MediaSessionCandidate("com.app.one", isPlaying = false, hasTitle = true),
            MediaSessionCandidate("com.app.two", isPlaying = true, hasTitle = true),
        )
        assertEquals(1, MediaBarPolicy.selectActiveSessionIndex(playingSecond))

        val titledSecond = listOf(
            MediaSessionCandidate("com.app.one", isPlaying = false, hasTitle = false),
            MediaSessionCandidate("com.app.two", isPlaying = false, hasTitle = true),
        )
        assertEquals(1, MediaBarPolicy.selectActiveSessionIndex(titledSecond))

        val fallbackFirst = listOf(
            MediaSessionCandidate("com.app.one", isPlaying = false, hasTitle = false),
            MediaSessionCandidate("com.app.two", isPlaying = false, hasTitle = false),
        )
        assertEquals(0, MediaBarPolicy.selectActiveSessionIndex(fallbackFirst))
    }

    @Test
    fun findsShuffleCustomActionByIdOrLocalizedLabel() {
        assertNull(
            MediaBarPolicy.findShuffleCustomActionId(
                listOf("com.example.REPEAT" to "Repeat", "com.example.LIKE" to "Like")
            )
        )
        assertEquals(
            "com.google.android.apps.youtube.music.SHUFFLE",
            MediaBarPolicy.findShuffleCustomActionId(
                listOf(
                    "com.example.LIKE" to "Like",
                    "com.google.android.apps.youtube.music.SHUFFLE" to "Playback order",
                )
            )
        )
        assertEquals(
            "custom_action_1",
            MediaBarPolicy.findShuffleCustomActionId(
                listOf("custom_action_1" to "シャッフル再生")
            )
        )
    }

    @Test
    fun togglesShuffleModeBetweenNoneAndAll() {
        assertEquals(MediaBarPolicy.SHUFFLE_MODE_ALL, MediaBarPolicy.nextShuffleMode(MediaBarPolicy.SHUFFLE_MODE_NONE))
        assertEquals(MediaBarPolicy.SHUFFLE_MODE_NONE, MediaBarPolicy.nextShuffleMode(MediaBarPolicy.SHUFFLE_MODE_ALL))
        assertEquals(MediaBarPolicy.SHUFFLE_MODE_NONE, MediaBarPolicy.nextShuffleMode(MediaBarPolicy.SHUFFLE_MODE_GROUP))
    }
}
