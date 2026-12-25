package app.iduanju.data

import app.iduanju.core.sync.SyncDocument
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AtomicPersistenceTest {
    @get:Rule val temp = TemporaryFolder()

    private fun blockedTarget(): File = temp.newFolder("destination").also { File(it, "keep").writeText("original") }

    @Test fun backupFailureIsReportedWithoutRemovingTheDestination() {
        val target = blockedTarget()
        assertThrows(IOException::class.java) { AppBackup.writeAtomic(target, "new".toByteArray()) }
        assertEquals("original", File(target, "keep").readText())
        assertEquals(listOf(target), temp.root.listFiles()?.toList())
    }

    @Test fun savingBaselineReportsFailedRename() {
        val target = blockedTarget()
        val store = SyncBaseStore(target)
        assertThrows(IOException::class.java) { store.save(SyncDocument(), "test") }
        assertEquals(listOf(target), temp.root.listFiles()?.toList())
    }

    @Test fun replacingAnExistingFilePreservesUnrelatedFiles() {
        val dest = temp.newFile("bundle.idjplugin")
        val sibling = temp.newFile("bundle.idjplugin.tmp").apply { writeText("unrelated") }
        dest.writeText("old")
        AppBackup.writeAtomic(dest, "new".toByteArray())
        assertEquals("new", dest.readText())
        assertEquals("unrelated", sibling.readText())
        val store = SyncBaseStore(temp.newFile("sync-base.json"))
        store.save(SyncDocument(), "test")
        assertNotNull(store.load("test"))
    }
}
