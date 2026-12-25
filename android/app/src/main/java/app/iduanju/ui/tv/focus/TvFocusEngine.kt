package app.iduanju.ui.tv.focus

import androidx.compose.ui.geometry.Rect
import app.iduanju.ui.tv.TvKey
import kotlin.math.abs

/**
 * 方向键空间导航，规则与原型 js/core/focus.js 一致：
 * 候选须在目标方向上（容差 12px）；得分为「主轴距离 + 交叉间隙 ×4 + 中心偏移 ×0.15」，越小越近；
 * 横向移动要求与当前元素纵向重叠（行尾不斜跳到别的行），catch-all 容器（顶部导航胶囊、两栏）例外；
 * 从别的分区进入时优先回到目标分区上次停留的元素；被别的横向滚动容器裁到可视区外的卡片不参与。
 */
object TvFocusEngine {
    private const val EDGE_TOLERANCE_PX = 12f
    private const val CROSS_GAP_WEIGHT = 4f
    private const val CENTER_WEIGHT = 0.15f

    /** nav 覆盖值：显式禁止往该方向移动。 */
    const val NONE = "none"

    fun isHorizontal(direction: TvKey.Direction) = direction == TvKey.Direction.Left || direction == TvKey.Direction.Right

    /** 从顶部导航胶囊回到内容区：优先上次停留的位置，否则内容区的第一个可见元素。 */
    fun focusContent(registry: TvFocusRegistry): Boolean {
        val remembered = registry.contentFocusKey?.takeIf { registry.requestFocus(it) }
        if (remembered != null) return true
        var firstContentKey: String? = null
        registry.forEachLiveNode { node ->
            if (firstContentKey == null && node.catchAll !== RAIL_CATCH_ALL) {
                firstContentKey = node.key
            }
        }
        return registry.requestFocus(firstContentKey)
    }

    /** 在 [direction] 上移动焦点；返回是否发生了移动。 */
    fun move(registry: TvFocusRegistry, direction: TvKey.Direction): Boolean {
        val current = registry.current ?: return false
        current.nav[direction]?.let { explicitTarget ->
            return if (explicitTarget == NONE) true else registry.requestFocus(explicitTarget)
        }
        val from = current.bounds
        var target: TvFocusNode? = null
        var bestScore = Float.POSITIVE_INFINITY
        registry.forEachLiveNode { candidate ->
            if (candidate !== current && isReachable(registry, direction, candidate, from, current)) {
                val candidateScore = score(direction, from, candidate.bounds)
                // Strict comparison keeps the first registered candidate when scores tie, matching minByOrNull.
                if (candidateScore.isFinite() && candidateScore < bestScore) {
                    target = candidate
                    bestScore = candidateScore
                }
            }
        }
        val bestTarget = target ?: return false
        return registry.requestFocus(preferred(registry, bestTarget, current).key)
    }

    /** 进入新分区时优先回到该分区上次停留的元素（须仍可见）。 */
    private fun preferred(registry: TvFocusRegistry, target: TvFocusNode, current: TvFocusNode): TvFocusNode {
        val zone = target.zone ?: return target
        if (zone == current.zone) return target
        val remembered = registry.find(registry.zoneMemory[zone]) ?: return target
        return if (remembered.isVisible && remembered.scope === registry.activeScope) remembered else target
    }

    private fun isReachable(
        registry: TvFocusRegistry,
        direction: TvKey.Direction,
        target: TvFocusNode,
        from: Rect,
        current: TvFocusNode,
    ): Boolean {
        if (isClippedElsewhere(registry, target, current)) return false
        val currentCatchAll = current.catchAll
        val catchAll = target.catchAll
        // The top rail is entered from below. Side-by-side panes are entered horizontally.
        if (currentCatchAll === RAIL_CATCH_ALL) return catchAll === RAIL_CATCH_ALL && isHorizontal(direction)
        if (catchAll === RAIL_CATCH_ALL) return direction == TvKey.Direction.Up
        if (currentCatchAll !== catchAll) return isHorizontal(direction)
        if (!isHorizontal(direction) || catchAll != null) return true
        return crossGap(direction, from, target.bounds) == 0f
    }

    /** 被别的横向滚动行裁到可视区外的元素不参与打分。 */
    private fun isClippedElsewhere(registry: TvFocusRegistry, target: TvFocusNode, current: TvFocusNode): Boolean {
        val clipId = target.clipId ?: return false
        if (clipId == current.clipId) return false
        val box = registry.clipBounds(clipId) ?: return false
        val rect = target.bounds
        return rect.right <= box.left || rect.left >= box.right
    }

    private fun crossGap(direction: TvKey.Direction, from: Rect, to: Rect): Float = when (direction) {
        TvKey.Direction.Left, TvKey.Direction.Right -> gapBetween(from.top, from.bottom, to.top, to.bottom)
        TvKey.Direction.Up, TvKey.Direction.Down -> gapBetween(from.left, from.right, to.left, to.right)
    }

    private fun gapBetween(aStart: Float, aEnd: Float, bStart: Float, bEnd: Float): Float =
        maxOf(0f, bStart - aEnd, aStart - bEnd)

    private fun score(direction: TvKey.Direction, from: Rect, to: Rect): Float {
        val primary = when (direction) {
            TvKey.Direction.Up -> from.top - to.bottom
            TvKey.Direction.Down -> to.top - from.bottom
            TvKey.Direction.Left -> from.left - to.right
            TvKey.Direction.Right -> to.left - from.right
        }
        if (primary < -EDGE_TOLERANCE_PX) return Float.POSITIVE_INFINITY
        val center = when (direction) {
            TvKey.Direction.Up, TvKey.Direction.Down -> abs(center(from.left, from.right) - center(to.left, to.right))
            TvKey.Direction.Left, TvKey.Direction.Right -> abs(center(from.top, from.bottom) - center(to.top, to.bottom))
        }
        return maxOf(primary, 0f) + crossGap(direction, from, to) * CROSS_GAP_WEIGHT + center * CENTER_WEIGHT
    }

    private fun center(start: Float, end: Float) = (start + end) / 2f
}
