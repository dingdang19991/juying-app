package app.iduanju.ui.player

import android.content.pm.ActivityInfo
import android.view.OrientationEventListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerChromeTest {
    @Test
    fun longSourcesAndUnknownDurationsDoNotTriggerFullEpisodeDownloads() {
        assertFalse(canPrefetchWholeEpisode(true, 60_000L, 60))
        assertFalse(canPrefetchWholeEpisode(true, 60_000L, 0))
        assertFalse(canPrefetchWholeEpisode(false, 60_000L, 0))
        assertFalse(canPrefetchWholeEpisode(false, 0L, 120))
        assertFalse(canPrefetchWholeEpisode(false, 1_000_000L, 120))
        assertFalse(canPrefetchWholeEpisode(false, 60_000L, 181))
        assertTrue(canPrefetchWholeEpisode(false, 60_000L, 180))
        assertTrue(shouldDeferEpisodeWarmup(0L, 0L, longVideo = true))
        assertFalse(shouldDeferEpisodeWarmup(0L, 0L, longVideo = false))
        assertTrue(shouldDeferEpisodeWarmup(1_000_000L, 909_999L, longVideo = true))
        assertFalse(shouldDeferEpisodeWarmup(1_000_000L, 910_000L, longVideo = true))
        assertFalse(shouldDeferEpisodeWarmup(180_000L, 0L, longVideo = true))
    }

    @Test
    fun startupBufferGraceOnlyAppliesToSlowConnectionsWithLittleHeadroom() {
        assertFalse(needsMoreStartupBuffer(200L, 1f, -1, 500_000L))
        assertFalse(needsMoreStartupBuffer(200L, 1f, 1_000_000, -1L))
        assertFalse(needsMoreStartupBuffer(200L, 1f, 1_000_000, 1_250_000L))
        assertTrue(needsMoreStartupBuffer(800L, 1f, 1_000_000, 600_000L))
        assertFalse(needsMoreStartupBuffer(1_500L, 1f, 1_000_000, 600_000L))
        assertTrue(needsMoreStartupBuffer(1_500L, 2f, 1_000_000, 1_250_000L))
    }

    @Test
    fun orientationToggleAlwaysEnabledForPhones() {
        assertTrue(canTogglePlayerOrientation(tablet = false, landscape = false, manualLandscape = null))
        assertTrue(canTogglePlayerOrientation(tablet = false, landscape = true, manualLandscape = null))
        assertTrue(canTogglePlayerOrientation(tablet = false, landscape = true, manualLandscape = true))
        assertTrue(canTogglePlayerOrientation(tablet = true, landscape = false, manualLandscape = null))
        assertTrue(canTogglePlayerOrientation(tablet = true, landscape = true, manualLandscape = true))
        assertFalse(canTogglePlayerOrientation(tablet = true, landscape = true, manualLandscape = null))
    }

    @Test
    fun portraitEpisodePillTextFormatsRegularShiftedAndQueued() {
        assertEquals("第 100/120 集", portraitEpisodePillText(queued = false, epIndex = 99, episodeEp = 100, total = 120, shifted = false))
        assertEquals("第 1/12 集", portraitEpisodePillText(queued = false, epIndex = 0, episodeEp = 13, total = 12, shifted = true))
        assertEquals("章节 12/200", portraitEpisodePillText(queued = true, epIndex = 11, episodeEp = null, total = 200, shifted = false))
        assertEquals("选集", portraitEpisodePillText(queued = false, epIndex = 0, episodeEp = 1, total = 1, shifted = false))
    }

    @Test
    fun playerOrientationUsesFixedLandscapeAndPortraitPhoneDefault() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, defaultAppOrientation(smallestScreenWidthDp = 412))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, defaultAppOrientation(smallestScreenWidthDp = 600))

        // Manual landscape must NOT use raw SENSOR_LANDSCAPE (prevents 90<->270 flapping while held upright)
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            resolvePlayerOrientation(locked = false, manual = true, lockPortraitAutoRotate = false),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            resolvePlayerOrientation(locked = false, manual = true, lockPortraitAutoRotate = true),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            resolvePlayerOrientation(locked = false, manual = null, lockPortraitAutoRotate = true),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_USER,
            resolvePlayerOrientation(locked = false, manual = null, lockPortraitAutoRotate = false),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_LOCKED,
            resolvePlayerOrientation(locked = true, manual = true, lockPortraitAutoRotate = false),
        )
    }

    @Test
    fun orientationReleaseTrackerNeverSnapsPortraitVideoBackAndDebouncesHandoff() {
        val tracker = OrientationReleaseTracker(settleCooldownMs = 600L, holdDurationMs = 450L)
        // Portrait video manually toggled to landscape must NEVER release back to portrait when phone is held sideways
        assertFalse(
            tracker.shouldReleaseManual(
                orientationDeg = 90,
                manualTargetLandscape = true,
                lockPortraitAutoRotate = true,
                autoRotateEnabled = true,
                nowMs = 5_000L,
                manualChangedAtMs = 1_000L,
            ),
        )

        // During post-tap settle cooldown (<600ms), ignore sensor samples
        assertFalse(
            tracker.shouldReleaseManual(
                orientationDeg = 90,
                manualTargetLandscape = true,
                lockPortraitAutoRotate = false,
                autoRotateEnabled = true,
                nowMs = 1_500L,
                manualChangedAtMs = 1_000L,
            ),
        )

        // Marginal tilt (62 deg, below Android WindowManager's landscape threshold) must NOT release
        assertFalse(
            tracker.shouldReleaseManual(
                orientationDeg = 62,
                manualTargetLandscape = true,
                lockPortraitAutoRotate = false,
                autoRotateEnabled = true,
                nowMs = 3_000L,
                manualChangedAtMs = 1_000L,
            ),
        )

        // Sustained steady sideways reading (90 deg for >=450ms) releases cleanly to SCREEN_ORIENTATION_USER
        assertFalse(
            tracker.shouldReleaseManual(
                orientationDeg = 90,
                manualTargetLandscape = true,
                lockPortraitAutoRotate = false,
                autoRotateEnabled = true,
                nowMs = 2_000L,
                manualChangedAtMs = 1_000L,
            ),
        )
        assertFalse(
            tracker.shouldReleaseManual(
                orientationDeg = 88,
                manualTargetLandscape = true,
                lockPortraitAutoRotate = false,
                autoRotateEnabled = true,
                nowMs = 2_300L,
                manualChangedAtMs = 1_000L,
            ),
        )
        assertTrue(
            tracker.shouldReleaseManual(
                orientationDeg = 92,
                manualTargetLandscape = true,
                lockPortraitAutoRotate = false,
                autoRotateEnabled = true,
                nowMs = 2_460L,
                manualChangedAtMs = 1_000L,
            ),
        )

        // Unknown orientation resets hold timer
        assertFalse(
            tracker.shouldReleaseManual(
                orientationDeg = OrientationEventListener.ORIENTATION_UNKNOWN,
                manualTargetLandscape = true,
                lockPortraitAutoRotate = false,
                autoRotateEnabled = true,
                nowMs = 2_500L,
                manualChangedAtMs = 1_000L,
            ),
        )
    }

    @Test
    fun playbackClockSeekHoldPreventsZeroSnapAndPreservesPositiveDuration() {
        val clock = PlaybackClock()
        clock.updateFromPlayer(rawPosMs = 30_000L, rawDurMs = 3_600_000L, rawBufferedMs = 60_000L, live = false, buffering = false, nowMs = 1_000L)
        assertEquals(30_000L, clock.pos)
        assertEquals(3_600_000L, clock.dur)

        // User drags scrubber to 30:00 (1,800,000 ms)
        clock.beginSeekHold(targetMs = 1_800_000L, nowMs = 2_000L)
        assertEquals(1_800_000L, clock.pos)

        // Mid-seek: ExoPlayer reports 0ms position and C.TIME_UNSET (<0) duration while buffering
        clock.updateFromPlayer(rawPosMs = 0L, rawDurMs = Long.MIN_VALUE + 1, rawBufferedMs = 0L, live = false, buffering = true, nowMs = 2_500L)
        assertEquals("Scrubber must hold seek target instead of snapping to 0", 1_800_000L, clock.pos)
        assertEquals("Known duration must be preserved across transient TIME_UNSET", 3_600_000L, clock.dur)

        // Even past soft 3s window, keep holding while still buffering on long network seek
        clock.updateFromPlayer(rawPosMs = 0L, rawDurMs = 3_600_000L, rawBufferedMs = 0L, live = false, buffering = true, nowMs = 6_000L)
        assertEquals(1_800_000L, clock.pos)

        // Once engine is READY near target, release hold and follow actual playback position
        clock.updateFromPlayer(rawPosMs = 1_800_400L, rawDurMs = 3_600_000L, rawBufferedMs = 1_820_000L, live = false, buffering = false, nowMs = 6_500L)
        assertEquals(1_800_400L, clock.pos)
        assertEquals(null, clock.activeSeekTargetMs(nowMs = 6_500L))
    }

    @Test
    fun episodeCacheIdentitySeparatesPlaybackLines() {
        val episodeId = "episode-42"

        assertEquals(episodeId, EpisodeCache.cacheId(episodeId))
        assertEquals(episodeId, EpisodeCache.cacheId(episodeId, ""))
        assertTrue(EpisodeCache.cacheId(episodeId, "line-a") != EpisodeCache.cacheId(episodeId, "line-b"))
        assertEquals(EpisodeCache.cacheId(episodeId, "line-a"), EpisodeCache.cacheId(episodeId, "line-a"))
    }

    @Test
    fun mobileAndTvShareShortTransitionLoadingGate() {
        assertFalse(shouldShowEpisodeSwitchLoading(waiting = true, episodeSwitching = true, handoffAvailable = false, graceElapsed = false))
        assertFalse(shouldShowEpisodeSwitchLoading(waiting = true, episodeSwitching = true, handoffAvailable = true, graceElapsed = true))
        assertTrue(shouldShowEpisodeSwitchLoading(waiting = true, episodeSwitching = true, handoffAvailable = false, graceElapsed = true))
        assertFalse(shouldShowEpisodeSwitchLoading(waiting = false, episodeSwitching = true, handoffAvailable = false, graceElapsed = true))
        assertTrue(shouldShowEpisodeSwitchLoading(waiting = true, episodeSwitching = false, handoffAvailable = false, graceElapsed = false))
    }

    @Test
    fun doubleTapSeekSettingControlsOnlyEnabledVideoSideSeeks() {
        assertEquals(PlayerDoubleTapAction.Ignore, playerDoubleTapAction(20f, 300f, live = false, enabled = false))
        assertEquals(PlayerDoubleTapAction.Ignore, playerDoubleTapAction(280f, 300f, live = false, enabled = false))
        assertEquals(PlayerDoubleTapAction.SeekBackward, playerDoubleTapAction(20f, 300f, live = false, enabled = true))
        assertEquals(PlayerDoubleTapAction.SeekForward, playerDoubleTapAction(280f, 300f, live = false, enabled = true))
        assertEquals(PlayerDoubleTapAction.TogglePlayback, playerDoubleTapAction(150f, 300f, live = false, enabled = false))
        assertEquals(PlayerDoubleTapAction.TogglePlayback, playerDoubleTapAction(20f, 300f, live = true, enabled = false))
        assertFalse(shouldShowPlayerSeekButtons(live = false, enabled = false))
        assertTrue(shouldShowPlayerSeekButtons(live = false, enabled = true))
        assertFalse(shouldShowPlayerSeekButtons(live = true, enabled = true))
    }

    @Test
    fun backgroundFrameWaitsForPlaybackAndYieldsToScrubbingAndTransitions() {
        assertFalse(canWarmFirstFrame(6_000L, 0L, false))
        assertFalse(canWarmFirstFrame(5_999L, 60_000L, false))
        assertTrue(canWarmFirstFrame(6_000L, 60_000L, false))
        assertFalse(canWarmFirstFrame(6_000L, 60_000L, true))
        assertTrue(canWarmFirstFrame(54_999L, 60_000L, false))
        assertFalse(canWarmFirstFrame(55_000L, 60_000L, false))
    }

    @Test
    fun completeEpisodePrefetchStartsNearTheEndWithHealthyCurrentBuffer() {
        assertFalse(canStartCompleteEpisodePrefetch(durationMs = 120_000L, positionMs = 0L, isBuffering = false, bufferedAheadMs = 12_000L))
        assertFalse(canStartCompleteEpisodePrefetch(durationMs = 60_000L, positionMs = 35_000L, isBuffering = true, bufferedAheadMs = 12_000L))
        assertFalse(canStartCompleteEpisodePrefetch(durationMs = 60_000L, positionMs = 35_000L, isBuffering = false, bufferedAheadMs = 11_999L))
        assertTrue(canStartCompleteEpisodePrefetch(durationMs = 60_000L, positionMs = 35_000L, isBuffering = false, bufferedAheadMs = 12_000L))
    }
}
