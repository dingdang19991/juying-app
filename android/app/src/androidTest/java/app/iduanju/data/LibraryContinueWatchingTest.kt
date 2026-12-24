package app.iduanju.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.iduanju.IdjApp
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryContinueWatchingTest {
    @Test
    fun sortedSnapshotRefreshesAfterHistoryChanges() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val library = IdjApp.instance.library
        val uniqueId = System.nanoTime().toString()
        val firstId = "snapshot-test:first:$uniqueId"
        val secondId = "snapshot-test:second:$uniqueId"

        try {
            instrumentation.runOnMainSync {
                val first = WatchProgress(firstId, "first", "", 0, 1, 0.0, 60.0, System.currentTimeMillis())
                val second = WatchProgress(secondId, "second", "", 0, 1, 0.0, 60.0, first.updatedAt + 1_000L)

                library.record(first)
                val recordedFirst = library.progress(firstId)!!
                assertEquals(listOf(recordedFirst), library.continueWatching.filter { it.seriesId == firstId })

                library.record(second)
                val recordedSecond = library.progress(secondId)!!
                assertEquals(listOf(recordedSecond, recordedFirst), library.continueWatching.filter { it.seriesId == firstId || it.seriesId == secondId })

                val updatedFirst = recordedFirst.copy(updatedAt = recordedSecond.updatedAt + 1_000L)
                library.record(updatedFirst)
                assertEquals(listOf(updatedFirst, second), library.continueWatching.filter { it.seriesId == firstId || it.seriesId == secondId })
            }
        } finally {
            instrumentation.runOnMainSync {
                library.removeProgress(firstId)
                library.removeProgress(secondId)
            }
        }
    }
}
