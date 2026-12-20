package app.iduanju.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LocalQrCodeTest {
    @Test
    fun encodesPluginAndLanLoginUrlsUpToVersionTen() {
        val pluginLoginUrl = "https://hongguoduanju.com/account/login?token=" + "x".repeat(150)
        val localLanUrl = "http://192.168.1.20:8848/config?token=" + "y".repeat(80)

        assertNotNull(LocalQrCode.encodeMatrix("https://example.com/short"))
        assertNotNull(LocalQrCode.encodeMatrix(pluginLoginUrl))
        assertNotNull(LocalQrCode.encodeMatrix(localLanUrl))
        assertNull(LocalQrCode.encodeMatrix("a".repeat(272)))
    }

    @Test
    fun matrixSizesMatchEncodedVersionCapacity() {
        assertEquals(33, LocalQrCode.encodeMatrix("https://music.example/login?code=short")!!.size)
        assertEquals(57, LocalQrCode.encodeMatrix("https://example.com/" + "a".repeat(240))!!.size)
    }
}
