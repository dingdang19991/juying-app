package app.iduanju.core.adult

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdultGateTest {
    @Test
    fun masterAndHuangguoSwitchGateVisibility() {
        assertFalse(AdultGateState(master = false, huangguo = true).showHuangguo)
        assertFalse(AdultGateState(master = true, huangguo = false).showHuangguo)
        assertTrue(AdultGateState(master = true, huangguo = true).showHuangguo)
    }

    @Test
    fun legacyAndroidAdultFlagMigratesToMasterAndHuangguo() {
        assertEquals(AdultGateState(true, true), AdultGateState.migrateFromLegacy(true))
        assertEquals(AdultGateState(false, false), AdultGateState.migrateFromLegacy(false))
        assertEquals(AdultGateState(true, true), AdultGateState.fromBackup(null, null, null, true))
        assertEquals(AdultGateState(false, false), AdultGateState.fromBackup(null, null, null, false))
    }

    @Test
    fun iosLegacySubSwitchesOnlyInferMasterAndDoNotBecomeActiveFeatures() {
        val oldIosBackup = AdultGateState.fromBackup(
            homePrefsAdultChannels = true,
            homePrefsAdultManga = false,
            homePrefsAdultMaster = null,
            adultUnlocked = false,
        )
        assertEquals(AdultGateState(master = true, huangguo = false), oldIosBackup)
        assertFalse(oldIosBackup.showHuangguo)

        val allOff = AdultGateState.fromBackup(
            homePrefsAdultChannels = false,
            homePrefsAdultManga = false,
            homePrefsAdultMaster = null,
            adultUnlocked = false,
        )
        assertEquals(AdultGateState.allOff(), allOff)
    }

    @Test
    fun currentBackupRoundTripsMasterAndHuangguoOnly() {
        val original = AdultGateState(master = true, huangguo = false)
        val encoded = original.encodeForExport()

        assertFalse(encoded.adultUnlocked)
        assertTrue(encoded.adultMaster)
        assertEquals(
            original,
            AdultGateState.fromBackup(
                homePrefsAdultChannels = null,
                homePrefsAdultManga = null,
                homePrefsAdultMaster = encoded.adultMaster,
                adultUnlocked = encoded.adultUnlocked,
            ),
        )
    }
}
