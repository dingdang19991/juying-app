package app.iduanju.data

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.iduanju.IdjApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryContinueWatchingTest {
    @Test
    fun localClearPreservesPeerProgressAndSyncClearPropagatesBothWays() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun device(label: String) = object : ContextWrapper(instrumentation.targetContext) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("history-sync-$label-$name", mode)
        }
        fun LibraryStore.pullFrom(peer: LibraryStore) {
            mergePortable(
                incomingProgress = peer.history.toList(),
                incomingFavorites = emptyList(),
                incomingSearch = emptyList(),
                incomingProgressMeta = peer.watchHistoryMeta(),
            )
            reloadFromPrefs()
        }
        instrumentation.runOnMainSync {
            val phoneContext = device("phone")
            val tvContext = device("tv")
            val stores = listOf(phoneContext, tvContext).map { it.getSharedPreferences("library", Context.MODE_PRIVATE) }
            stores.forEach { it.edit().clear().commit() }
            val phone = LibraryStore(phoneContext)
            val tv = LibraryStore(tvContext)
            try {
                val shared = WatchProgress("shared", "剧名", "", 0, 1, 1.0, 60.0, 1_000L)
                phone.record(shared)
                phone.record(shared.copy(seriesId = "deleted"))
                tv.pullFrom(phone)
                val newer = shared.copy(seconds = 35.0, updatedAt = 2_000L)
                tv.record(newer)
                phone.removeProgress("deleted")
                phone.clearLocalHistory()
                phone.flush()
                phone.reloadFromPrefs()

                tv.pullFrom(phone)
                assertEquals(listOf(newer), tv.continueWatching)
                phone.pullFrom(tv)
                assertEquals(listOf(newer), phone.continueWatching)

                phone.clearHistory()
                tv.pullFrom(phone)
                assertTrue(tv.continueWatching.isEmpty())
                tv.record(shared)
                phone.pullFrom(tv)
                assertEquals(tv.continueWatching, phone.continueWatching)
                assertTrue(phone.continueWatching.single().updatedAt > phone.watchHistoryMeta().clearedAt)
            } finally {
                phone.flush()
                tv.flush()
                stores.forEach { it.edit().clear().commit() }
            }
        }
    }

    @Test
    fun onlySyncedClearSuppressesOlderProgressAfterReload() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = object : ContextWrapper(instrumentation.targetContext) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("history-clear-test-$name", mode)
        }
        val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)
        instrumentation.runOnMainSync {
            prefs.edit().clear().commit()
            val library = LibraryStore(context)
            try {
                library.removeProgress("deleted")
                val originalMeta = library.watchHistoryMeta()
                val record = WatchProgress("local", "剧名", "", 0, 1, 1.0, 60.0, 1_000L)
                library.record(record)
                library.toggleFavorite(record.seriesId, record.title, record.cover)
                library.clearLocalHistory()
                library.flush()
                library.reloadFromPrefs()
                assertTrue(library.continueWatching.isEmpty())
                assertEquals(originalMeta, library.watchHistoryMeta())
                assertTrue(library.isFavorite(record.seriesId))
                assertEquals(1, library.mergeCloudWatchHistory(listOf(record)))

                library.clearHistory()
                library.flush()
                library.reloadFromPrefs()
                assertTrue(library.watchHistoryMeta().clearedAt > record.updatedAt)
                assertEquals(0, library.mergeCloudWatchHistory(listOf(record)))
                assertTrue(library.continueWatching.isEmpty())
                assertTrue(library.isFavorite(record.seriesId))
            } finally {
                library.flush()
                prefs.edit().clear().commit()
            }
        }
    }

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
