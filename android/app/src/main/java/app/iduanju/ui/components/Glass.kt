package app.iduanju.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.ui.theme.IdjThemeColors

private val PillShape = RoundedCornerShape(percent = 50)

/** Global glass material, switchable live from 我的 → 外观. */
enum class GlassStyle(val label: String) { LIQUID("液态玻璃"), FROSTED("毛玻璃") }

/** Reactive, SharedPreferences-backed holder for the app-wide [GlassStyle] (default [GlassStyle.LIQUID]). */
object GlassStylePref {
    private const val PREFS = "idj"
    private const val KEY = "ui.glass.style"
    private const val KEY_STRENGTH = "ui.glass.strength"
    private val prefs by lazy {
        runCatching { app.iduanju.IdjApp.instance.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE) }.getOrNull()
    }

    var style: GlassStyle by mutableStateOf(
        prefs?.getString(KEY, null)?.let { n -> GlassStyle.entries.firstOrNull { it.name == n } } ?: GlassStyle.LIQUID,
    )
        private set

    fun update(newStyle: GlassStyle) {
        if (style == newStyle) return
        style = newStyle
        prefs?.edit()?.putString(KEY, newStyle.name)?.apply()
        if (newStyle == GlassStyle.LIQUID && GlassRenderSafety.hardwareBlurDisabled) {
            GlassRenderSafety.resetSafeMode()
        }
    }

    /**
     * LIQUID 通透度 0..1 (我的 → 外观): 0 = densest tint / most readable, 1 = crystal-clear glass with the strongest lens
     * refraction. Every LIQUID surface and capsule interpolates continuously from it.
     */
    var strength: Float by mutableFloatStateOf(prefs?.getFloat(KEY_STRENGTH, 0.72f)?.coerceIn(0f, 1f) ?: 0.72f)
        private set

    fun updateStrength(v: Float) {
        val c = v.coerceIn(0f, 1f)
        strength = c
        prefs?.edit()?.putFloat(KEY_STRENGTH, c)?.apply()
    }
}

/** Opacity multiplier for LIQUID capsule fills: 1 at the default 72 %, denser below, sheerer above. */
private fun liquidFillScale(s: Float) = 1f + (0.72f - s) * 1.25f

/**
 * The single glass material of the app, driven by [GlassStylePref] and [LiquidGlassEngine].
 *
 * - [backdrop] != null on API 33+ in [GlassStyle.LIQUID]: real-time AGSL Liquid Glass with
 *   1/4-res downsampled blur atlas, adaptive control/panel optics, outward edge refraction,
 *   inward rim bending, and specular rim highlight.
 * - Otherwise (API <= 32, null backdrop, or [GlassStyle.FROSTED]): clean frosted/translucent
 *   surface matching the selected style without crashing.
 */
@Composable
fun Modifier.glassSurface(
    shape: CornerBasedShape,
    backdrop: GlassBackdropState? = null,
    dark: Boolean = IdjThemeColors.dark,
    base: Color = if (dark == IdjThemeColors.dark) IdjThemeColors.surface else Color(0xFF15171C),
    shadowRadius: Dp = 18.dp,
    activeOverlay: Color = Color.Transparent,
    fallbackAlpha: Float = 0.90f,
    highlightAlpha: Float = 0.50f,
    veil: Float = 0f,
): Modifier = this.liquidGlass(
    backdrop = backdrop,
    shape = shape,
    dark = dark,
    activeOverlay = activeOverlay,
    shadow = shadowRadius > 0.dp,
    shadowRadius = shadowRadius,
    strength = GlassStylePref.strength,
    veil = veil,
    fallbackBase = base,
    fallbackAlpha = fallbackAlpha,
)

/**
 * Top->bottom specular rim of a Liquid Glass capsule. With [accent] the rim glows in that colour (selected chips).
 * Light mode fades into a faint dark hairline so a white rim still reads on a light page.
 */
fun liquidRimBrush(dark: Boolean, accent: Color? = null): Brush = when {
    accent != null -> Brush.verticalGradient(listOf(accent.copy(alpha = 0.65f), accent.copy(alpha = 0.25f)))
    dark -> Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.04f)))
    else -> Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.08f), Color.Black.copy(alpha = 0.05f)))
}

/** Liquid-lens specular sheen: subtle top highlight -> clear centre. */
fun liquidSheenBrush(dark: Boolean, strong: Boolean = false): Brush = Brush.verticalGradient(
    0f to Color.White.copy(alpha = if (dark) (if (strong) 0.08f else 0.04f) else (if (strong) 0.22f else 0.12f)),
    0.45f to Color.Transparent,
)

/**
 * Inner capsule material (chips, option pills, segment thumbs, tab indicators) driven by [GlassStylePref], so the
 * capsules inside a glass surface always match it.
 *
 * - LIQUID: sheer glass fill + specular sheen + 0.8 dp top->bottom specular rim; [selected] adds an accent tint and a
 *   glowing accent rim, or with [neutralSelected] a bright white glass thumb (segmented control / tab pill).
 * - FROSTED: high-readability frosted fill + 0.7 dp matte hairline (accent-tinted when [selected]).
 */
@Composable
fun Modifier.glassPill(
    shape: Shape,
    selected: Boolean = false,
    dark: Boolean = IdjThemeColors.dark,
    accent: Color = IdjThemeColors.accent,
    neutralSelected: Boolean = false,
): Modifier {
    val liquid = GlassStylePref.style == GlassStyle.LIQUID
    return if (liquid) {
        val k = liquidFillScale(GlassStylePref.strength)
        val fill = when {
            selected && neutralSelected -> Color.White.copy(alpha = ((if (dark) 0.17f else 0.70f) * k).coerceAtMost(0.95f))
            selected -> accent.copy(alpha = ((if (dark) 0.24f else 0.16f) * k).coerceAtMost(0.60f))
            else -> Color.White.copy(alpha = ((if (dark) 0.06f else 0.40f) * k).coerceAtMost(0.85f))
        }
        this
            .clip(shape)
            .background(fill)
            .background(liquidSheenBrush(dark, strong = selected))
            .border(0.8.dp, liquidRimBrush(dark, if (selected && !neutralSelected) accent else null), shape)
    } else {
        val fill = when {
            selected && neutralSelected -> if (dark) Color(0xFF3A3D45).copy(alpha = 0.94f) else Color.White
            selected -> accent.copy(alpha = if (dark) 0.22f else 0.14f)
            else -> if (dark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.05f)
        }
        val line = when {
            selected && !neutralSelected -> accent.copy(alpha = 0.55f)
            dark -> Color.White.copy(alpha = 0.10f)
            else -> Color.Black.copy(alpha = 0.07f)
        }
        this.clip(shape).background(fill).border(0.7.dp, line, shape)
    }
}

/** Round glass / sketch-rimmed icon button (back / favourite / more). */
@Composable
fun GlassIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    backdrop: GlassBackdropState? = null,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    dark: Boolean = IdjThemeColors.dark,
    tint: Color = if (dark) Color.White else IdjThemeColors.text,
    fallbackAlpha: Float = 0.55f,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val onMedia = (dark && !IdjThemeColors.dark) || fallbackAlpha < 0.45f
    val useLiveGlass = backdrop != null &&
        GlassRenderSafety.canUseBackdropBlur
    val surfaceMod = if (useLiveGlass) {
        Modifier.liquidGlass(
            backdrop = backdrop,
            shape = CircleShape,
            dark = dark,
            shadow = true,
            shadowRadius = 10.dp,
            fallbackAlpha = fallbackAlpha,
        )
    } else {
        Modifier.ymControlSurface(shape = CircleShape, onMedia = onMedia, floating = true)
    }
    Box(
        modifier
            .size(size)
            .then(surfaceMod)
            .pressClick(0.92f, enabled = enabled, label = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/**
 * Vertical floating navigation rail for expanded non-tablet windows (>= 840dp). Tablets use the bottom capsule.
 *
 * 72 dp slot = 8 dp gutters + a 56 dp glass pill column + independent 48 dp circular search button at top.
 */
@Composable
fun GlassNavigationRail(
    selected: Int,
    items: List<Pair<String, @Composable (Boolean) -> Unit>>,
    onSelect: (Int) -> Unit,
    backdrop: GlassBackdropState? = null,
    modifier: Modifier = Modifier,
    searchSelected: Boolean = false,
    onSearch: (() -> Unit)? = null,
    searchIcon: (@Composable (Boolean) -> Unit)? = null,
) {
    val c = IdjThemeColors
    val effectiveBackdrop = backdrop ?: LocalGlassBackdrop.current
    Column(
        modifier
            .width(72.dp)
            .fillMaxHeight()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(top = 10.dp, bottom = 14.dp, start = 12.dp, end = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (onSearch != null && searchIcon != null) {
            Box(
                Modifier
                    .size(48.dp)
                    .testTag("home.search")
                    .ymDockSurface(CircleShape, shadowElevation = 12.dp, backdrop = effectiveBackdrop)
                    .pressClick(0.94f, label = "搜索", onClick = onSearch),
                contentAlignment = Alignment.Center,
            ) {
                searchIcon(searchSelected)
            }
        }
        Spacer(Modifier.weight(1f))
        Column(
            Modifier
                .width(56.dp)
                .ymDockSurface(RoundedCornerShape(30.dp), shadowElevation = 14.dp, backdrop = effectiveBackdrop)
                .padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items.forEachIndexed { i, (label, icon) ->
                val on = i == selected && !searchSelected
                val pill by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = 0.8f, stiffness = 520f), label = "railPill")
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { onSelect(i) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(Modifier.size(42.dp, 28.dp), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier
                                .matchParentSize()
                                .graphicsLayer { scaleX = 0.6f + 0.4f * pill; alpha = pill }
                                .clip(PillShape)
                                .background(if (c.dark) Color.White.copy(alpha = 0.11f) else Color.Black.copy(alpha = 0.08f)),
                        )
                        icon(on)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        label,
                        color = if (on) c.accent else c.text.copy(alpha = 0.62f),
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (onSearch != null) Spacer(Modifier.height(48.dp))
    }
}

val PosterShape = RoundedCornerShape(10.dp)
val CardShape = RoundedCornerShape(16.dp)
