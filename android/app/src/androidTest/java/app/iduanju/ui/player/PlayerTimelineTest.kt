package app.iduanju.ui.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerTimelineTest {
    @get:Rule val ui = createComposeRule()

    private val clock = PlaybackClock().apply {
        dur = 80_000L
        pos = 79_000L
    }
    private val preview = SeekPreviewState()
    private val seeks = mutableListOf<Long>()

    private fun showTimeline() {
        ui.setContent { PlayerTimeBar(clock, false, preview) { seeks.add(it) } }
    }

    @Test
    fun dragAcrossEpisodeBoundaryDoesNotSeekInNextEpisode() {
        showTimeline()
        val track = ui.onNodeWithContentDescription("播放进度")
        track.performTouchInput {
            down(Offset(width * 0.9f, centerY))
            moveTo(center)
        }
        ui.runOnIdle {
            assertTrue(preview.active)
            clock.reset()
            clock.dur = 60_000L
            assertFalse("An old drag can request a thumbnail before recomposition", preview.active)
        }
        track.performTouchInput { up() }
        ui.runOnIdle {
            assertEquals(emptyList<Long>(), seeks)
            assertFalse(preview.active)
        }

        track.performTouchInput {
            down(Offset(width * 0.1f, centerY))
            moveTo(center)
            up()
        }
        ui.runOnIdle {
            assertTrue(seeks.single() in 29_800L..30_200L)
            assertFalse(preview.active)
        }
    }

    @Test
    fun tapHeldAcrossEqualLengthEpisodesDoesNotSkipAhead() {
        showTimeline()
        val track = ui.onNodeWithContentDescription("播放进度")
        track.performTouchInput { down(center) }
        ui.runOnIdle {
            clock.reset()
            clock.dur = 80_000L
        }
        track.performTouchInput { up() }
        ui.runOnIdle { assertEquals(emptyList<Long>(), seeks) }
    }

    @Test
    fun draggingBackFromTheLastSecondsKeepsTheCardButSkipsDecoding() {
        clock.pos = 78_000L
        preview.begin(0.93f, clock)
        preview.update(0.55f)
        assertTrue(preview.active)
        assertFalse(preview.canExtractFrame())
    }

    @Test
    fun extractionStopsWhenTheTargetOrPlaybackEntersTheFinalFiveSeconds() {
        clock.pos = 40_000L
        preview.begin(0.95f, clock)
        assertFalse(preview.canExtractFrame())
        preview.update(0.55f)
        assertTrue(preview.canExtractFrame())
        clock.pos = 75_000L
        assertFalse(preview.canExtractFrame())
        clock.reset()
        assertFalse(preview.canExtractFrame())
    }
}
