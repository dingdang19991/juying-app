package app.iduanju

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.iduanju.data.WatchProgress
import app.iduanju.plugin.PluginStore
import app.iduanju.ui.RootScreen
import app.iduanju.ui.components.LayoutMetrics
import app.iduanju.ui.components.LocalLayoutMetrics
import app.iduanju.ui.profile.ProfileScreen
import app.iduanju.ui.theme.IdjTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import java.util.UUID

/** Settings must not expose the ranking; Home must still open its actors and filmography. */
@RunWith(AndroidJUnit4::class)
class ActorRankNavigationTest {
    private val pluginId = "app.iduanju.test.actor-rank-${UUID.randomUUID()}"
    private var installedPlugins: List<PluginStore.Installed> = emptyList()
    private var history: List<WatchProgress> = emptyList()
    private var autoCheckEnabled = false
    private var autoSync = false

    // Run before Compose starts and restore after it is disposed. All plugin responses and images
    // are local/empty, and RootScreen's unrelated automatic network tasks are disabled for the test.
    @get:Rule(order = 0)
    val fixture = object : ExternalResource() {
        override fun before() {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val app = IdjApp.instance
                installedPlugins = app.plugins.plugins.toList()
                history = app.library.history.toList()
                autoCheckEnabled = app.updater.autoCheckEnabled
                autoSync = app.webdav.autoSync
                app.updater.updateAutoCheckEnabled(false)
                app.webdav.saveConfig(automatic = false)
                val plugin = app.plugins.install(fixtureBundle(), origin = "test")
                app.plugins.plugins.clear()
                app.plugins.plugins.add(plugin)
                // Do not display real history covers or alter its persisted entries/tombstones.
                app.library.history.clear()
            }
        }

        override fun after() {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val app = IdjApp.instance
                app.plugins.plugins.clear()
                app.plugins.plugins.addAll(installedPlugins)
                app.plugins.remove(pluginId)
                app.library.history.clear()
                app.library.history.addAll(history)
                app.updater.updateAutoCheckEnabled(autoCheckEnabled)
                app.webdav.saveConfig(automatic = autoSync)
            }
        }
    }

    @get:Rule(order = 1) val ui = createComposeRule()

    @Test fun compactSettingsHaveNoRankingEntry() {
        showSettings(LayoutMetrics(390, 844, 390))
        assertSettingsHaveNoRankingEntry()
    }

    @Test fun mediumSettingsHaveNoRankingEntry() {
        showSettings(LayoutMetrics(800, 1280, 800))
        assertSettingsHaveNoRankingEntry()
    }

    @Test fun expandedSettingsKeepAccountColumnButNoRankingEntry() {
        showSettings(LayoutMetrics(1280, 800, 800))
        ui.onNodeWithTag("profile.accounts").assertIsDisplayed()
        ui.onNodeWithText("榜单回归样例 登录").assertIsDisplayed()
        val accounts = ui.onNodeWithTag("profile.accounts").fetchSemanticsNode().boundsInRoot
        val settings = ui.onNodeWithTag("profile.settings").fetchSemanticsNode().boundsInRoot
        assertTrue("Accounts and settings must remain in separate columns", accounts.right < settings.left)
        assertSettingsHaveNoRankingEntry()
    }

    @Test fun expandedSettingsWithoutAccountsUseFullWidthAndHaveNoRankingEntry() {
        ui.runOnIdle { IdjApp.instance.plugins.plugins.clear() }
        showSettings(LayoutMetrics(1280, 800, 800))
        ui.onNodeWithTag("profile.accounts").assertDoesNotExist()
        val columns = ui.onNodeWithTag("profile.columns").fetchSemanticsNode().boundsInRoot
        val settings = ui.onNodeWithTag("profile.settings").fetchSemanticsNode().boundsInRoot
        assertEquals("No empty account column may reserve the left side", columns.left, settings.left, 1f)
        assertEquals("Settings must fill the available column width", columns.width, settings.width, 1f)
        assertSettingsHaveNoRankingEntry()
    }

    @Test fun homeFiltersStillOpenRankedActorAndWorks() {
        ui.setContent { IdjTheme(dark = true) { RootScreen() } }
        val ranking = hasText("剧星榜") and hasClickAction()
        ui.waitUntil(10_000) { ui.onAllNodes(ranking).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(ranking).performClick()

        var winner = firstPlaceActor("样例男一")
        for ((gender, name) in listOf("全部" to "样例男一", "男演员" to "样例男一", "女演员" to "样例女一")) {
            ui.onNodeWithContentDescription("seg.$gender").performClick()
            winner = firstPlaceActor(name)
            ui.waitUntil(10_000) { ui.onAllNodes(winner).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(winner).assertIsDisplayed()
        }
        ui.onNode(winner).performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithText("参演作品 · 1").fetchSemanticsNodes().isNotEmpty() }
        ui.onAllNodesWithText("样例女一").onFirst().assertIsDisplayed()
        ui.onNodeWithText("参演作品 · 1").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("榜单回归样例作品").performScrollTo().assertIsDisplayed()
    }

    private fun showSettings(metrics: LayoutMetrics) {
        ui.setContent {
            IdjTheme(dark = true) {
                // Fit each logical width into the test device, including Expanded on phone emulators.
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val density = with(LocalDensity.current) { maxWidth.toPx() } / metrics.widthDp
                    CompositionLocalProvider(
                        LocalDensity provides Density(density, fontScale = 1f),
                        LocalLayoutMetrics provides metrics,
                    ) { ProfileScreen() }
                }
            }
        }
    }

    private fun assertSettingsHaveNoRankingEntry() {
        ui.onNodeWithText("设置").assertIsDisplayed()
        // Check before scrolling too: a removed top-level row must not escape the assertion
        // merely because LazyColumn disposed it after scrolling to the remaining settings.
        ui.onAllNodesWithText("剧星榜").assertCountEquals(0)
        val settings = ui.onNodeWithTag("profile.settings")
        settings.performScrollToNode(hasText("数据备份与迁移"))
        ui.onAllNodesWithText("剧星榜").assertCountEquals(0)
        settings.performScrollToNode(hasText("片源管理"))
        ui.onNodeWithText("片源管理").assertIsDisplayed()
        ui.onAllNodesWithText("剧星榜").assertCountEquals(0)
    }

    private fun firstPlaceActor(name: String) = SemanticsMatcher("first-place actor $name") { node ->
        node.config.getOrNull(SemanticsActions.OnClick)?.label == "第1名，$name"
    }

    private fun fixtureBundle(): String {
        val source = """
            const work = { id: 'rank-work', title: '榜单回归样例作品', episodeCount: 1 };
            const names = ['样例男一', '样例男二', '样例男三', '样例女一', '样例女二', '样例女三'];
            const actors = names.map((name, i) => ({
                id: 'actor-' + i, name: name, rank: i + 1, score: String(100 - i),
                intro: i < 3 ? '样例男演员' : '样例女演员'
            }));
            export default {
                home() {
                    return {
                        categories: [{ id: 'rank', name: '样例榜', group: '全部', isRank: true }],
                        items: [work], hasMore: false
                    };
                },
                category() { return { items: [work], hasMore: false }; },
                detail() { return { id: work.id, title: work.title, episodes: [] }; },
                play() { return {}; },
                peopleRank() { return { items: actors, hasMore: false, rankDate: '2026-01-01' }; },
                person(arg) { return { person: actors.find(a => a.id === arg.id), works: [work], total: 1 }; }
            };
        """.trimIndent()
        val manifest = JSONObject()
            .put("schema", 1).put("id", pluginId).put("name", "榜单回归样例")
            .put("version", "1.0.0").put("author", JSONObject().put("name", "UI test"))
            .put("type", "shortdrama").put("adult", false).put("minAppVersion", "1.0.0")
            .put("entry", "main.js")
            .put("permissions", JSONObject().put("http", JSONArray().put("fixture.invalid")).put("login", true))
            .put("capabilities", JSONArray(listOf("home", "category", "detail", "play", "peopleRank", "person")))
        return JSONObject().put("manifest", manifest).put("files", JSONObject().put("main.js", source)).toString()
    }
}
