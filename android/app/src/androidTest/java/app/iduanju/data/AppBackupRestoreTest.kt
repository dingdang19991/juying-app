package app.iduanju.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.iduanju.IdjApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppBackupRestoreTest {
    private val app get() = IdjApp.instance

    @Test
    fun nativeOnlyBackupPersistsAndReloadsSettings() = runBlocking {
        val prefs = app.getSharedPreferences("idj", Context.MODE_PRIVATE)
        val libraryPrefs = app.getSharedPreferences("library", Context.MODE_PRIVATE)
        val originalLine = libraryPrefs.getString("lineChoice", null)
        val originalQuality = libraryPrefs.getString("qualityChoice", null)
        val sid = "test:restore-choices"
        val key = SettingsStore.KEY_AUTO_REFRESH_SUBS
        val original = prefs.all[key] as? Boolean
        val incoming = !(original ?: true)
        val excluded = "stv.webdav.test.restore"
        val settings = JSONObject()
            .put(key, JSONObject().put("t", "b").put("v", incoming))
            .put(excluded, ArchiveCodec.stringEntry("ignored"))
        val choices = JSONObject()
            .put("lineChoice", ArchiveCodec.stringEntry(JSONObject().put(sid, "backup-line").toString()))
            .put("qualityChoice", ArchiveCodec.stringEntry(JSONObject().put(sid, "1080p").toString()))
        try {
            AppBackup.restore(app, archive(JSONObject().put("idj", settings).put("library", choices)))
            assertEquals(incoming, prefs.getBoolean(key, !incoming))
            assertEquals(incoming, app.settings.autoRefreshSubscriptions)
            assertFalse(prefs.contains(excluded))
            withContext(Dispatchers.Main) {
                assertEquals("backup-line", app.library.preferredLine(sid))
                assertEquals("1080p", app.library.preferredQuality(sid))
            }
        } finally {
            val editor = prefs.edit().remove(excluded)
            if (original == null) editor.remove(key) else editor.putBoolean(key, original)
            editor.commit()
            libraryPrefs.edit().putString("lineChoice", originalLine).putString("qualityChoice", originalQuality).commit()
            withContext(Dispatchers.Main) {
                app.settings.reloadFromPrefs()
                app.library.reloadFromPrefs()
            }
        }
    }

    @Test
    fun nativeAndPortableHistoryReportNewProgressOnceAndRespectDeletions() = runBlocking {
        val prefs = app.getSharedPreferences("library", Context.MODE_PRIVATE)
        withContext(Dispatchers.Main) { app.library.flush() }
        val history = prefs.getString("history", null)
        val meta = prefs.getString("historyMeta", null)
        val stamp = System.currentTimeMillis()
        val sid = "test:restore-$stamp"
        val deleted = "test:deleted-$stamp"
        val progress = JSONArray()
            .put(JSONObject().put("sid", sid).put("at", stamp).put("updatedAtMs", stamp))
            .put(JSONObject().put("sid", deleted).put("at", stamp).put("updatedAtMs", stamp))
        val deletion = WatchHistoryMeta(deleted = mapOf(deleted to stamp)).toJSON()
        val library = JSONObject()
            .put("history", ArchiveCodec.stringEntry(progress.toString()))
            .put("historyMeta", ArchiveCodec.stringEntry(deletion.toString()))
        val backup = archive(JSONObject().put("library", library), JSONObject().put("progress", progress))
        try {
            val result = AppBackup.restore(app, backup)
            assertEquals(listOf(sid), result.pulled.map { it.seriesId })
            assertFalse(app.library.history.any { it.seriesId == deleted })
            assertTrue(AppBackup.restore(app, backup).pulled.isEmpty())
        } finally {
            prefs.edit().putString("history", history).putString("historyMeta", meta).commit()
            withContext(Dispatchers.Main) { app.library.reloadFromPrefs() }
        }
    }

    @Test(expected = AppBackup.BackupException::class)
    fun failedCommitIsReportedToCaller() = runBlocking<Unit> {
        val context = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val prefs = super.getSharedPreferences(name, mode)
                return object : SharedPreferences by prefs {
                    override fun edit() = object : SharedPreferences.Editor by prefs.edit() {
                        override fun commit() = false
                    }
                }
            }
        }
        val settings = JSONObject().put("restoreTest", ArchiveCodec.stringEntry("value"))
        AppBackup.restore(context, archive(JSONObject().put("player", settings)))
    }

    private fun archive(native: JSONObject, portable: JSONObject? = null): ByteArray = JSONObject()
        .put("magic", AppBackup.MAGIC_STRING)
        .put("androidPrefsBase64", ArchiveCodec.encodeText(native.toString()))
        .put("portable", portable)
        .toString().toByteArray(Charsets.UTF_8)
}
