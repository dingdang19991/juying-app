package app.iduanju.data

import android.content.Context
import android.util.Base64
import app.iduanju.IdjApp
import app.iduanju.core.hls.HLSAdFilter
import app.iduanju.core.plugin.DomainRule
import app.iduanju.core.plugin.PluginBundle
import app.iduanju.core.plugin.PluginSubscription
import app.iduanju.core.sync.SyncV2Archive
import app.iduanju.plugin.PluginStore
import app.iduanju.ui.home.BoardCache
import app.iduanju.ui.home.HomeCacheRevision
import app.iduanju.ui.home.HomeFingerprint
import app.iduanju.ui.home.HomeStateSnapshot
import app.iduanju.ui.home.PluginEditorialCache
import app.iduanju.ui.home.applyRestore
import app.iduanju.ui.home.homeRefreshGate
import app.iduanju.ui.home.toFingerprint
import app.iduanju.ui.profile.invalidateActorRanking
import app.iduanju.ui.search.clearSearchHotCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.Inflater
import app.iduanju.data.AppBackup.BackupException
import app.iduanju.data.AppBackup.RemoteCarryover
import app.iduanju.data.AppBackup.RestoreSummary


/** 未压缩的归档 JSON；WebDAV 同步在上传前还要往里写删除记录（portable.configTombstones）。 */
internal suspend fun AppBackup.createBackupJsonImpl(
    ctx: Context,
    preserving: RemoteCarryover? = null,
    excludeSyncV2LargeFiles: Boolean = false,
    forDocOnly: Boolean = false,
): JSONObject {
    val app = IdjApp.instance
    withContext(Dispatchers.Main.immediate) { app.library.flush() }

    val portable = withContext(Dispatchers.Main.immediate) { buildPortable(ctx, app) }
    val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "1.6"

    return withContext(Dispatchers.IO) {
        val root = JSONObject()
        root.put("magic", MAGIC_STRING)
        root.put("version", 1)
        // Swift JSONDecoder default Date decoding expects seconds since 2001-01-01 (Apple reference date).
        root.put("createdAt", System.currentTimeMillis() / 1000.0 - 978307200.0)
        root.put("appVersion", ver)
        root.put("portable", portable)
        preserving?.defaultsPlistBase64?.takeIf { it.isNotEmpty() }?.let { root.put("defaultsPlistBase64", it) }
        preserving?.pluginsIndexBase64?.takeIf { it.isNotEmpty() }?.let { root.put("pluginsIndexBase64", it) }

        // 1. Android SharedPreferences lossless snapshot (strictly excluding WebDAV & Hongguo web credentials).
        val prefsObj = exportAndroidPrefs(ctx)
        root.put("androidPrefsBase64", b64(prefsObj.toString().toByteArray(Charsets.UTF_8)))

        // 2. Installed plugin files (bundle.idjplugin, storage.json, plus peer unpacked files for cross-platform stability)
        val pluginFiles = JSONObject()
        if (!forDocOnly) {
            val pluginsRoot = File(ctx.filesDir, "plugins")
            pluginsRoot.listFiles()?.filter { it.isDirectory && isSafeSingleName(it.name) }?.sortedBy { it.name }?.forEach { dir ->
                val filesMap = JSONObject()
                preserving?.extraPluginFiles?.get(dir.name)?.entries?.sortedBy { it.key }?.forEach { (k, v) ->
                    if (isSafeSingleName(k) && k != "plugin.log") filesMap.put(k, v)
                }
                dir.listFiles()?.filter { it.isFile && it.name != "plugin.log" && isSafeSingleName(it.name) && it.length() <= (4 shl 20) }?.sortedBy { it.name }?.forEach { f ->
                    runCatching { filesMap.put(f.name, b64(f.readBytes())) }
                }
                if (filesMap.length() > 0) pluginFiles.put(dir.name, filesMap)
            }
        }
        root.put("pluginFiles", pluginFiles)

        // 3. Legacy tvboxFiles placeholder (kept empty for Sync v2 & cross-platform backup wire compatibility)
        root.put("tvboxFiles", JSONObject())

        root
    }
}

private fun AppBackup.buildPortable(ctx: Context, app: IdjApp): JSONObject {
    val out = JSONObject()

    // Progress + LWW deletion tombstones
    val progArr = JSONArray()
    app.library.history.forEach { p ->
        progArr.put(JSONObject()
            .put("sid", LibraryStore.normalizePortableSid(p.seriesId))
            .put("title", p.title)
            .put("cover", p.cover)
            .put("epIndex", p.episodeIndex)
            .put("ep", p.episodeNumber)
            .put("sec", p.seconds)
            .put("dur", p.duration)
            .put("updatedAtMs", p.updatedAt)
            .put("epTitle", p.episodeTitle)
            .put("epGroup", p.episodeGroup))
    }
    out.put("progress", progArr)
    out.put("progressMeta", app.library.watchHistoryMeta().toJSON())

    // Favorites + LWW deletion tombstones
    val favArr = JSONArray()
    app.library.favorites.forEach { (sid, v) ->
        favArr.put(JSONObject()
            .put("sid", LibraryStore.normalizePortableSid(sid))
            .put("title", v.first)
            .put("cover", v.second)
            .put("updatedAtMs", v.third))
    }
    out.put("favorites", favArr)
    out.put("favoritesMeta", app.library.favoritesMeta().toJSON())

    // Search history + LWW deletion tombstones
    out.put("searchHistory", JSONArray(app.library.searchHistory.toList()))
    out.put("searchHistoryMeta", app.library.searchHistoryMeta().toJSON())

    // Plugin subscriptions
    out.put("pluginSubscriptions", JSONArray(app.plugins.subscriptions.map { it.toJSON() }))

    // Portable plugin bundles (so iOS & Android can both install plugins seamlessly!)
    val pluginsRoot = File(ctx.filesDir, "plugins")
    val bundles = JSONArray()
    app.plugins.plugins.forEach { p ->
        val bundleFile = File(pluginsRoot, "${p.id}/bundle.idjplugin")
        val text = bundleFile.takeIf { it.isFile && it.length() <= (2 shl 20) }?.let { runCatching { it.readText() }.getOrNull() }
        if (!text.isNullOrBlank()) {
            val storageFile = File(pluginsRoot, "${p.id}/storage.json")
            val storage = storageFile.takeIf { it.isFile && it.length() <= (512 shl 10) }?.let { runCatching { it.readText() }.getOrNull() }
            val cookiesFile = File(pluginsRoot, "${p.id}/cookies.json")
            val cookiesArr = cookiesFile.takeIf { it.isFile && it.length() <= (512 shl 10) }?.let { f ->
                runCatching { JSONArray(f.readText()) }.getOrNull()
            }
            bundles.put(JSONObject()
                .put("id", p.id)
                .put("enabled", p.enabled)
                .put("origin", p.origin)
                .put("bundleText", text)
                .put("extraDomains", JSONArray(p.extraDomains))
                .apply {
                    if (storage != null) put("storageJson", storage)
                    if (cookiesArr != null && cookiesArr.length() > 0) put("cookies", cookiesArr)
                })
        }
    }
    out.put("pluginBundles", bundles)

    // Hongguo Web Account login state + cookies
    app.hgWebAccount.exportPortableAuthJson()?.let { out.put("hongguoAccount", it) }

    // Content filter word lists
    if (app.contentFilter.updatedAtMs > 0L) {
        out.put(
            "contentFilter",
            JSONObject()
                .put("cjk", JSONArray(app.contentFilter.cjk))
                .put("latin", JSONArray(app.contentFilter.latin))
                .put("nonConsent", JSONArray(app.contentFilter.nonConsent))
                .put("updatedAtMs", app.contentFilter.updatedAtMs),
        )
    }

    // Generic plugin login account profiles
    if (app.pluginAccounts.profiles.isNotEmpty()) {
        val accts = JSONObject()
        app.pluginAccounts.profiles.forEach { (pid, prof) ->
            accts.put(pid, JSONObject()
                .put("id", prof.id)
                .put("nickname", prof.nickname)
                .put("avatarURL", prof.avatarUrl)
                .put("subtitle", prof.subtitle))
        }
        out.put("pluginAccounts", accts)
    }

    // Home ordering, folded sources & feature tab switches
    val st = app.settings
    // 排序、隐藏、别名、置顶为空时也导出空值：三方合并要靠它区分「全部取消」和「对端没导出」
    out.put("homePrefs", JSONObject().apply {
        put("homeOrder", JSONArray(st.homeOrder))
        put("homeHidden", JSONArray(st.homeHidden.sorted()))
        if (st.homeFolders.isNotEmpty()) {
            val fArr = JSONArray()
            for (f in st.homeFolders) {
                fArr.put(JSONObject()
                    .put("id", f.id)
                    .put("name", f.name)
                    .put("icon", f.icon)
                    .put("sourceKeys", JSONArray(f.sourceKeys))
                    .put("lastActiveKey", f.lastActiveKey ?: "")
                    .put("locked", f.locked))
            }
            put("homeFolders", fArr)
        }
        val aObj = JSONObject()
        st.homeAliases.forEach { (k, v) -> aObj.put(k, v) }
        put("homeAliases", aObj)
        put("pinnedSearchSources", JSONArray(st.pinnedSearchSources))
        put("bottomTabOrder", JSONArray(st.bottomTabOrder))
        val btlObj = JSONObject()
        st.bottomTabLabels.forEach { (k, v) -> btlObj.put(k, v) }
        put("bottomTabLabels", btlObj)
        put("adultMaster", st.adultUnlocked)
    })

    out.put("adultUnlocked", app.settings.adultHuangguo)
    out.put("adStripEnabled", app.settings.adStripEnabled)
    return out
}


internal fun AppBackup.shouldBackupPrefKey(prefName: String, key: String): Boolean {
    if (prefName in setOf("novel", "stv_music_fx_v1", "idj_music_lx", "musicfree")) return false
    if (prefName == "idj" && key.startsWith("stv.music.")) return false
    if (prefName == "idj" && (key.startsWith("stv.tg.") || key.startsWith("stv.manga."))) return false
    if (prefName == "idj" && key in setOf("stv.sources.adultChannels", "stv.sources.adultManga")) return false
    // WebDAV credentials never leave device; Hongguo auth syncs cleanly via `portable.hongguoAccount`.
    if (key.startsWith("stv.hg.web.") || key.startsWith("hg.web.") || key.startsWith("stv.webdav.") || key.startsWith("webdav.")) return false
    // 设备 ID、引导页、更新检查、缓存等只属于本机，不导出也不导入
    if (SyncPrefKeys.isDeviceLocal(prefName, key)) return false
    return true
}

internal fun AppBackup.exportAndroidPrefs(ctx: Context): JSONObject {
    val out = JSONObject()
    for (name in BACKUP_PREFS) {
        val sp = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
        val entries = JSONObject()
        val all = sp.all
        for (k in all.keys.sorted()) {
            val v = all[k]
            if (!shouldBackupPrefKey(name, k) || v == null) continue
            val entry = JSONObject()
            when (v) {
                is Boolean -> entry.put("t", "b").put("v", v)
                is Int -> entry.put("t", "i").put("v", v)
                is Long -> entry.put("t", "l").put("v", v)
                is Float -> entry.put("t", "f").put("v", v.toDouble())
                is String -> entry.put("t", "s").put("v", v)
                is Set<*> -> entry.put("t", "ss").put("v", JSONArray(v.filterIsInstance<String>().sorted()))
                else -> continue
            }
            entries.put(k, entry)
        }
        if (entries.length() > 0) out.put(name, entries)
    }
    return out
}

