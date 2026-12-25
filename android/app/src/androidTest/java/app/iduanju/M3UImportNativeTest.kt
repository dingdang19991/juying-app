package app.iduanju

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import app.iduanju.core.plugin.M3UImport
import app.iduanju.ui.UiEvidence
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.io.File

/**
 * A reviewed M3U picked in the real system file picker (tapped like a user, no stubbed result) becomes a home channel
 * whose stream plays for at least 2 s. The picker is another app, so it is driven through platform UiAutomation.
 */
@OptIn(ExperimentalTestApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class M3UImportNativeTest {
    // Effects must resume on the main thread as in the app: the default unconfined test dispatcher resumes them on the
    // IO thread that finished the work, and ExoPlayer rejects calls from any thread but its own.
    @get:Rule val ui = createEmptyComposeRule(kotlinx.coroutines.test.StandardTestDispatcher())
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val fileName = "idj-qa-m3u-import.m3u"

    private fun shell(cmd: String) =
        ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().toString(Charsets.UTF_8) }

    private fun waitFor(what: String, ms: Long, condition: () -> Boolean) {
        try { ui.waitUntil(ms) { runCatching(condition).getOrDefault(false) } } catch (e: ComposeTimeoutException) {
            val shown = runCatching { ui.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } } }.getOrDefault(emptyList())
            throw AssertionError("timed out: $what; on screen: ${shown.take(12)}", e)
        }
    }

    // DocumentsUI can expose the navigation icon only through its content description.
    private fun AccessibilityNodeInfo.findLabel(labels: List<String>): AccessibilityNodeInfo? {
        if (isVisibleToUser && (text?.toString() in labels || contentDescription?.toString() in labels)) return this
        for (i in 0 until childCount) {
            getChild(i)?.findLabel(labels)?.let { return it }
        }
        return null
    }

    /** Taps the first visible node of the active window whose text or description is one of [labels]; returns that window's package. */
    private fun tapActiveWindow(labels: List<String>, ms: Long): String? {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            val automation = ins.uiAutomation
            val root = automation.rootInActiveWindow ?: automation.windows.firstOrNull { it.isFocused }?.root
            val node = root?.findLabel(labels)
            if (node != null) {
                val b = Rect().also { node.getBoundsInScreen(it) }
                shell("input tap ${b.centerX()} ${b.centerY()}")
                return node.packageName?.toString()
            }
            Thread.sleep(300)
        }
        return null
    }

    private fun pickFromDownloads(): String? {
        val automation = ins.uiAutomation
        val info = automation.serviceInfo
        val previousFlags = info.flags
        try {
            // After the activity loses focus some devices return a null active root until windows are requested.
            info.flags = previousFlags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            automation.serviceInfo = info
            tapActiveWindow(listOf(fileName), 8000)?.let { return it }
            assertNotNull("picker roots", tapActiveWindow(listOf("显示根目录", "Show roots"), 5000))
            assertNotNull("picker Downloads root", tapActiveWindow(listOf("下载", "Downloads"), 5000))
            return tapActiveWindow(listOf(fileName), 10000)
        } finally {
            info.flags = previousFlags
            automation.serviceInfo = info
        }
    }

    @Test fun pickedM3UBecomesAPlayingHomeChannel() {
        val ctx = ins.targetContext
        val case = JSONObject(ins.context.assets.open("m3u-cases.json").bufferedReader().use { it.readText() }).getJSONArray("accept").getJSONObject(0)
        val text = case.getString("m3u")
        val title = case.getJSONArray("channels").getJSONObject(0).getString("title")
        val id = M3UImport.importId(text.trim())
        val name = fileName.substringBeforeLast('.')
        val store = IdjApp.instance.plugins
        ins.runOnMainSync { store.remove(id) }
        val staged = File(ctx.getExternalFilesDir(null), fileName).apply { writeText(text) }
        shell("cp ${staged.absolutePath} /sdcard/Download/$fileName")
        try {
            assertTrue("staged into Download", shell("ls /sdcard/Download/").contains(fileName))
            ActivityScenario.launch<MainActivity>(Intent(ctx, MainActivity::class.java).putExtra("route", "plugins")).use {
                val add = "添加插件或订阅"
                waitFor("plugins screen", 15000) { ui.onAllNodesWithContentDescription(add).fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithContentDescription(add).performClick()
                ui.onNodeWithText("从文件导入（支持多选）").performClick()
                // The picker reopens wherever it was last left; fall back to its Downloads root.
                val picker = pickFromDownloads()
                assertNotNull("$fileName in the system picker", picker)
                assertNotEquals(ctx.packageName, picker)
                waitFor("install message", 30000) { ui.onAllNodesWithText("已安装「$name」", substring = true).fetchSemanticsNodes().isNotEmpty() }
                val rec = store.plugins.single { it.id == id }
                assertEquals(listOf(name, "video", "file"), listOf(rec.name, rec.type, rec.origin))

                Espresso.pressBack()
                val channel = "home.channel.$name"
                waitFor(channel, 15000) { ui.onAllNodesWithContentDescription(channel).fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithContentDescription(channel).apply { runCatching { performScrollTo() } }.performClick()
                val card = hasClickAction() and hasText(title)
                waitFor("channel card", 30000) { ui.onAllNodes(card).fetchSemanticsNodes().isNotEmpty() }
                ui.onAllNodes(card).onFirst().performClick()
                val play = hasClickAction() and (
                    hasText("开始播放") or hasText("继续播放 ", substring = true) or hasText("继续第", substring = true)
                )
                waitFor("detail play button", 30000) { ui.onAllNodes(play).fetchSemanticsNodes().isNotEmpty() }
                UiEvidence.playerPositionMs = 0; UiEvidence.playerPlaying = false
                ui.onAllNodes(play).onFirst().performClick()
                waitFor("playback to start", 60000) { UiEvidence.playerPlaying }
                val initialPosition = UiEvidence.playerPositionMs
                waitFor("2 s of playback", 60000) {
                    UiEvidence.playerPlaying && UiEvidence.playerPositionMs >= initialPosition + 2000
                }

                val evidence = JSONObject().put("picker_package", picker).put("plugin_id", id).put("plugin_name", rec.name)
                    .put("type", rec.type).put("origin", rec.origin).put("home_channel", channel).put("title", title)
                    .put("position_ms", UiEvidence.playerPositionMs).put("playing", UiEvidence.playerPlaying)
                val out = File(ctx.getExternalFilesDir(null), "m3u-import-android.json").apply { writeText(evidence.toString(1)) }
                shell("mkdir -p /sdcard/Download/novel-qa")
                shell("cp ${out.absolutePath} /sdcard/Download/novel-qa/${out.name}")
            }
        } finally {
            ins.runOnMainSync { store.remove(id) }
            shell("rm -f /sdcard/Download/$fileName")
            staged.delete()
        }
    }
}
