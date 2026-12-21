package app.iduanju.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutMetricsTest {
    @Test
    fun expandedTabletUsesBottomNavigationInsteadOfRail() {
        val tablet = LayoutMetrics(widthDp = 1280, heightDp = 800, smallestWidthDp = 800)

        assertTrue(tablet.useRail)
        assertTrue(tablet.isTablet)
        assertFalse(tablet.useNavigationRail)
    }

    @Test
    fun expandedNonTabletWindowKeepsNavigationRail() {
        val desktopWindow = LayoutMetrics(widthDp = 1280, heightDp = 800, smallestWidthDp = 500)

        assertTrue(desktopWindow.useNavigationRail)
    }

    @Test
    fun mediumWidthTabletPortraitDoesNotUseLandscapeBoardMatrix() {
        val tabletPortrait = LayoutMetrics(widthDp = 700, heightDp = 1200, smallestWidthDp = 700)

        assertFalse(tabletPortrait.isTabletLandscape)
    }
}
