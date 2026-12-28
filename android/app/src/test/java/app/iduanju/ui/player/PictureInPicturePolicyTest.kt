package app.iduanju.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureInPicturePolicyTest {
    @Test
    fun disabledModeBlocksAutomaticEntryEvenWhilePlaying() {
        assertFalse(shouldEnterPictureInPicture(enabled = false, automatic = true, playing = true))
        assertFalse(shouldEnterPictureInPicture(enabled = false, automatic = true, playing = false))
    }

    @Test
    fun disabledModeCannotBeBypassedByThePlayerButton() {
        assertFalse(shouldEnterPictureInPicture(enabled = false, automatic = false, playing = true))
        assertFalse(shouldEnterPictureInPicture(enabled = false, automatic = false, playing = false))
    }

    @Test
    fun automaticEntryRequiresBothOptInAndActivePlayback() {
        assertTrue(shouldEnterPictureInPicture(enabled = true, automatic = true, playing = true))
        assertFalse(shouldEnterPictureInPicture(enabled = true, automatic = true, playing = false))
    }

    @Test
    fun optedInManualEntryStillAllowsAPausedVideo() {
        assertTrue(shouldEnterPictureInPicture(enabled = true, automatic = false, playing = true))
        assertTrue(shouldEnterPictureInPicture(enabled = true, automatic = false, playing = false))
    }
}
