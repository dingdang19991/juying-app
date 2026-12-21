package app.iduanju.data

import android.content.Context
import android.util.Base64
import app.iduanju.IdjApp
import app.iduanju.core.hls.HLSAdFilter
import app.iduanju.core.adult.AdultGateState
import app.iduanju.core.plugin.DomainRule
import app.iduanju.core.plugin.PluginBundle
import app.iduanju.core.plugin.PluginSubscription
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


/** 恢复已解析的归档；WebDAV 同步传入写回了合并结果的 R'。 */
internal suspend fun AppBackup.restoreImpl(ctx: Context, parsed: JSONObject): RestoreSummary {
    val app = IdjApp.instance
    // 恢复前的首页结构：收尾时比对，只有真的变了才重建首页缓存。主线程只读状态，文件摘要走 IO。
    homeRefreshGate.begin(homeFingerprint(app))
    withContext(Dispatchers.Main.immediate) { app.library.flush() }

    val pulled = ArrayList<WatchProgress>()
    val root = withContext(Dispatchers.IO) {
        val obj = parsed

        // 1. Restore Android native SharedPreferences (smart-merged!)
        val androidPrefsB64 = obj.optString("androidPrefsBase64", "")
        if (androidPrefsB64.isNotEmpty()) {
            runCatching {
                val prefsJson = JSONObject(String(unb64(androidPrefsB64), Charsets.UTF_8))
                mergeAndroidPrefs(ctx, prefsJson)
            }
        }

        // 2. Restore plugin directories (native Android bundle.idjplugin OR reconstructed from iOS manifest.json + entry.js)
        val pluginsRoot = File(ctx.filesDir, "plugins")
        val pluginFiles = obj.optJSONObject("pluginFiles")
        val reconstructedBundles = ArrayList<Triple<String, String, String>>() // id, bundleText, storageJson?
        if (pluginFiles != null) {
            val keys = pluginFiles.keys()
            while (keys.hasNext()) {
                val dirName = keys.next()
                if (!isSafeSingleName(dirName)) continue
                val filesMap = pluginFiles.optJSONObject(dirName) ?: continue
                val targetDir = File(pluginsRoot, dirName)
                targetDir.mkdirs()
                var hasBundle = false
                var manifestText: String? = null
                val jsFiles = HashMap<String, String>()
                val fKeys = filesMap.keys()
                while (fKeys.hasNext()) {
                    val fileName = fKeys.next()
                    if (!isSafeSingleName(fileName)) continue
                    val bytes = runCatching { unb64(filesMap.optString(fileName)) }.getOrNull() ?: continue
                    writeAtomic(File(targetDir, fileName), bytes)
                    if (fileName == "bundle.idjplugin") hasBundle = true
                    else if (fileName == "manifest.json") manifestText = String(bytes, Charsets.UTF_8)
                    else if (fileName.endsWith(".js")) jsFiles[fileName] = String(bytes, Charsets.UTF_8)
                }
                // Cross-platform bridge: if archive came from iOS (manifest.json + entry.js), synthesize bundle.idjplugin!
                if (!hasBundle && manifestText != null) {
                    val mObj = runCatching { JSONObject(manifestText) }.getOrNull()
                    val entry = mObj?.optString("entry").orEmpty()
                    val js = jsFiles[entry] ?: jsFiles.values.firstOrNull()
                    if (js != null) {
                        runCatching {
                            val bundled = PluginSubscription.bundleFromManifest(manifestText, js)
                            writeAtomic(File(targetDir, "bundle.idjplugin"), bundled.toByteArray(Charsets.UTF_8))
                            reconstructedBundles += Triple(mObj?.optString("id").orEmpty().ifEmpty { dirName }, bundled, "")
                        }
                    }
                }
            }
        }

        // 3. Legacy tvboxFiles are silently ignored for backward compatibility with older archives.

        // 6. Install any reconstructed or portable plugin bundles onto disk + index
        val portable = obj.optJSONObject("portable")
        val portableBundles = portable?.optJSONArray("pluginBundles")
        if (portableBundles != null) {
            for (i in 0 until portableBundles.length()) {
                val bObj = portableBundles.optJSONObject(i) ?: continue
                val bundleText = bObj.optString("bundleText")
                if (bundleText.isBlank()) continue
                val id = bObj.optString("id")
                val enabled = bObj.optBoolean("enabled", true)
                val origin = bObj.optString("origin", "同步")
                val storageJson = bObj.optString("storageJson", "")
                runCatching {
                    val parsed = PluginBundle.parse(bundleText)
                    val pid = id.ifEmpty { parsed.manifest.id }
                    val dir = File(pluginsRoot, pid).apply { mkdirs() }
                    writeAtomic(File(dir, "bundle.idjplugin"), bundleText.toByteArray(Charsets.UTF_8))
                    if (storageJson.isNotEmpty()) {
                        writeAtomic(File(dir, "storage.json"), storageJson.toByteArray(Charsets.UTF_8))
                    }
                    bObj.optJSONArray("cookies")?.takeIf { it.length() > 0 }?.let { incCookies ->
                        mergePluginCookiesFile(File(dir, "cookies.json"), incCookies)
                    }
                    val incExtraDomains = bObj.optJSONArray("extraDomains")?.let { arr ->
                        (0 until arr.length()).mapNotNull { idx ->
                            DomainRule.parse(arr.optString(idx))?.text
                        }.distinct()
                    }
                    upsertPluginIndex(ctx, parsed, enabled, origin, incExtraDomains)
                }
            }
        }
        for ((_, bundleText, _) in reconstructedBundles) {
            runCatching {
                val parsed = PluginBundle.parse(bundleText)
                upsertPluginIndex(ctx, parsed, true, "同步", null)
            }
        }

        obj
    }

    // 7. Reload all live stores on Main thread and merge portable payload (handles iOS -> Android & Android -> Android sync!).
    withContext(Dispatchers.Main.immediate) {
        app.plugins.reloadFromDisk()
        app.pluginAccounts.reloadFromPrefs()
        app.library.reloadFromPrefs()
        app.settings.reloadFromPrefs()
        app.contentFilter.reloadFromPrefs()
        root.optJSONObject("portable")?.let { pulled.addAll(mergePortable(ctx, app, it)) }
    }
    // 首页结构没变就什么都不清：否则榜单被清空、而首页的加载副作用不会重跑，会一直卡在加载态。
    applyHomeRestore(app)

    return withContext(Dispatchers.Main.immediate) {
        RestoreSummary(
            plugins = app.plugins.plugins.size,
            favorites = app.library.favorites.size,
            history = app.library.history.size,
            pulled = pulled.toList(),
        )
    }
}

/** 首页结构指纹：状态快照在主线程读，插件脚本摘要交给 IO 线程，主线程不做文件 I/O。 */
private suspend fun AppBackup.homeFingerprint(app: IdjApp): HomeFingerprint =
    withContext(Dispatchers.Main.immediate) { HomeStateSnapshot.of(app) }.toFingerprint(app.filesDir)

/** 恢复收尾：首页结构真的变了才重建缓存并通知首页重载；没有实际变更时首页完全不动。 */
private suspend fun AppBackup.applyHomeRestore(app: IdjApp) {
    homeRefreshGate.applyRestore(homeFingerprint(app)) {
        withContext(Dispatchers.Main.immediate) { resetHomeCaches() }
    }
}

/** 一起清掉依赖首页结构的派生缓存（榜单、插件首页分类、搜索热词、剧星榜），最后推进修订号让首页重载。 */
private fun AppBackup.resetHomeCaches() {
    BoardCache.clearAll()
    PluginEditorialCache.categories.clear()
    PluginEditorialCache.selectedTab.clear()
    clearSearchHotCache()
    invalidateActorRanking()
    HomeCacheRevision.bump()
}

private fun AppBackup.mergePluginCookiesFile(file: File, incArr: JSONArray) {
    val byKey = LinkedHashMap<String, JSONObject>()
    val now = System.currentTimeMillis()
    fun absorb(arr: JSONArray) {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").trim()
            val domain = o.optString("domain").trim().lowercase()
            if (name.isEmpty() || domain.isEmpty()) continue
            val exp = o.optLong("expiresMs", o.optLong("expiresAt", now + 30L * 24 * 3600_000L))
            if (exp in 1..now) continue
            val path = o.optString("path", "/").ifBlank { "/" }
            val normalized = JSONObject()
                .put("name", name)
                .put("value", o.optString("value"))
                .put("domain", domain)
                .put("path", path)
                .put("secure", o.optBoolean("secure", false))
                .put("httpOnly", o.optBoolean("httpOnly", false))
                .put("hostOnly", o.optBoolean("hostOnly", false))
                .put("expiresMs", if (exp <= 0L) (now + 30L * 24 * 3600_000L) else exp)
            byKey["$domain|$path|$name"] = normalized
        }
    }
    if (file.isFile) {
        runCatching { absorb(JSONArray(file.readText())) }
    }
    absorb(incArr)
    if (byKey.isNotEmpty()) {
        val out = JSONArray()
        byKey.values.forEach { out.put(it) }
        writeAtomic(file, out.toString().toByteArray(Charsets.UTF_8))
    }
}

private fun AppBackup.upsertPluginIndex(
    ctx: Context,
    bundle: PluginBundle,
    enabled: Boolean,
    origin: String,
    incomingExtraDomains: List<String>? = null,
) {
    val sp = ctx.getSharedPreferences("idj", Context.MODE_PRIVATE)
    val arr = runCatching { JSONArray(sp.getString(PluginStore.KEY, "[]")) }.getOrDefault(JSONArray())
    val list = ArrayList<PluginStore.Installed>()
    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { list += PluginStore.Installed.of(it) }
    val m = bundle.manifest
    val idx = list.indexOfFirst { it.id == m.id }
    val prevExtra = if (idx >= 0) list[idx].extraDomains else emptyList()
    val mergedExtra = incomingExtraDomains ?: prevExtra
    val rec = PluginStore.Installed(m.id, m.name, m.typeRaw, m.adult, m.version, enabled, origin, mergedExtra)
    if (idx >= 0) list[idx] = rec else list += rec
    sp.edit().putString(PluginStore.KEY, JSONArray(list.map { it.toJSON() }).toString()).commit()
}

/** 合并便携数据；返回这次从云端真正拉下来的进度（合并后仍在资料库里的远端更新记录）。 */
private fun AppBackup.mergePortable(ctx: Context, app: IdjApp, portable: JSONObject): List<WatchProgress> {
    // Watch progress + LWW deletion tombstones
    val progList = ArrayList<WatchProgress>()
    portable.optJSONArray("progress")?.let { arr ->
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sid = LibraryStore.normalizePortableSid(o.optString("sid"))
            if (sid.isEmpty()) continue
            progList += WatchProgress(
                seriesId = sid,
                title = o.optString("title"),
                cover = o.optString("cover"),
                episodeIndex = o.optInt("epIndex", 0),
                episodeNumber = o.optInt("ep", 1),
                seconds = o.optDouble("sec", 0.0),
                duration = o.optDouble("dur", 0.0),
                updatedAt = o.optLong("updatedAtMs", System.currentTimeMillis()),
                episodeTitle = o.optString("epTitle"),
                episodeGroup = o.optString("epGroup"),
            )
        }
    }
    val progMeta = WatchHistoryMeta.fromJSON(portable.optJSONObject("progressMeta"))

    // Favorites + LWW deletion tombstones
    val favList = ArrayList<Triple<String, Pair<String, String>, Long>>()
    portable.optJSONArray("favorites")?.let { arr ->
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sid = LibraryStore.normalizePortableSid(o.optString("sid"))
            if (sid.isEmpty()) continue
            favList += Triple(sid, o.optString("title") to o.optString("cover"), o.optLong("updatedAtMs", System.currentTimeMillis()))
        }
    }
    val favMeta = FavoritesMeta.fromJSON(portable.optJSONObject("favoritesMeta"))

    // Search history + tombstones
    val searchList = ArrayList<String>()
    portable.optJSONArray("searchHistory")?.let { arr ->
        for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { searchList += it }
    }
    val searchMeta = SearchHistoryMeta.fromJSON(portable.optJSONObject("searchHistoryMeta"))
    val localBefore = app.library.history.associate { it.seriesId to it.updatedAt }
    val pulledIds = progList.filter { r -> r.updatedAt > (localBefore[r.seriesId] ?: Long.MIN_VALUE) }.map { it.seriesId }.toHashSet()
    if (progList.isNotEmpty() || progMeta.clearedAt > 0L || progMeta.deleted.isNotEmpty() ||
        favList.isNotEmpty() || favMeta.clearedAt > 0L || favMeta.deleted.isNotEmpty() ||
        searchList.isNotEmpty() || searchMeta.clearedAt > 0L || searchMeta.deleted.isNotEmpty()
    ) {
        app.library.mergePortable(progList, favList, searchList, searchMeta, progMeta, favMeta)
    }
    val pulled = app.library.history.filter { it.seriesId in pulledIds }

    // Legacy portable.cmsSites is silently ignored.

    // Plugin subscriptions
    portable.optJSONArray("pluginSubscriptions")?.let { arr ->
        val curUrls = app.plugins.subscriptions.map { it.url }.toHashSet()
        var changed = false
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            runCatching { PluginSubscription.fromJSON(o) }.getOrNull()?.let { sub ->
                if (sub.url.isNotEmpty() && curUrls.add(sub.url)) {
                    app.plugins.subscriptions.add(sub)
                    changed = true
                }
            }
        }
        if (changed) {
            app.getSharedPreferences("idj", Context.MODE_PRIVATE).edit()
                .putString(PluginStore.SUBS, JSONArray(app.plugins.subscriptions.map { it.toJSON() }).toString()).apply()
        }
    }

    // Hongguo web account login state + cookies
    portable.optJSONObject("hongguoAccount")?.let { hgObj ->
        app.hgWebAccount.applyPortableAuthJson(hgObj)
    }

    // Generic plugin account profiles
    portable.optJSONObject("pluginAccounts")?.let { acctObj ->
        app.pluginAccounts.mergePortableProfiles(acctObj)
    }

    // Home ordering, folded sources & feature tab switches
    portable.optJSONObject("homePrefs")?.let { hp ->
        val st = app.settings
        val hasAdultGate = hp.has("adultChannels") || hp.has("adultManga") || hp.has("adultMaster")
        if (hasAdultGate || portable.has("adultUnlocked")) {
            app.settings.setAdultGate(AdultGateState.fromBackup(
                homePrefsAdultChannels = hp.optBoolean("adultChannels").takeIf { hp.has("adultChannels") },
                homePrefsAdultManga = hp.optBoolean("adultManga").takeIf { hp.has("adultManga") },
                homePrefsAdultMaster = hp.optBoolean("adultMaster").takeIf { hp.has("adultMaster") },
                adultUnlocked = portable.optBoolean("adultUnlocked").takeIf { portable.has("adultUnlocked") },
            ))
        }
        // 排序、隐藏、文件夹、别名、置顶直接赋值：WebDAV 同步时这里已是三方合并结果，本机改动不会被覆盖
        hp.optJSONArray("homeOrder")?.let { arr ->
            val incOrder = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            st.resetHomeOrder()
            if (incOrder.isNotEmpty()) st.updateHomeOrder(incOrder.distinct())
        }
        hp.optJSONArray("homeHidden")?.let { arr ->
            val incHidden = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank)?.let(SettingsStore::normalizeHomeKey) }
            st.clearHomeHidden()
            st.setHomeHiddenBatch(incHidden, true)
        }
        hp.optJSONArray("homeFolders")?.let { arr ->
            val incFolders = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    val name = o.optString("name").trim()
                    val keys = o.optJSONArray("sourceKeys")?.let { ka ->
                        (0 until ka.length()).mapNotNull { ka.optString(it).takeIf(String::isNotBlank)?.let(SettingsStore::normalizeHomeKey) }
                    }.orEmpty()
                    if (id.isNotEmpty() && name.isNotEmpty() && keys.isNotEmpty()) {
                        add(HomeFolder(
                            id = id,
                            name = name,
                            icon = o.optString("icon", "folder").ifBlank { "folder" },
                            sourceKeys = keys,
                            lastActiveKey = o.optString("lastActiveKey").takeIf(String::isNotBlank)?.let(SettingsStore::normalizeHomeKey),
                            locked = o.optBoolean("locked", false),
                        ))
                    }
                }
            }
            st.replaceFoldersFromSync(incFolders)
        }
        hp.optJSONObject("homeAliases")?.let { obj ->
            val map = LinkedHashMap<String, String>()
            val iter = obj.keys()
            while (iter.hasNext()) {
                val k = iter.next()
                val v = obj.optString(k).trim()
                if (k.isNotBlank() && v.isNotBlank()) map[k] = v
            }
            val keep = map.keys.map(SettingsStore::normalizeHomeKey).toSet()
            st.homeAliases.keys.filterNot { it in keep }.forEach { st.setSourceAlias(it, null) }
            st.setHomeAliasesBulk(map)
        }
        hp.optJSONArray("pinnedSearchSources")?.let { arr ->
            val list = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            st.setPinnedSearchSourcesBulk(list)
        }
        hp.optJSONArray("bottomTabOrder")?.let { arr ->
            val incOrder = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            st.replaceBottomTabOrderFromSync(incOrder)
        }
        hp.optJSONObject("bottomTabLabels")?.let { obj ->
            val map = LinkedHashMap<String, String>()
            val iter = obj.keys()
            while (iter.hasNext()) {
                val k = iter.next()
                val v = obj.optString(k).trim()
                if (k.isNotBlank() && v.isNotBlank()) map[k] = v
            }
            st.replaceBottomTabLabelsFromSync(map)
        }
    }
    if (!portable.has("homePrefs") && portable.has("adultUnlocked")) {
        app.settings.setAdultGate(
            AdultGateState.fromBackup(null, null, null, portable.optBoolean("adultUnlocked")),
        )
    }

    // Content filter word lists (LWW)
    portable.optJSONObject("contentFilter")?.let { cfObj ->
        val ts = cfObj.optLong("updatedAtMs", 0L)
        if (ts > 0L) {
            fun arrToList(k: String): List<String> {
                val a = cfObj.optJSONArray(k) ?: return emptyList()
                return (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }
            }
            app.contentFilter.mergeFromSync(arrToList("cjk"), arrToList("latin"), arrToList("nonConsent"), ts)
        }
    }

    if (portable.has("adStripEnabled")) {
        val ad = portable.optBoolean("adStripEnabled", false)
        app.settings.adStripEnabled = ad
        HLSAdFilter.enabled = ad
    }
    return pulled
}

private fun AppBackup.mergeAndroidPrefs(ctx: Context, allPrefs: JSONObject) {
    for (name in BACKUP_PREFS) {
        val incoming = allPrefs.optJSONObject(name) ?: continue
        val sp = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
        val ed = sp.edit()
        val keys = incoming.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (!shouldBackupPrefKey(name, k)) continue
            val entry = incoming.optJSONObject(k) ?: continue
            val type = entry.optString("t")
            when {
                name == "library" && (k == "history" || k == "historyMeta" || k == "fav" || k == "favMeta" || k == "search" || k == "searchMeta") -> {
                    // Handled atomically after the key loop so collections and their LWW tombstones always merge together.
                }
                name == "idj" && k in setOf("stv.contentFilter.cjk", "stv.contentFilter.latin", "stv.contentFilter.nonConsent", "stv.contentFilter.updatedAt") -> {
                    // Handled atomically after the key loop.
                }
                name == "idj" && k == PluginStore.KEY && type == "s" -> {
                    val merged = mergeJsonArrayByKey(entry.optString("v", "[]"), sp.getString(k, "[]") ?: "[]", "id")
                    ed.putString(k, merged)
                }
                name == "idj" && k == PluginStore.SUBS && type == "s" -> {
                    val merged = mergeJsonArrayByKey(entry.optString("v", "[]"), sp.getString(k, "[]") ?: "[]", "url")
                    ed.putString(k, merged)
                }
                else -> when (type) {
                    "b" -> ed.putBoolean(k, entry.optBoolean("v"))
                    "i" -> ed.putInt(k, entry.optInt("v"))
                    "l" -> ed.putLong(k, entry.optLong("v"))
                    "f" -> ed.putFloat(k, entry.optDouble("v").toFloat())
                    "s" -> ed.putString(k, entry.optString("v"))
                    "ss" -> {
                        val a = entry.optJSONArray("v")
                        if (a != null) {
                            val s = LinkedHashSet<String>()
                            for (i in 0 until a.length()) s += a.optString(i)
                            ed.putStringSet(k, s)
                        }
                    }
                }
            }
        }
        if (name == "library") {
            if (incoming.has("history") || incoming.has("historyMeta")) {
                val localList = parseHistoryJson(sp.getString("history", "[]") ?: "[]")
                val localMeta = WatchHistoryMeta.fromJSON(sp.getString("historyMeta", null))
                val incList = parseHistoryJson(incoming.optJSONObject("history")?.optString("v", "[]") ?: "[]")
                val incMeta = WatchHistoryMeta.fromJSON(incoming.optJSONObject("historyMeta")?.optString("v", null))
                val (merged, mergedMeta) = LibraryStore.mergeWatchHistoryState(localList, localMeta, incList, incMeta)
                val outArr = JSONArray()
                merged.forEach {
                    outArr.put(JSONObject().put("sid", it.seriesId).put("title", it.title).put("cover", it.cover).put("idx", it.episodeIndex)
                        .put("ep", it.episodeNumber).put("sec", it.seconds).put("dur", it.duration).put("at", it.updatedAt).put("epTitle", it.episodeTitle).put("epGroup", it.episodeGroup))
                }
                ed.putString("history", outArr.toString())
                ed.putString("historyMeta", mergedMeta.toJSON().toString())
            }
            if (incoming.has("fav") || incoming.has("favMeta")) {
                val localMap = parseFavJson(sp.getString("fav", "{}") ?: "{}")
                val localMeta = FavoritesMeta.fromJSON(sp.getString("favMeta", null))
                val incMap = parseFavJson(incoming.optJSONObject("fav")?.optString("v", "{}") ?: "{}")
                val incMeta = FavoritesMeta.fromJSON(incoming.optJSONObject("favMeta")?.optString("v", null))
                val (merged, mergedMeta) = LibraryStore.mergeFavoritesState(localMap, localMeta, incMap, incMeta)
                val outObj = JSONObject()
                merged.forEach { (k, v) -> outObj.put(k, JSONObject().put("title", v.first).put("cover", v.second).put("at", v.third)) }
                ed.putString("fav", outObj.toString())
                ed.putString("favMeta", mergedMeta.toJSON().toString())
            }
            if (incoming.has("search") || incoming.has("searchMeta")) {
                val localItems = parseStringArrayJson(sp.getString("search", "[]") ?: "[]")
                val localMeta = SearchHistoryMeta.fromJSON(sp.getString("searchMeta", null))
                val incItems = parseStringArrayJson(incoming.optJSONObject("search")?.optString("v", "[]") ?: "[]")
                val incMeta = SearchHistoryMeta.fromJSON(incoming.optJSONObject("searchMeta")?.optString("v", null))
                val (mergedItems, mergedMeta) = LibraryStore.mergeSearchHistoryState(
                    localItems = localItems,
                    localMeta = localMeta,
                    incomingItems = incItems,
                    incomingMeta = incMeta,
                    limit = LibraryStore.SEARCH_HISTORY_LIMIT,
                )
                ed.putString("search", JSONArray(mergedItems).toString())
                ed.putString("searchMeta", mergedMeta.toJSON().toString())
            }
        }
        if (name == "idj") {
            if (incoming.has("stv.contentFilter.cjk") || incoming.has("stv.contentFilter.latin") || incoming.has("stv.contentFilter.nonConsent")) {
                val curTs = sp.getLong("stv.contentFilter.updatedAt", 0L)
                val incTs = incoming.optJSONObject("stv.contentFilter.updatedAt")?.optLong("v", 0L) ?: 0L
                if (incTs >= curTs) {
                    for (ck in listOf("stv.contentFilter.cjk", "stv.contentFilter.latin", "stv.contentFilter.nonConsent")) {
                        incoming.optJSONObject(ck)?.optString("v")?.let { ed.putString(ck, it) }
                    }
                    if (incTs > 0L) ed.putLong("stv.contentFilter.updatedAt", incTs)
                }
            }
        }

    }
}

private fun AppBackup.parseHistoryJson(raw: String): List<WatchProgress> {
    val out = ArrayList<WatchProgress>()
    runCatching {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sid = LibraryStore.normalizePortableSid(o.optString("sid"))
            if (sid.isEmpty()) continue
            out += WatchProgress(
                seriesId = sid,
                title = o.optString("title"),
                cover = o.optString("cover"),
                episodeIndex = o.optInt("idx", 0),
                episodeNumber = o.optInt("ep", 1),
                seconds = o.optDouble("sec", 0.0),
                duration = o.optDouble("dur", 0.0),
                updatedAt = o.optLong("at", 0L),
                episodeTitle = o.optString("epTitle"),
                episodeGroup = o.optString("epGroup"),
            )
        }
    }
    return out
}

private fun AppBackup.parseFavJson(raw: String): Map<String, Triple<String, String, Long>> {
    val out = LinkedHashMap<String, Triple<String, String, Long>>()
    runCatching {
        val obj = JSONObject(raw)
        obj.keys().forEach { rawK ->
            val v = obj.optJSONObject(rawK) ?: return@forEach
            val k = LibraryStore.normalizePortableSid(rawK)
            out[k] = Triple(v.optString("title"), v.optString("cover"), v.optLong("at", 0L))
        }
    }
    return out
}

private fun AppBackup.parseStringArrayJson(raw: String): List<String> {
    val out = ArrayList<String>()
    runCatching {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { out += it }
    }
    return out
}

private fun AppBackup.mergeHistoryJson(curRaw: String, incRaw: String): String {
    val bySid = LinkedHashMap<String, JSONObject>()
    fun read(raw: String) {
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val sid = o.optString("sid")
                if (sid.isEmpty()) continue
                val prev = bySid[sid]
                if (prev == null || o.optLong("at") >= prev.optLong("at")) bySid[sid] = o
            }
        }
    }
    read(curRaw); read(incRaw)
    val sorted = bySid.values.sortedByDescending { it.optLong("at") }.take(200)
    return JSONArray(sorted).toString()
}

private fun AppBackup.mergeFavJson(curRaw: String, incRaw: String): String {
    val out = runCatching { JSONObject(curRaw) }.getOrDefault(JSONObject())
    runCatching {
        val inc = JSONObject(incRaw)
        val keys = inc.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = inc.optJSONObject(k) ?: continue
            val prev = out.optJSONObject(k)
            if (prev == null || v.optLong("at") >= prev.optLong("at")) out.put(k, v)
        }
    }
    return out.toString()
}

private fun AppBackup.mergeStringArrayJson(primary: String, secondary: String, limit: Int): String {
    val seen = LinkedHashSet<String>()
    for (raw in listOf(primary, secondary)) {
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val s = arr.optString(i)
                if (s.isNotBlank() && seen.size < limit) seen += s
            }
        }
    }
    return JSONArray(seen.toList()).toString()
}

private fun AppBackup.mergeJsonArrayByKey(primary: String, secondary: String, idKey: String): String {
    val seen = HashSet<String>()
    val out = JSONArray()
    for (raw in listOf(primary, secondary)) {
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString(idKey)
                if (id.isNotEmpty() && seen.add(id)) out.put(o)
            }
        }
    }
    return out.toString()
}

