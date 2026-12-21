package app.iduanju.core.adult

/** 成人视频与黄果显示总闸。 */
data class AdultGateState(
    val master: Boolean,
    val huangguo: Boolean,
) {
    val showHuangguo: Boolean get() = master && huangguo

    fun encodeForExport(): BackupEncoding = BackupEncoding(
        adultUnlocked = huangguo,
        adultMaster = master,
    )

    companion object {
        fun allOff(): AdultGateState = AdultGateState(master = false, huangguo = false)

        /** Old Android backups used adultUnlocked as the master switch. */
        fun migrateFromLegacy(master: Boolean): AdultGateState =
            AdultGateState(master = master, huangguo = master)

        /**
         * Decode current and legacy backups. The removed channel and manga keys are read only to
         * infer the master switch in older iOS backups. New backups only write adultMaster and
         * adultUnlocked, where adultUnlocked keeps its iOS meaning of the Huangguo switch.
         */
        fun fromBackup(
            homePrefsAdultChannels: Boolean?,
            homePrefsAdultManga: Boolean?,
            homePrefsAdultMaster: Boolean?,
            adultUnlocked: Boolean?,
        ): AdultGateState {
            val hasNewKeys = homePrefsAdultChannels != null || homePrefsAdultManga != null ||
                homePrefsAdultMaster != null
            if (!hasNewKeys) return migrateFromLegacy(adultUnlocked ?: false)

            val master = homePrefsAdultMaster
                ?: (homePrefsAdultChannels == true || homePrefsAdultManga == true || adultUnlocked == true)
            return AdultGateState(master = master, huangguo = adultUnlocked ?: false)
        }
    }
}

data class BackupEncoding(
    val adultUnlocked: Boolean,
    val adultMaster: Boolean,
)
