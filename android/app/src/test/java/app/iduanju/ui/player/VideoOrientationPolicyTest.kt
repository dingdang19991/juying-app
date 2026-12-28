package app.iduanju.ui.player

import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoOrientationPolicyTest {
    @Test
    fun knownAspectOverridesPortraitFallback() {
        assertEquals(true, detectedVideoLandscape(16f / 9f, portraitFallback = true))
    }

    @Test
    fun knownPortraitAspectResolvesToPortrait() {
        assertEquals(false, detectedVideoLandscape(9f / 16f, portraitFallback = false))
        assertEquals(false, detectedVideoLandscape(1f, portraitFallback = false))
    }

    @Test
    fun unknownAspectDoesNotForceOrientation() {
        assertNull(detectedVideoLandscape(0f, portraitFallback = false))
        assertNull(detectedVideoLandscape(-1f, portraitFallback = false))
        assertEquals(false, detectedVideoLandscape(0f, portraitFallback = true))
    }

    @Test
    fun orientationDefersOnlyWhileSwitchingWithUnknownAspect() {
        assertTrue(shouldDeferOrientationForMediaSwitch(true, true, 0f))
        assertTrue(shouldDeferOrientationForMediaSwitch(true, true, -1f))
        assertFalse(shouldDeferOrientationForMediaSwitch(true, true, 9f / 16f))
        assertFalse(shouldDeferOrientationForMediaSwitch(true, false, 0f))
        assertFalse(shouldDeferOrientationForMediaSwitch(false, true, 0f))
    }

    @Test
    fun followPreferenceOnlyAppliesBelowTabletSmallestWidth() {
        assertTrue(shouldApplyVideoOrientation(enabled = true, smallestScreenWidthDp = 599))
        assertFalse(shouldApplyVideoOrientation(enabled = true, smallestScreenWidthDp = 600))
        assertFalse(shouldApplyVideoOrientation(enabled = false, smallestScreenWidthDp = 411))
        assertFalse(shouldApplyVideoOrientation(enabled = true, smallestScreenWidthDp = 411, isTablet = true))
    }

    @Test
    fun manualAndLockedOrientationOverrideVideoFollow() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            resolvePlayerOrientation(
                locked = false,
                manual = null,
                lockPortraitAutoRotate = false,
                followVideoOrientation = true,
                mediaLandscape = true,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            resolvePlayerOrientation(
                locked = false,
                manual = false,
                lockPortraitAutoRotate = false,
                followVideoOrientation = true,
                mediaLandscape = true,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_LOCKED,
            resolvePlayerOrientation(
                locked = true,
                manual = false,
                lockPortraitAutoRotate = false,
                followVideoOrientation = true,
                mediaLandscape = true,
            ),
        )
    }

    @Test
    fun disabledOrTabletKeepsExistingOrientationPolicy() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_USER,
            resolvePlayerOrientation(
                locked = false,
                manual = null,
                lockPortraitAutoRotate = false,
                followVideoOrientation = false,
                mediaLandscape = true,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            resolvePlayerOrientation(
                locked = false,
                manual = null,
                lockPortraitAutoRotate = true,
                followVideoOrientation = true,
                mediaLandscape = null,
            ),
        )
    }

    @Test
    fun manualOrientationPersistsWhilePreferenceChangesForSameMedia() {
        assertEquals(true, manualOrientationForMedia(true, "episode-1", "episode-1"))
        assertEquals(false, manualOrientationForMedia(false, "episode-1", "episode-1"))
    }

    @Test
    fun manualOrientationClearsWhenCurrentMediaChanges() {
        assertNull(manualOrientationForMedia(true, "episode-1", "episode-2"))
        assertNull(manualOrientationForMedia(false, "episode-1", null))
    }

    @Test
    fun staleVideoAspectIsIgnoredForDifferentMediaId() {
        assertEquals(0f, videoAspectForCurrentMedia(9f / 16f, "episode-1", "episode-2"), 0f)
        assertEquals(16f / 9f, videoAspectForCurrentMedia(16f / 9f, "episode-2", "episode-2"), 0f)
        assertEquals(0f, videoAspectForCurrentMedia(16f / 9f, "episode-1", null), 0f)
    }
}
