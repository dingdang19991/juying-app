package app.iduanju.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.iduanju.IdjApp
import app.iduanju.core.hls.HLSAdFilter
import app.iduanju.core.sync.SyncV2Manifest
import app.iduanju.data.AppBackup
import app.iduanju.data.WebDAVSync
import app.iduanju.tv.support.MockWebDav
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

private const val USERNAME = "demo@tv.com"
private const val PASSWORD = "pass"
private const val BLOB_DIR = "/dav/juying/sync2/blobs/"

/** Android TV WebDAV history, preference and legacy-payload sync integration tests. */
@RunWith(AndroidJUnit4::class)
class TvConfigSyncTest {
    private val app get() = IdjApp.instance
    private val sync get() = app.webdav
    private lateinit var dav: MockWebDav
    private var savedAdStrip = true

    @Before
    fun setUp() {
        sync.clearConfig()
        savedAdStrip = app.settings.adStripEnabled
        dav = MockWebDav(USERNAME, PASSWORD)
        dav.seed(cloudArchive())
        sync.serverURL = dav.start()
        sync.username = USERNAME
        sync.password = PASSWORD
        sync.saveConfig()
    }

    @After
    fun tearDown() {
        sync.clearConfig()
        app.settings.adStripEnabled = savedAdStrip
        HLSAdFilter.enabled = savedAdStrip
        dav.shutdown()
    }

    @Test
    fun localPreferenceChangeSurvivesStaleCloud() = runBlocking {
        sync.syncNow()
        app.settings.adStripEnabled = false
        sync.syncNow()

        assertFalse(app.settings.adStripEnabled)
        assertFalse(cloudPortable().getBoolean("adStripEnabled"))
        assertRetiredPayloadRemoved(cloudPortable())
    }

    @Test
    fun remotePreferenceChangeIsAdopted() = runBlocking {
        sync.syncNow()
        editCloud { it.put("adStripEnabled", false) }
        sync.syncNow()

        assertFalse(app.settings.adStripEnabled)
        assertFalse(cloudPortable().getBoolean("adStripEnabled"))
    }

    @Test
    fun retiredMangaAndTelegramPayloadsAreRemovedOnSync() = runBlocking {
        sync.syncNow()
        editCloud { portable ->
            portable.put("tgChannels", JSONArray().put(JSONObject().put("username", "old-channel")))
                .put("mangaFavorites", JSONArray().put(JSONObject().put("id", "old-manga")))
                .put("mangaProgress", JSONArray())
        }
        sync.syncNow()

        assertRetiredPayloadRemoved(cloudPortable())
    }

    @Test
    fun uploadUsesConditionalManifestAndRetriesOn412() = runBlocking {
        sync.syncNow()
        assertTrue(
            dav.putLog.any { it.path.endsWith(SyncV2Manifest.MANIFEST_PATH) && it.condition == "If-None-Match=*" && it.code == 204 },
        )
        val afterFirst = dav.putLog.size
        sync.syncNow()
        assertEquals(afterFirst, dav.putLog.size)

        app.settings.adStripEnabled = !app.settings.adStripEnabled
        dav.failNextPuts(1)
        sync.syncNow()
        val attempts = dav.putLog.drop(afterFirst)
        assertTrue(attempts.any { it.code == 412 })
        val success = attempts.last { it.path.endsWith(SyncV2Manifest.MANIFEST_PATH) }
        assertEquals(204, success.code)
        assertTrue(success.condition.startsWith("If-Match="))

        app.settings.adStripEnabled = !app.settings.adStripEnabled
        dav.failNextPuts(3)
        try {
            sync.syncNow()
            throw AssertionError("连续 412 应当报错")
        } catch (e: WebDAVSync.SyncException) {
            assertTrue(e.message.orEmpty().contains("重试 3 次"))
        }
    }

    @Test
    fun firstUploadCreatesV2ManifestOnly() = runBlocking {
        val fresh = MockWebDav(USERNAME, PASSWORD).apply { seedFolder() }
        try {
            sync.serverURL = fresh.start()
            sync.saveConfig()
            assertTrue(sync.syncNow().startsWith("首次上传完成"))
            assertEquals(6, fresh.putLog.count { it.path.contains(BLOB_DIR) })
            assertTrue(fresh.putLog.last().path.endsWith(SyncV2Manifest.MANIFEST_PATH))
            assertNull(fresh.cloudFile())
        } finally {
            fresh.shutdown()
        }
    }

    private fun cloudArchive(): ByteArray {
        val portable = JSONObject()
            .put("tgChannels", JSONArray().put(JSONObject().put("username", "old-channel")))
            .put("mangaFavorites", JSONArray().put(JSONObject().put("id", "old-manga")))
            .put("mangaFavMeta", JSONObject())
            .put("mangaProgress", JSONArray())
            .put("mangaProgressMeta", JSONObject())
            .put("adStripEnabled", true)
        return encode(JSONObject().put("magic", AppBackup.MAGIC_STRING).put("portable", portable))
    }

    private fun editCloud(change: (JSONObject) -> Unit) {
        val v2 = dav.v2Archive()
        if (v2 != null) {
            change(v2.getJSONObject("portable"))
            dav.writeV2(v2)
        } else {
            val root = decodeCloud()
            change(root.getJSONObject("portable"))
            dav.replaceCloudFile(encode(root))
        }
    }

    private fun cloudPortable(): JSONObject = (dav.v2Archive() ?: decodeCloud()).getJSONObject("portable")

    private fun assertRetiredPayloadRemoved(portable: JSONObject) {
        for (key in listOf("tgChannels", "mangaFavorites", "mangaFavMeta", "mangaProgress", "mangaProgressMeta")) {
            assertFalse("$key should be removed from the synchronized payload", portable.has(key))
        }
        assertFalse(portable.optJSONObject("configTombstones")?.has("tgChannels") == true)
    }

    private fun decodeCloud(): JSONObject {
        val bytes = requireNotNull(dav.cloudFile())
        return JSONObject(String(AppBackup.decodeArchive(bytes), Charsets.UTF_8))
    }

    private fun encode(root: JSONObject): ByteArray = AppBackup.encodeArchive(root.toString().toByteArray(Charsets.UTF_8))
}
