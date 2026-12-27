package app.iduanju.ui.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultPlaybackSpeedsTest {
    @Test
    fun threeTimesLabelMapsToThreeTimesValue() {
        val index = DefaultPlaybackSpeeds.labels.indexOf("3.0×")

        assertEquals(5, index)
        assertEquals(3.0f, DefaultPlaybackSpeeds.values[index], 0f)
    }

    @Test
    fun everyVisibleOptionHasAMatchingSupportedSpeed() {
        assertEquals(
            listOf("0.75×", "1.0×", "1.25×", "1.5×", "2.0×", "3.0×"),
            DefaultPlaybackSpeeds.labels,
        )
        assertEquals(DefaultPlaybackSpeeds.values.size, DefaultPlaybackSpeeds.labels.size)
        assertEquals(DefaultPlaybackSpeeds.values.size, DefaultPlaybackSpeeds.values.distinct().size)
        DefaultPlaybackSpeeds.labels.forEachIndexed { index, label ->
            val speed = DefaultPlaybackSpeeds.values[index]
            assertEquals("${speed}×", label)
            assertTrue(speed in 0.5f..3.0f)
        }
    }
}
