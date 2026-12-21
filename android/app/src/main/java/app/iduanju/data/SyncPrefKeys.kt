package app.iduanju.data

import app.iduanju.plugin.PluginStore

/**
 * 原生设置（归档里的 `androidPrefsBase64`）中各键在 WebDAV 同步里的归属：
 * - 设备本地键：只属于本机，不导出也不导入；
 * - 时间戳键：已按时间戳和删除记录合并（播放进度、收藏、音乐、内容过滤、小说进度），不走三方合并；
 * - portable 承载的键：同一份配置在 portable 段或集合里有权威副本，同步恢复时跳过原生段里的这份；
 * - 其余键按分组 `android:<prefs 文件>` 做三方合并（完整快照）。
 */
internal object SyncPrefKeys {
    const val PREFS_IDJ = "idj"
    private const val PREFS_LIBRARY = "library"
    private val retiredPrefs = setOf("novel", "stv_music_fx_v1", "idj_music_lx", "musicfree", "idj_musicfree")
    private val retiredMusicKeys = setOf(
        "stv.music.favorites", "stv.music.recents", "stv.music.playlists", "stv.music.cloudPlaylists",
        "stv.music.sources", "stv.music.nas", "stv.music.settings", "stv.music.syncMeta",
    )
    private val retiredFeatureKeys = setOf(
        "stv.tg.channels", "stv.tg.rules", "stv.tg.filterMode", "stv.tg.heuristics", "stv.tg.baseUrl",
        "stv.manga.favorites", "stv.manga.favMeta", "stv.manga.progress", "stv.manga.progressMeta",
        "stv.sources.adultChannels", "stv.sources.adultManga",
    )

    /** 设备 ID、引导页、更新检查、缓存与本机网络探测结果、页面选中记忆。 */
    private val deviceLocalKeys = mapOf(
        PREFS_IDJ to setOf(
            "stv.onboarding.done", "update.lastCheck", "update.ignoredTag", "stv.danmaku.did", "stv.danmaku.iid",
            "hg.purePlayerDevice", "dev.playerSystemProxy", "playbackCacheMB", "stv.sources.lock",
            SettingsStore.KEY_LAST_AUTO_REFRESH_SUBS_AT,
            "stv.cms.sites", "stv.home.showTVBox", "stv.sources.enableCMS", "stv.tvbox.allowJar", "stv.tvbox.blockJarSo",
        ),
    )
    private val deviceLocalPrefixes = mapOf(PREFS_IDJ to listOf("stv.huangguo."))

    private val timestampKeys = mapOf(
        PREFS_LIBRARY to setOf("history", "historyMeta", "fav", "favMeta", "search", "searchMeta"),
        PREFS_IDJ to setOf(
            "stv.contentFilter.cjk", "stv.contentFilter.latin", "stv.contentFilter.nonConsent", "stv.contentFilter.updatedAt",
        ),
    )
    private val timestampPrefixes = emptyMap<String, List<String>>()

    /** 插件索引例外：超过便携大小上限的插件只在原生索引里，这部分仍走原生段，见 [ConfigDocWriter]。 */
    private val portableOwnedKeys = mapOf(
        PREFS_IDJ to setOf(
            PluginStore.KEY, PluginStore.SUBS,
            "gate.adult", "stv.hls.adstrip", "adStrip",
            "stv.sources.huangguo",
            "stv.home.showChannels", "stv.home.showManga", "stv.home.showNovel", "stv.home.showMusic",
            "stv.home.sourceOrder", "stv.home.hiddenSources", "stv.home.folders",
            "stv.home.sourceAliases", "stv.search.pinnedSources",
            SettingsStore.KEY_BOTTOM_TAB_ORDER, SettingsStore.KEY_BOTTOM_TAB_LABELS,
        ),
    )

    fun isDeviceLocal(prefName: String, key: String): Boolean = matches(prefName, key, deviceLocalKeys, deviceLocalPrefixes)

    /** 同一份配置在 portable 段有权威副本、原生段只是重复的键（插件索引除外：超便携上限的插件只存在原生索引里）。 */
    fun isPortableOwned(prefName: String, key: String): Boolean =
        key in portableOwnedKeys[prefName].orEmpty() && !(prefName == PREFS_IDJ && key == PluginStore.KEY)

    fun isTimestampMerged(prefName: String, key: String): Boolean = matches(prefName, key, timestampKeys, timestampPrefixes)

    /** 参与三方合并的普通设置键。 */
    fun isThreeWayScalar(prefName: String, key: String): Boolean =
        prefName !in retiredPrefs && !(prefName == PREFS_IDJ && (key in retiredFeatureKeys || key in retiredMusicKeys || key.startsWith("stv.music."))) &&
            !isDeviceLocal(prefName, key) && !isTimestampMerged(prefName, key) && key !in portableOwnedKeys[prefName].orEmpty()

    private fun matches(
        prefName: String,
        key: String,
        exact: Map<String, Set<String>>,
        prefixes: Map<String, List<String>>,
    ): Boolean = key in exact[prefName].orEmpty() || prefixes[prefName].orEmpty().any { key.startsWith(it) }
}
