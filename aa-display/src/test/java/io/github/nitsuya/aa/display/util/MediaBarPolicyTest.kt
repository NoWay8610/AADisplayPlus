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

    @Test
    fun cyclesRepeatModeAndReportsFlags() {
        assertEquals(MediaBarPolicy.REPEAT_MODE_ALL, MediaBarPolicy.nextRepeatMode(MediaBarPolicy.REPEAT_MODE_NONE))
        assertEquals(MediaBarPolicy.REPEAT_MODE_ALL, MediaBarPolicy.nextRepeatMode(MediaBarPolicy.REPEAT_MODE_INVALID))
        assertEquals(MediaBarPolicy.REPEAT_MODE_ONE, MediaBarPolicy.nextRepeatMode(MediaBarPolicy.REPEAT_MODE_ALL))
        assertEquals(MediaBarPolicy.REPEAT_MODE_ONE, MediaBarPolicy.nextRepeatMode(MediaBarPolicy.REPEAT_MODE_GROUP))
        assertEquals(MediaBarPolicy.REPEAT_MODE_NONE, MediaBarPolicy.nextRepeatMode(MediaBarPolicy.REPEAT_MODE_ONE))

        assertFalse(MediaBarPolicy.isRepeatEnabled(MediaBarPolicy.REPEAT_MODE_NONE))
        assertFalse(MediaBarPolicy.isRepeatEnabled(MediaBarPolicy.REPEAT_MODE_INVALID))
        assertTrue(MediaBarPolicy.isRepeatEnabled(MediaBarPolicy.REPEAT_MODE_ALL))
        assertTrue(MediaBarPolicy.isRepeatEnabled(MediaBarPolicy.REPEAT_MODE_ONE))
        assertTrue(MediaBarPolicy.isRepeatEnabled(MediaBarPolicy.REPEAT_MODE_GROUP))

        assertFalse(MediaBarPolicy.isRepeatOne(MediaBarPolicy.REPEAT_MODE_NONE))
        assertFalse(MediaBarPolicy.isRepeatOne(MediaBarPolicy.REPEAT_MODE_ALL))
        assertTrue(MediaBarPolicy.isRepeatOne(MediaBarPolicy.REPEAT_MODE_ONE))
    }

    @Test
    fun findsRepeatCustomActionByIdOrLocalizedLabel() {
        assertNull(
            MediaBarPolicy.findRepeatCustomActionId(
                listOf("com.example.SHUFFLE" to "シャッフル（オン）", "com.example.LIKE" to "高く評価")
            )
        )
        assertEquals(
            "com.example.REPEAT",
            MediaBarPolicy.findRepeatCustomActionId(
                listOf("com.example.LIKE" to "Like", "com.example.REPEAT" to "Playback mode")
            )
        )
        assertEquals(
            "custom_loop",
            MediaBarPolicy.findRepeatCustomActionId(
                listOf("custom_loop" to "Loop")
            )
        )
        assertEquals(
            "ytm_repeat_off",
            MediaBarPolicy.findRepeatCustomActionId(
                listOf("ytm_repeat_off" to "リピート（オフ）")
            )
        )
        assertEquals(
            "ytm_repeat_disabled",
            MediaBarPolicy.findRepeatCustomActionId(
                listOf("ytm_repeat_disabled" to "繰り返し再生は無効になっています")
            )
        )
        assertEquals(
            "ytm_repeat_one",
            MediaBarPolicy.findRepeatCustomActionId(
                listOf("ytm_repeat_one" to "1 曲リピート")
            )
        )
    }

    @Test
    fun parsesYouTubeMusicShuffleAndRepeatHintsWithoutFalseMatches() {
        assertEquals(
            CustomModeHint.Mode(MediaBarPolicy.SHUFFLE_MODE_ALL),
            MediaBarPolicy.parseShuffleCustomActionHint("action_1", "シャッフル（オン）")
        )
        assertEquals(
            CustomModeHint.Mode(MediaBarPolicy.SHUFFLE_MODE_NONE),
            MediaBarPolicy.parseShuffleCustomActionHint("action_1", "シャッフル（オフ）")
        )
        assertEquals(
            CustomModeHint.Disabled,
            MediaBarPolicy.parseShuffleCustomActionHint("action_1", "シャッフル再生は無効になっています")
        )
        assertEquals(
            CustomModeHint.Mode(MediaBarPolicy.SHUFFLE_MODE_ALL),
            MediaBarPolicy.parseShuffleCustomActionHint("action_1", "Shuffle on")
        )
        assertEquals(
            CustomModeHint.Mode(MediaBarPolicy.SHUFFLE_MODE_NONE),
            MediaBarPolicy.parseShuffleCustomActionHint("action_1", "Shuffle off")
        )
        assertEquals(
            CustomModeHint.Disabled,
            MediaBarPolicy.parseShuffleCustomActionHint("action_1", "Shuffle disabled")
        )
        assertEquals(
            CustomModeHint.Unknown,
            MediaBarPolicy.parseShuffleCustomActionHint("action_shuffle_offline", "Playback order")
        )

        assertEquals(
            CustomModeHint.Mode(MediaBarPolicy.REPEAT_MODE_NONE),
            MediaBarPolicy.parseRepeatCustomActionHint("action_2", "リピート（オフ）")
        )
        assertEquals(
            CustomModeHint.Mode(MediaBarPolicy.REPEAT_MODE_ALL),
            MediaBarPolicy.parseRepeatCustomActionHint("action_2", "リピート（オン）")
        )
        assertEquals(
            CustomModeHint.Mode(MediaBarPolicy.REPEAT_MODE_ONE),
            MediaBarPolicy.parseRepeatCustomActionHint("action_2", "1 曲リピート")
        )
        assertEquals(
            CustomModeHint.Disabled,
            MediaBarPolicy.parseRepeatCustomActionHint("action_2", "繰り返し再生は無効になっています")
        )
        assertEquals(
            CustomModeHint.Mode(MediaBarPolicy.REPEAT_MODE_NONE),
            MediaBarPolicy.parseRepeatCustomActionHint("action_2", "Repeat off")
        )
        assertEquals(
            CustomModeHint.Mode(MediaBarPolicy.REPEAT_MODE_ALL),
            MediaBarPolicy.parseRepeatCustomActionHint("action_2", "Repeat on")
        )
        assertEquals(
            CustomModeHint.Mode(MediaBarPolicy.REPEAT_MODE_ONE),
            MediaBarPolicy.parseRepeatCustomActionHint("action_2", "Repeat one")
        )
        assertEquals(
            CustomModeHint.Disabled,
            MediaBarPolicy.parseRepeatCustomActionHint("action_2", "Repeat disabled")
        )
        assertEquals(
            CustomModeHint.Mode(MediaBarPolicy.REPEAT_MODE_ONE),
            MediaBarPolicy.parseRepeatCustomActionHint("com.example.REPEAT1", "Mode")
        )
        assertEquals(
            CustomModeHint.Unknown,
            MediaBarPolicy.parseRepeatCustomActionHint("action_song_offline", "Playback order")
        )
    }

    @Test
    fun resolvesStandardCustomDisabledAndUnknownModes() {
        val standardShuffle = MediaBarPolicy.resolveShuffleMode(
            actions = MediaBarPolicy.ACTION_SET_SHUFFLE_MODE,
            controllerShuffleMode = MediaBarPolicy.SHUFFLE_MODE_ALL,
            customActions = listOf("ytm_shuffle" to "シャッフル（オフ）"),
        )
        assertTrue(standardShuffle.supported)
        assertFalse(standardShuffle.usesCustomAction)
        assertEquals(MediaBarPolicy.SHUFFLE_MODE_ALL, standardShuffle.mode)

        val customShuffle = MediaBarPolicy.resolveShuffleMode(
            actions = 241335L,
            controllerShuffleMode = MediaBarPolicy.SHUFFLE_MODE_NONE,
            customActions = listOf("ytm_shuffle" to "シャッフル（オン）"),
        )
        assertTrue(customShuffle.supported)
        assertTrue(customShuffle.usesCustomAction)
        assertEquals(MediaBarPolicy.SHUFFLE_MODE_ALL, customShuffle.mode)
        assertEquals("ytm_shuffle", customShuffle.customActionId)

        val disabledRepeat = MediaBarPolicy.resolveRepeatMode(
            actions = 241335L,
            controllerRepeatMode = MediaBarPolicy.REPEAT_MODE_NONE,
            customActions = listOf("ytm_repeat" to "繰り返し再生は無効になっています"),
        )
        assertFalse(disabledRepeat.supported)
        assertTrue(disabledRepeat.usesCustomAction)
        assertEquals(MediaBarPolicy.REPEAT_MODE_INVALID, disabledRepeat.mode)

        val unknownRepeat = MediaBarPolicy.resolveRepeatMode(
            actions = 0L,
            controllerRepeatMode = MediaBarPolicy.REPEAT_MODE_ONE,
            customActions = listOf("custom_repeat" to "Playback mode"),
        )
        assertTrue(unknownRepeat.supported)
        assertTrue(unknownRepeat.usesCustomAction)
        assertEquals(MediaBarPolicy.REPEAT_MODE_ONE, unknownRepeat.mode)

        val standardRepeat = MediaBarPolicy.resolveRepeatMode(
            actions = MediaBarPolicy.ACTION_SET_REPEAT_MODE,
            controllerRepeatMode = MediaBarPolicy.REPEAT_MODE_ALL,
            customActions = emptyList(),
        )
        assertTrue(standardRepeat.supported)
        assertFalse(standardRepeat.usesCustomAction)
        assertEquals(MediaBarPolicy.REPEAT_MODE_ALL, standardRepeat.mode)
    }

    @Test
    fun evaluatesRestoreActionAcrossLifecycleCases() {
        val customShuffleOff = ResolvedPlaybackMode(
            supported = true,
            mode = MediaBarPolicy.SHUFFLE_MODE_NONE,
            usesCustomAction = true,
            customActionId = "ytm_shuffle",
        )
        val customShuffleOn = customShuffleOff.copy(mode = MediaBarPolicy.SHUFFLE_MODE_ALL)
        val standardShuffleOff = ResolvedPlaybackMode(
            supported = true,
            mode = MediaBarPolicy.SHUFFLE_MODE_NONE,
            usesCustomAction = false,
            customActionId = null,
        )
        val customShuffleUnknown = customShuffleOff.copy(mode = MediaBarPolicy.SHUFFLE_MODE_INVALID)

        assertEquals(
            RestoreAction.MARK_DONE,
            MediaBarPolicy.evaluateRestoreAction(
                restoreEnabled = false,
                targetMode = MediaBarPolicy.SHUFFLE_MODE_ALL,
                resolved = customShuffleOff,
                isPlaybackActiveOrPaused = true,
                isPlaying = true,
                alreadyRestored = false,
                attempts = 0,
                maxAttempts = 4,
                elapsedSinceAttachMs = 0L,
                confirmGraceMs = 12_000L,
                modesMatch = MediaBarPolicy::shuffleModesMatch,
            )
        )

        // Stopped session matching target stays armed during grace window
        assertEquals(
            RestoreAction.WAIT,
            MediaBarPolicy.evaluateRestoreAction(
                restoreEnabled = true,
                targetMode = MediaBarPolicy.SHUFFLE_MODE_ALL,
                resolved = customShuffleOn,
                isPlaybackActiveOrPaused = false,
                isPlaying = false,
                alreadyRestored = false,
                attempts = 0,
                maxAttempts = 4,
                elapsedSinceAttachMs = 1_500L,
                confirmGraceMs = 12_000L,
                modesMatch = MediaBarPolicy::shuffleModesMatch,
            )
        )

        // Playing session matching target marks done
        assertEquals(
            RestoreAction.MARK_DONE,
            MediaBarPolicy.evaluateRestoreAction(
                restoreEnabled = true,
                targetMode = MediaBarPolicy.SHUFFLE_MODE_ALL,
                resolved = customShuffleOn,
                isPlaybackActiveOrPaused = true,
                isPlaying = true,
                alreadyRestored = false,
                attempts = 0,
                maxAttempts = 4,
                elapsedSinceAttachMs = 1_500L,
                confirmGraceMs = 12_000L,
                modesMatch = MediaBarPolicy::shuffleModesMatch,
            )
        )

        // Mismatched custom action sends custom until maxAttempts
        assertEquals(
            RestoreAction.SEND_CUSTOM,
            MediaBarPolicy.evaluateRestoreAction(
                restoreEnabled = true,
                targetMode = MediaBarPolicy.SHUFFLE_MODE_ALL,
                resolved = customShuffleOff,
                isPlaybackActiveOrPaused = true,
                isPlaying = true,
                alreadyRestored = false,
                attempts = 1,
                maxAttempts = 4,
                elapsedSinceAttachMs = 2_000L,
                confirmGraceMs = 12_000L,
                modesMatch = MediaBarPolicy::shuffleModesMatch,
            )
        )
        assertEquals(
            RestoreAction.MARK_DONE,
            MediaBarPolicy.evaluateRestoreAction(
                restoreEnabled = true,
                targetMode = MediaBarPolicy.SHUFFLE_MODE_ALL,
                resolved = customShuffleOff,
                isPlaybackActiveOrPaused = true,
                isPlaying = true,
                alreadyRestored = false,
                attempts = 4,
                maxAttempts = 4,
                elapsedSinceAttachMs = 5_000L,
                confirmGraceMs = 12_000L,
                modesMatch = MediaBarPolicy::shuffleModesMatch,
            )
        )

        // Mismatched standard player sends standard
        assertEquals(
            RestoreAction.SEND_STANDARD,
            MediaBarPolicy.evaluateRestoreAction(
                restoreEnabled = true,
                targetMode = MediaBarPolicy.SHUFFLE_MODE_ALL,
                resolved = standardShuffleOff,
                isPlaybackActiveOrPaused = true,
                isPlaying = false,
                alreadyRestored = false,
                attempts = 0,
                maxAttempts = 4,
                elapsedSinceAttachMs = 500L,
                confirmGraceMs = 12_000L,
                modesMatch = MediaBarPolicy::shuffleModesMatch,
            )
        )

        // Unknown custom action mode never blindly toggles
        assertEquals(
            RestoreAction.WAIT,
            MediaBarPolicy.evaluateRestoreAction(
                restoreEnabled = true,
                targetMode = MediaBarPolicy.SHUFFLE_MODE_ALL,
                resolved = customShuffleUnknown,
                isPlaybackActiveOrPaused = true,
                isPlaying = true,
                alreadyRestored = false,
                attempts = 0,
                maxAttempts = 4,
                elapsedSinceAttachMs = 2_000L,
                confirmGraceMs = 12_000L,
                modesMatch = MediaBarPolicy::shuffleModesMatch,
            )
        )
        assertEquals(
            RestoreAction.MARK_DONE,
            MediaBarPolicy.evaluateRestoreAction(
                restoreEnabled = true,
                targetMode = MediaBarPolicy.SHUFFLE_MODE_ALL,
                resolved = customShuffleUnknown,
                isPlaybackActiveOrPaused = true,
                isPlaying = true,
                alreadyRestored = false,
                attempts = 0,
                maxAttempts = 4,
                elapsedSinceAttachMs = 12_000L,
                confirmGraceMs = 12_000L,
                modesMatch = MediaBarPolicy::shuffleModesMatch,
            )
        )
    }

    @Test
    fun guardsPersistedModeDuringPendingRestoreAndAfterTimeout() {
        // Pending restore refuses to overwrite saved ALL with NONE
        assertFalse(
            MediaBarPolicy.shouldPersistObservedMode(
                observedMode = MediaBarPolicy.SHUFFLE_MODE_NONE,
                isValid = true,
                restoreEnabled = true,
                alreadyRestored = false,
                targetMode = MediaBarPolicy.SHUFFLE_MODE_ALL,
                ignoredFailedMode = null,
                modesMatch = MediaBarPolicy::shuffleModesMatch,
            )
        )
        // After restore completes, changes are persisted
        assertTrue(
            MediaBarPolicy.shouldPersistObservedMode(
                observedMode = MediaBarPolicy.SHUFFLE_MODE_NONE,
                isValid = true,
                restoreEnabled = true,
                alreadyRestored = true,
                targetMode = MediaBarPolicy.SHUFFLE_MODE_ALL,
                ignoredFailedMode = null,
                modesMatch = MediaBarPolicy::shuffleModesMatch,
            )
        )
        // After timeout on mismatched NONE, NONE is ignored until mode changes
        assertFalse(
            MediaBarPolicy.shouldPersistObservedMode(
                observedMode = MediaBarPolicy.REPEAT_MODE_NONE,
                isValid = true,
                restoreEnabled = true,
                alreadyRestored = true,
                targetMode = MediaBarPolicy.REPEAT_MODE_ALL,
                ignoredFailedMode = MediaBarPolicy.REPEAT_MODE_NONE,
                modesMatch = MediaBarPolicy::repeatModesMatch,
            )
        )
        assertTrue(
            MediaBarPolicy.shouldPersistObservedMode(
                observedMode = MediaBarPolicy.REPEAT_MODE_ONE,
                isValid = true,
                restoreEnabled = true,
                alreadyRestored = true,
                targetMode = MediaBarPolicy.REPEAT_MODE_ALL,
                ignoredFailedMode = MediaBarPolicy.REPEAT_MODE_NONE,
                modesMatch = MediaBarPolicy::repeatModesMatch,
            )
        )
    }
}
