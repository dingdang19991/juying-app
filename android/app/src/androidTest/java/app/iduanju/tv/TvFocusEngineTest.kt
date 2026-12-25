package app.iduanju.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.iduanju.ui.tv.TvKey
import app.iduanju.ui.tv.focus.LocalTvRegistry
import app.iduanju.ui.tv.focus.TvFocusEngine
import app.iduanju.ui.tv.focus.TvFocusRegistry
import app.iduanju.ui.tv.focus.TvPage
import app.iduanju.ui.tv.focus.tvFocus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TvFocusEngineTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun equalScoresKeepFirstRegisteredCandidate() {
        val registry = TvFocusRegistry()
        ui.setContent {
            CompositionLocalProvider(LocalTvRegistry provides registry) {
                TvPage("focus-tie", initialFocus = { CURRENT }) {
                    Box(Modifier.size(320.dp, 240.dp)) {
                        Box(tvFocus(CURRENT, {}, Modifier.offset(140.dp, 8.dp).size(40.dp)).modifier)
                        Box(tvFocus(FIRST, {}, Modifier.offset(40.dp, 108.dp).size(40.dp)).modifier)
                        Box(tvFocus(SECOND, {}, Modifier.offset(240.dp, 108.dp).size(40.dp)).modifier)
                    }
                }
            }
        }

        ui.onNodeWithTag(CURRENT).assertIsFocused()
        ui.runOnIdle { assertTrue(TvFocusEngine.move(registry, TvKey.Direction.Down)) }
        ui.onNodeWithTag(FIRST).assertIsFocused()
    }

    @Test
    fun focusedButtonKeepsFocusWhenItsDownTargetLoads() {
        val registry = TvFocusRegistry()
        val loaded = mutableStateOf(false)
        ui.setContent {
            CompositionLocalProvider(LocalTvRegistry provides registry) {
                TvPage("focus-load", initialFocus = { CURRENT }) {
                    Box(Modifier.size(240.dp, 180.dp)) {
                        val down = if (loaded.value) EXPLICIT else SPATIAL
                        Box(tvFocus(
                            CURRENT, {}, Modifier.offset(80.dp, 8.dp).size(40.dp),
                            nav = mapOf(TvKey.Direction.Down to down),
                        ).modifier)
                        Box(tvFocus(SPATIAL, {}, Modifier.offset(80.dp, 48.dp).size(40.dp)).modifier)
                        if (loaded.value) {
                            Box(tvFocus(EXPLICIT, {}, Modifier.offset(80.dp, 108.dp).size(40.dp)).modifier)
                        }
                    }
                }
            }
        }

        ui.onNodeWithTag(CURRENT).assertIsFocused()
        ui.runOnIdle { loaded.value = true }
        ui.onNodeWithTag(CURRENT).assertIsFocused()
        ui.runOnIdle {
            assertEquals(CURRENT, registry.currentKey)
            assertTrue(TvFocusEngine.move(registry, TvKey.Direction.Down))
        }
        ui.onNodeWithTag(EXPLICIT).assertIsFocused()
    }

    @Test
    fun explicitDirectionTargetWinsOverSpatialCandidate() {
        val registry = TvFocusRegistry()
        ui.setContent {
            CompositionLocalProvider(LocalTvRegistry provides registry) {
                TvPage("focus-explicit", initialFocus = { CURRENT }) {
                    Box(Modifier.size(240.dp, 180.dp)) {
                        Box(tvFocus(
                            CURRENT, {}, Modifier.offset(80.dp, 8.dp).size(40.dp),
                            nav = mapOf(TvKey.Direction.Down to EXPLICIT),
                        ).modifier)
                        Box(tvFocus(SPATIAL, {}, Modifier.offset(80.dp, 48.dp).size(40.dp)).modifier)
                        Box(tvFocus(EXPLICIT, {}, Modifier.offset(80.dp, 108.dp).size(40.dp)).modifier)
                    }
                }
            }
        }

        ui.onNodeWithTag(CURRENT).assertIsFocused()
        ui.runOnIdle { assertTrue(TvFocusEngine.move(registry, TvKey.Direction.Down)) }
        ui.onNodeWithTag(EXPLICIT).assertIsFocused()
    }

    @Test
    fun noneConsumesDirectionWithoutSpatialFallback() {
        val registry = TvFocusRegistry()
        ui.setContent {
            CompositionLocalProvider(LocalTvRegistry provides registry) {
                TvPage("focus-none", initialFocus = { CURRENT }) {
                    Box(Modifier.size(160.dp, 140.dp)) {
                        Box(tvFocus(
                            CURRENT, {}, Modifier.offset(40.dp, 8.dp).size(40.dp),
                            nav = mapOf(TvKey.Direction.Down to TvFocusEngine.NONE),
                        ).modifier)
                        Box(tvFocus(SPATIAL, {}, Modifier.offset(40.dp, 88.dp).size(40.dp)).modifier)
                    }
                }
            }
        }

        ui.onNodeWithTag(CURRENT).assertIsFocused()
        ui.runOnIdle { assertTrue(TvFocusEngine.move(registry, TvKey.Direction.Down)) }
        ui.onNodeWithTag(CURRENT).assertIsFocused()
    }

    @Test
    fun allocationFreeTraversalMatchesLiveNodeSnapshotOrder() {
        val registry = TvFocusRegistry()
        ui.setContent {
            CompositionLocalProvider(LocalTvRegistry provides registry) {
                TvPage("focus-order", initialFocus = { CURRENT }) {
                    Box(Modifier.size(160.dp, 120.dp)) {
                        Box(tvFocus(CURRENT, {}, Modifier.offset(8.dp, 8.dp).size(40.dp)).modifier)
                        Box(tvFocus(SECOND, {}, Modifier.offset(64.dp, 8.dp).size(40.dp)).modifier)
                    }
                }
            }
        }

        ui.runOnIdle {
            val expected = registry.liveNodes().map { it.key }
            val traversed = buildList { registry.forEachLiveNode { add(it.key) } }
            assertEquals(listOf(CURRENT, SECOND), expected)
            assertEquals(expected, traversed)
        }
    }

    private companion object {
        const val CURRENT = "focus:current"
        const val FIRST = "focus:first"
        const val SECOND = "focus:second"
        const val SPATIAL = "focus:spatial"
        const val EXPLICIT = "focus:explicit"
    }
}
