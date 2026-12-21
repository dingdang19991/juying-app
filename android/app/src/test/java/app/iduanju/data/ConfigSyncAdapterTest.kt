package app.iduanju.data

import app.iduanju.core.sync.CanonicalJson
import app.iduanju.core.sync.SyncBaseline
import app.iduanju.core.sync.ThreeWayMerger
import app.iduanju.core.util.Base64Codec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JSON tests for the Android WebDAV three-way merge adapter. */
class ConfigSyncAdapterTest {
    private val merger = ThreeWayMerger()

    @Test
    fun nativePrefsBecomeCompleteGroupsAndExcludeRetiredFeatures() {
        val doc = ConfigDocExtractor.extract(archive(nativePrefs(), portable()))
        val idj = doc.groups.getValue("android:idj")

        assertTrue(idj.isComplete)
        assertEquals(setOf("stv.danmaku.opacity"), idj.values.keys)
        assertEquals(setOf("lineChoice"), doc.groups.getValue("android:library").values.keys)
        assertTrue(AppBackup.BACKUP_PREFS.all { doc.groups.containsKey("android:$it") })
        assertTrue(doc.collections.keys.none { it.contains("tg") || it.contains("manga") })
        assertFalse(SyncPrefKeys.isThreeWayScalar("idj", "stv.tg.channels"))
        assertFalse(SyncPrefKeys.isThreeWayScalar("idj", "stv.manga.favorites"))
        assertFalse(SyncPrefKeys.isThreeWayScalar("idj", "stv.music.favorites"))
        assertFalse(SyncPrefKeys.isThreeWayScalar("idj", "stv.sources.adultChannels"))
        assertFalse(SyncPrefKeys.isThreeWayScalar("idj", "stv.sources.adultManga"))
        assertFalse(SyncPrefKeys.isThreeWayScalar("novel", "reader.offset.old"))
    }

    @Test
    fun portablePluginAndHomeCollectionsRemainAvailable() {
        val doc = ConfigDocExtractor.extract(archive(nativePrefs(), portable()))

        assertFalse(doc.collections.containsKey("tgChannels"))
        assertFalse(doc.collections.keys.any { it.contains("manga") })
        assertFalse(doc.collections.getValue("pluginBundles").getValue("p1").containsKey("cookies"))
        assertEquals(setOf("f1"), doc.collections.getValue("homeFolders").keys)
        assertFalse(doc.groups.getValue("homePrefs").isComplete)
        assertFalse(doc.groups.getValue("homePrefs").values.containsKey("homeFolders"))
        assertEquals("true", doc.groups.getValue("homePrefs").values["adultMaster"])
        assertFalse(doc.groups.getValue("homePrefs").values.containsKey("adultChannels"))
        assertFalse(doc.groups.getValue("homePrefs").values.containsKey("adultManga"))
        assertNull(doc.groups["android:idj"]?.values?.get("stv.sources.adultChannels"))
        assertEquals("true", doc.groups.getValue("portable").values["adStripEnabled"])
    }

    @Test
    fun localSettingsAndPluginCookiesSurviveSyncWhileRetiredFieldsAreRemoved() {
        val remote = archive(nativePrefs(), portable())
        val baseline = SyncBaseline.hash(ConfigDocExtractor.extract(remote))
        val localPortable = portable().put("adStripEnabled", false)
        val local = ConfigDocExtractor.extract(archive(nativePrefs(), localPortable))
        val merged = merger.merge(local, baseline, ConfigDocExtractor.extract(remote), NOW)

        ConfigDocWriter.apply(remote, merged)

        val written = remote.getJSONObject("portable")
        assertFalse(written.getBoolean("adStripEnabled"))
        assertRetiredFieldsRemoved(written)
        assertEquals(1, written.getJSONArray("pluginBundles").getJSONObject(0).getJSONArray("cookies").length())
        val pluginFiles = remote.getJSONObject("pluginFiles")
        assertFalse(pluginFiles.has("p1"))
        assertTrue(pluginFiles.has("big"))

        val idj = decodeNative(remote).getJSONObject("idj")
        assertFalse(idj.has("stv.cms.sites"))
        assertFalse(idj.has("gate.adult"))
        assertFalse(idj.has("stv.tg.rules"))
        assertFalse(idj.has("stv.manga.favorites"))
        assertFalse(idj.has("stv.music.favorites"))
        assertFalse(idj.has("stv.sources.adultChannels"))
        assertFalse(idj.has("stv.sources.adultManga"))
        assertFalse(written.getJSONObject("homePrefs").has("adultChannels"))
        assertFalse(written.getJSONObject("homePrefs").has("adultManga"))
        assertEquals(listOf("big"), pluginIndexIds(idj))
        assertTrue(decodeNative(remote).getJSONObject("library").has("history"))
    }

    @Test
    fun legacyPayloadAndTombstonesAreDiscardedWhenCloudIsRewritten() {
        val remote = archive(nativePrefs(), portable())
        val local = ConfigDocExtractor.extract(archive(nativePrefs(), portable()))
        val document = ConfigDocExtractor.extract(remote)

        assertNull(document.item("tgChannels", "old-channel"))
        val merged = merger.merge(local, SyncBaseline.hash(document), document, NOW)
        ConfigDocWriter.apply(remote, merged)

        assertRetiredFieldsRemoved(remote.getJSONObject("portable"))
        assertFalse(remote.getJSONObject("portable").getJSONObject("configTombstones").has("tgChannels"))
    }

    @Test
    fun interimBasePreventsStaleR1FromOverwritingNewerR2OnRetry() {
        val baseArchive = archive(nativePrefs(), portable().put("adStripEnabled", true).put("adultUnlocked", false))
        val base = SyncBaseline.hash(ConfigDocExtractor.extract(baseArchive))
        val local1 = ConfigDocExtractor.extract(archive(nativePrefs(), portable().put("adStripEnabled", true).put("adultUnlocked", true)))
        val r1Archive = archive(nativePrefs(), portable().put("adStripEnabled", false).put("adultUnlocked", false))
        val r1Doc = ConfigDocExtractor.extract(r1Archive)
        val merged1 = merger.merge(local1, base, r1Doc, NOW)
        val interimBase = SyncBaseline.hash(r1Doc.copy(tombstones = merged1.tombstones))
        val r2Archive = archive(nativePrefs(), portable().put("adStripEnabled", true).put("adultUnlocked", false))
        val merged2 = merger.merge(merged1, interimBase, ConfigDocExtractor.extract(r2Archive), NOW + 1)
        assertEquals("true", merged2.groups["portable"]?.values?.get("adultUnlocked"))
        assertEquals("true", merged2.groups["portable"]?.values?.get("adStripEnabled"))
    }

    private fun nativePrefs(): JSONObject = JSONObject()
        .put("idj", JSONObject()
            .put("stv.cms.sites", stringEntry("[]"))
            .put("stv.plugins.index", stringEntry(JSONArray().put(JSONObject().put("id", "p1")).put(JSONObject().put("id", "big")).toString()))
            .put("stv.tg.rules", stringEntry(JSONArray().put(JSONObject().put("id", "r1")).toString()))
            .put("stv.tg.filterMode", stringEntry("fold"))
            .put("stv.manga.favorites", stringEntry("[]"))
            .put("stv.manga.progress", stringEntry("[]"))
            .put("stv.music.favorites", stringEntry("[]"))
            .put("stv.sources.adultChannels", JSONObject().put("t", "b").put("v", true))
            .put("stv.sources.adultManga", JSONObject().put("t", "b").put("v", true))
            .put("gate.adult", JSONObject().put("t", "b").put("v", true))
            .put("stv.danmaku.opacity", JSONObject().put("t", "f").put("v", 0.5))
            .put("stv.onboarding.done", JSONObject().put("t", "b").put("v", true)))
        .put("library", JSONObject()
            .put("history", stringEntry("[]"))
            .put("lineChoice", stringEntry("{}")))
        .put("novel", JSONObject()
            .put("reader.time.s|u", JSONObject().put("t", "l").put("v", 1000))
            .put("reader.offset.s|u.3", JSONObject().put("t", "i").put("v", 42))
            .put("rankSource", stringEntry("x")))

    private fun portable(): JSONObject = JSONObject()
        .put("tgChannels", JSONArray().put(JSONObject().put("username", "old-channel")))
        .put("mangaFavorites", JSONArray().put(JSONObject().put("id", "old-manga")))
        .put("mangaFavMeta", JSONObject())
        .put("mangaProgress", JSONArray())
        .put("mangaProgressMeta", JSONObject())
        .put("music", JSONObject().put("favorites", JSONArray()).put("preferLXSource", true))
        .put("novelBooks", JSONArray())
        .put("novelProgress", JSONArray())
        .put("novelMeta", JSONObject())
        .put("legadoSourcesBase64", Base64Codec.encode("[]".toByteArray()))
        .put("configTombstones", JSONObject().put("tgChannels", JSONObject().put("old-channel", NOW)))
        .put("pluginBundles", JSONArray().put(JSONObject().put("id", "p1").put("enabled", true).put("bundleText", "{}")
            .put("cookies", JSONArray().put(JSONObject().put("name", "sid")))))
        .put("homePrefs", JSONObject().put("homeOrder", JSONArray().put("x")).put("homeHidden", JSONArray())
            .put("homeFolders", JSONArray().put(JSONObject().put("id", "f1").put("name", "F")))
            .put("adultMaster", true))
        .put("adStripEnabled", true)
        .put("adultUnlocked", false)

    private fun assertRetiredFieldsRemoved(portable: JSONObject) {
        for (key in listOf("tgChannels", "mangaFavorites", "mangaFavMeta", "mangaProgress", "mangaProgressMeta", "music", "novelBooks", "novelProgress", "novelMeta")) {
            assertFalse("$key must not be written to 1.0.0 archives", portable.has(key))
        }
    }

    private fun stringEntry(text: String): JSONObject = JSONObject().put("t", "s").put("v", text)

    private fun archive(native: JSONObject, portable: JSONObject): JSONObject = JSONObject()
        .put("magic", AppBackup.MAGIC_STRING)
        .put("portable", portable)
        .put("androidPrefsBase64", Base64Codec.encode(native.toString().toByteArray()))
        .put("pluginFiles", JSONObject().put("p1", JSONObject().put("bundle.idjplugin", "e30=")).put("big", JSONObject().put("bundle.idjplugin", "e30=")))

    private fun decodeNative(root: JSONObject): JSONObject = JSONObject(String(Base64Codec.decode(root.getString("androidPrefsBase64"))))

    private fun pluginIndexIds(idj: JSONObject): List<String> {
        val index = JSONArray(idj.getJSONObject("stv.plugins.index").getString("v"))
        return (0 until index.length()).map { index.getJSONObject(it).getString("id") }
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
        init { CanonicalJson.of(JSONObject().put("probe", 1)) }
    }
}
