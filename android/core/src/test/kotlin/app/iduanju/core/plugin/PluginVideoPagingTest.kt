package app.iduanju.core.plugin

import org.junit.Assert.assertEquals
import org.junit.Test

class PluginVideoPagingTest {
    @Test
    fun seenPluginIdsAreUnwrappedForTheMatchingProvider() {
        val providerId = "com.example.video"
        val ids = listOf(
            PluginVideo.sid(providerId, "series-one"),
            "series-two",
            PluginVideo.sid("com.other.video", "foreign-series"),
        )

        assertEquals(
            listOf("series-one", "series-two"),
            PluginVideo.contentIdsForPlugin(providerId, ids),
        )
    }
}
