package app.iduanju

import android.app.Application
import app.iduanju.core.hongguo.HGPlayerDevice
import app.iduanju.core.hongguo.HongguoClient
import app.iduanju.data.LibraryStore
import app.iduanju.data.SettingsStore

class IdjApp : Application(), coil.ImageLoaderFactory {
    lateinit var settings: SettingsStore
        private set
    /** 用户可配置的内容过滤词表（我的 → 内容过滤词表）；启动时把保存的词推入 core 过滤器。 */
    lateinit var contentFilter: app.iduanju.data.ContentFilterStore
        private set
    lateinit var hongguo: HongguoClient
        private set
    lateinit var hgWebAccount: app.iduanju.data.HongguoWebAccount
        private set
    lateinit var library: LibraryStore
        private set
    lateinit var plugins: app.iduanju.plugin.PluginStore
        private set
    lateinit var pluginAccounts: app.iduanju.plugin.PluginAccountManager
        private set
    lateinit var huangguo: app.iduanju.core.huangguo.HuangguoClient
        private set
    lateinit var updater: app.iduanju.update.AppUpdater
        private set
    lateinit var webdav: app.iduanju.data.WebDAVSync
        private set

    /** Covers: 黄果 CDNs obfuscate images (AES / XOR) — decoded in an OkHttp interceptor. */
    override fun newImageLoader(): coil.ImageLoader = coil.ImageLoader.Builder(this)
        .okHttpClient {
            okhttp3.OkHttpClient.Builder().addInterceptor(app.iduanju.huangguo.CoverDecryptInterceptor).build()
        }
        .diskCache {
            coil.disk.DiskCache.Builder()
                .directory(cacheDir.resolve("image_cache"))
                .maxSizeBytes(128L * 1024 * 1024)
                .build()
        }
        .components {
            add(app.iduanju.plugin.PluginImageFetcher.Factory())
        }
        .crossfade(false).build()

    override fun onCreate() {
        super.onCreate()
        instance = this
        app.iduanju.ui.components.GlassRenderSafety.init(this)
        app.iduanju.ui.components.StartupCrashLog.install(this)
        settings = SettingsStore(this)
        contentFilter = app.iduanju.data.ContentFilterStore(this).also { it.apply() }
        HGPlayerDevice.storageDir = filesDir
        app.iduanju.core.hongguo.HGNet.playerUsesSystemProxy = settings.playerUsesSystemProxy
        HGPlayerDevice.overrideProvider = {
            settings.playerDeviceOverride()?.let { it }
        }
        hongguo = HongguoClient(filesDir)
        hgWebAccount = app.iduanju.data.HongguoWebAccount(this)
        app.iduanju.core.hls.HLSAdFilter.enabled = getSharedPreferences("idj", MODE_PRIVATE).getBoolean("stv.hls.adstrip", false)
        library = LibraryStore(this)
        plugins = app.iduanju.plugin.PluginStore(this)
        pluginAccounts = app.iduanju.plugin.PluginAccountManager(this)
        huangguo = app.iduanju.core.huangguo.HuangguoClient(filesDir, app.iduanju.huangguo.PrefsMap(this), app.iduanju.huangguo.WebViewCookieJar)
        app.iduanju.core.hls.HLSAdFilter.enabled = settings.adStripEnabled
        updater = app.iduanju.update.AppUpdater(this)
        webdav = app.iduanju.data.WebDAVSync(this)
    }

    companion object {
        lateinit var instance: IdjApp
            private set
    }
}
