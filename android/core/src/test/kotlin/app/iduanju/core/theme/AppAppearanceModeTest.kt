package app.iduanju.core.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAppearanceModeTest {
    @Test
    fun parsesThreeModesAndUsesSystemAsFallback() {
        assertEquals(AppAppearanceMode.SYSTEM, AppAppearanceMode.fromRaw("system"))
        assertEquals(AppAppearanceMode.LIGHT, AppAppearanceMode.fromRaw("light"))
        assertEquals(AppAppearanceMode.DARK, AppAppearanceMode.fromRaw("dark"))
        assertEquals(AppAppearanceMode.SYSTEM, AppAppearanceMode.fromRaw(null))
        assertEquals(AppAppearanceMode.SYSTEM, AppAppearanceMode.fromRaw("invalid"))
    }

    @Test
    fun followsSystemOrUsesSelectedBrightness() {
        assertTrue(AppAppearanceMode.SYSTEM.isDark(systemDark = true))
        assertFalse(AppAppearanceMode.SYSTEM.isDark(systemDark = false))
        assertFalse(AppAppearanceMode.LIGHT.isDark(systemDark = true))
        assertTrue(AppAppearanceMode.DARK.isDark(systemDark = false))
    }
}
