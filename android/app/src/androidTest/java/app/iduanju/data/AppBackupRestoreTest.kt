package app.iduanju.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.iduanju.IdjApp
import app.iduanju.plugin.PluginStore
import java.io.File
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

    @Test
    fun malformedPluginDoesNotReplaceBundleOrPublishIncomingIndex() = runBlocking<Unit> {
        val root = File(app.cacheDir, "restore-invalid-" + System.nanoTime()).apply { check(mkdirs()) }
        val prefs = app.getSharedPreferences("invalid-restore-test", Context.MODE_PRIVATE)
        val context = object : ContextWrapper(app) {
            override fun getFilesDir() = root
            override fun getSharedPreferences(name: String, mode: Int) = prefs
        }
        val id = "com.example.invalid"
        val target = File(root, "plugins/$id/bundle.idjplugin")
        fun index(version: String) = JSONArray().put(JSONObject().put("id", id).put("version", version)).toString()
        val settings = JSONObject().put(PluginStore.KEY, ArchiveCodec.stringEntry(index("2")))
        val portable = JSONObject().put("pluginBundles", JSONArray().put(
            JSONObject().put("id", id).put("bundleText", "{broken")
        ))
        val files = JSONObject().put("manifest.json", ArchiveCodec.encodeText("""{"id":"$id","entry":"main.js"}"""))
            .put("main.js", ArchiveCodec.encodeText("test"))
        try {
            prefs.edit().putString(PluginStore.KEY, index("1")).commit()
            check(target.parentFile!!.mkdirs())
            target.writeText("previous")
            val native = JSONObject().put("idj", settings)
            val backups = listOf(
                JSONObject(String(archive(native, portable))),
                JSONObject(String(archive(native))).put("pluginFiles", JSONObject().put(id, files)),
                JSONObject(String(archive(native, portable))).put("pluginFiles", JSONObject().put(id,
                    JSONObject().put("bundle.idjplugin", ArchiveCodec.encodeText("duplicate")))),
            )
            for (backup in backups) {
                val failure = runCatching { AppBackup.restore(context, backup) }.exceptionOrNull()
                assertTrue("expected a partial restore error for $id, got $failure", failure is AppBackup.BackupException)
                assertEquals("previous", target.readText())
                assertEquals(index("1"), prefs.getString(PluginStore.KEY, null))
            }
        } finally {
            prefs.edit().clear().commit()
            root.deleteRecursively()
        }
    }

    @Test
    fun portableFailureDoesNotIndexBrokenEntryOrPreventOtherPluginRestore() = runBlocking<Unit> {
        val root = File(app.cacheDir, "restore-portable-" + System.nanoTime()).apply { check(mkdirs()) }
        val prefs = app.getSharedPreferences("portable-restore-test", Context.MODE_PRIVATE)
        val context = object : ContextWrapper(app) {
            override fun getFilesDir() = root
            override fun getSharedPreferences(name: String, mode: Int) = prefs
        }
        fun manifest(id: String) = """{"schema":1,"id":"$id","name":"Test","version":"1.0.0",
            "author":{"name":"test"},"type":"video","adult":false,"minAppVersion":"1.0","entry":"main.js",
            "permissions":{"http":["example.org"]},"capabilities":["home","detail","play"]}"""
        val broken = "com.example.broken"
        val other = "com.example.other"
        val bundle = JSONObject().put("manifest", JSONObject(manifest(broken)))
            .put("files", JSONObject().put("main.js", "test")).toString()
        val portable = JSONObject().put("pluginBundles", JSONArray().put(JSONObject()
            .put("id", broken).put("bundleText", bundle).put("storageJson", "{}").put("enabled", false)))
        val files = JSONObject().put("manifest.json", ArchiveCodec.encodeText(manifest(other)))
            .put("main.js", ArchiveCodec.encodeText("test"))
        val backup = JSONObject().put("portable", portable).put("pluginFiles", JSONObject()
            .put(other, files).put(broken, JSONObject().put("bundle.idjplugin", ArchiveCodec.encodeText(bundle))))
        val blocked = File(root, "plugins/$broken/storage.json")
        val previous = File(blocked.parentFile, "bundle.idjplugin")
        try {
            prefs.edit().clear().commit()
            check(blocked.mkdirs())
            File(blocked, "keep").writeText("old")
            previous.writeText("previous")
            val failure = runCatching { AppBackup.restore(context, backup) }.exceptionOrNull()
            assertTrue(failure is AppBackup.BackupException)
            assertEquals("previous", previous.readText())
            assertTrue(File(root, "plugins/$other/bundle.idjplugin").isFile)
            val index = JSONArray(prefs.getString(PluginStore.KEY, "[]"))
            assertEquals(1, index.length())
            assertEquals(other, index.getJSONObject(0).getString("id"))
            check(blocked.deleteRecursively())
            AppBackup.restore(context, backup)
            assertEquals(bundle, previous.readText())
            assertEquals("{}", blocked.readText())
            val retried = JSONArray(prefs.getString(PluginStore.KEY, "[]"))
            assertEquals(2, retried.length())
            assertFalse(retried.getJSONObject(1).getBoolean("enabled"))
        } finally {
            prefs.edit().clear().commit()
            root.deleteRecursively()
        }
    }

    @Test
    fun pluginFileFailurePreservesPriorIndexAndAllowsRetry() = runBlocking<Unit> {
        val root = File(app.cacheDir, "restore-test-" + System.nanoTime()).apply { check(mkdirs()) }
        val prefs = app.getSharedPreferences(root.name, Context.MODE_PRIVATE)
        val context = object : ContextWrapper(app) {
            override fun getFilesDir() = root
            override fun getSharedPreferences(name: String, mode: Int) = prefs
        }
        val id = "com.example.backup"
        val old = JSONArray().put(JSONObject().put("id", id).put("version", "1")).toString()
        val next = JSONArray().put(JSONObject().put("id", id).put("version", "2")).toString()
        val settings = JSONObject().put(PluginStore.KEY, ArchiveCodec.stringEntry(next))
        val target = File(root, "plugins/$id/bundle.idjplugin")
        val backup = JSONObject(String(archive(JSONObject().put("idj", settings))))
            .put("pluginFiles", JSONObject().put(id, JSONObject().put("bundle.idjplugin", ArchiveCodec.encodeText("new"))))
        try {
            prefs.edit().putString(PluginStore.KEY, old).commit()
            check(target.mkdirs())
            File(target, "keep").writeText("old")
            val failure = runCatching { AppBackup.restore(context, backup) }.exceptionOrNull()
            assertTrue("expected partial restore error, got $failure", failure is AppBackup.BackupException)
            assertEquals(old, prefs.getString(PluginStore.KEY, null))
            assertEquals("old", File(target, "keep").readText())
            check(target.deleteRecursively())
            AppBackup.restore(context, backup)
            assertEquals("new", target.readText())
            assertEquals(next, prefs.getString(PluginStore.KEY, null))
        } finally {
            prefs.edit().clear().commit()
            root.deleteRecursively()
        }
    }

    private fun archive(native: JSONObject, portable: JSONObject? = null): ByteArray = JSONObject()
        .put("magic", AppBackup.MAGIC_STRING)
        .put("androidPrefsBase64", ArchiveCodec.encodeText(native.toString()))
        .put("portable", portable)
        .toString().toByteArray(Charsets.UTF_8)
}
