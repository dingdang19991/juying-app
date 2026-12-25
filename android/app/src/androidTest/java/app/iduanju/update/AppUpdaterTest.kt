package app.iduanju.update

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.iduanju.IdjApp
import app.iduanju.core.update.AppRelease
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppUpdaterTest {
    private val app = IdjApp.instance
    private val root = File(app.cacheDir, "update-test-" + System.nanoTime()).apply { check(mkdirs()) }
    private val prefs = app.getSharedPreferences("update-test", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
    private val context = object : ContextWrapper(app) {
        override fun getCacheDir() = root
        override fun getSharedPreferences(name: String, mode: Int) = prefs
    }
    private var calls = 0
    private var code = 200
    private var body = "[]"
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        calls++
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(code).message("fixture").body(body.toResponseBody()).build()
    }.build()
    private fun updater() = AppUpdater(context) { client }
    private fun release(version: String) = """[{"tag_name":"v$version-android","assets":[
        {"name":"test.apk","browser_download_url":"https://example.invalid/test.apk","size":4}]}]"""

    @After fun cleanUp() {
        prefs.edit().clear().commit()
        root.deleteRecursively()
    }

    @Test fun successfulCurrentVersionCheckThrottlesOnlyAutomaticRequests() = runBlocking<Unit> {
        val u = updater()
        body = release(u.currentVersion.joinToString("."))
        u.autoCheck()
        updater().autoCheck()
        assertNull(u.offer)
        assertEquals(1, calls)
        u.manualCheck()
        assertEquals(2, calls)
    }

    @Test fun failedOrEmptyChecksCanRetryAndIgnoredReleaseIsThrottled() = runBlocking<Unit> {
        val u = updater()
        code = 503
        u.autoCheck()
        code = 200
        u.autoCheck()
        body = release("999.0.0")
        prefs.edit().putString("update.ignoredTag", "v999.0.0-android").apply()
        u.autoCheck()
        u.autoCheck()
        assertEquals(3, calls)
        assertNull(u.offer)
        u.manualCheck()
        assertEquals("999.0.0", u.offer?.versionName)
    }

    @Test fun incompleteOrUnpublishedPackageNeverOffersInstallAndCanRetry() = runBlocking<Unit> {
        val u = updater()
        val r = requireNotNull(AppRelease.newestAndroid(release("1.0.1")))
        val target = File(root, "updates/iDuanJu-1.0.1-android.apk")
        body = "abc"
        u.download(r)
        assertTrue(u.phase is AppUpdater.Phase.Failed)
        check(target.mkdirs())
        File(target, "keep").writeText("original")
        body = "abcd"
        u.download(r)
        assertTrue(u.phase is AppUpdater.Phase.Failed)
        assertEquals("original", File(target, "keep").readText())
        assertTrue(!File(target.parentFile, "download.part").exists())
        check(target.deleteRecursively())
        u.download(r)
        assertEquals("abcd", (u.phase as AppUpdater.Phase.Ready).file.readText())
    }

    @Test fun unknownSizeAcceptsNonEmptyDownloadButStillRejectsBadDigest() = runBlocking<Unit> {
        val u = updater()
        val release = requireNotNull(AppRelease.newestAndroid(release("1.0.2"))).copy(apkSize = 0)
        body = ""
        u.download(release)
        assertTrue(u.phase is AppUpdater.Phase.Failed)
        body = "data"
        u.download(release.copy(sha256 = "0".repeat(64)))
        assertTrue(u.phase is AppUpdater.Phase.Failed)
        u.download(release)
        assertEquals("data", (u.phase as AppUpdater.Phase.Ready).file.readText())
    }

    @Test fun invalidMirrorDownloadFallsBackToVerifiedDirectCopyForOlderRelease() = runBlocking<Unit> {
        val hosts = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val host = chain.request().url.host
            hosts += host
            val content = if (host == "github.com") "test" else "fail"
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("fixture").body(content.toResponseBody()).build()
        }.build()
        val u = AppUpdater(context) { http }
        assertNull(u.setMirrorPrefix("https://mirror.example.org/"))
        val r = requireNotNull(AppRelease.newestAndroid(release("1.0.1"))).copy(
            apkUrl = "https://github.com/example/releases/test.apk",
            sha256 = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
        )
        u.selectRelease(r)
        u.download(r)
        assertEquals(listOf("mirror.example.org", "github.com"), hosts)
        assertEquals("test", (u.phase as AppUpdater.Phase.Ready).file.readText())
    }
}
