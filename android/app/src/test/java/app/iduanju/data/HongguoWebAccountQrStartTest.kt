package app.iduanju.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HongguoWebAccountQrStartTest {
    @Test
    fun buildsTheSamePassportQrStartRequestAsTheBuiltinPlugin() {
        val url = HongguoWebAccount.buildQrStartUrl()
        assertTrue(url.startsWith("https://hongguoduanju.com/passport/web/get_qrcode/?"))
        assertTrue(url.contains("aid=513755"))
        assertTrue(url.contains("passport_jssdk_version=3.4.10"))
        assertTrue(url.contains("account_sdk_source=web"))
        assertTrue(url.contains("next=https%3A%2F%2Fhongguoduanju.com%2F"))
        assertTrue(HongguoWebAccount.buildCheckQrUrl(null, "token")!!.contains("passport_jssdk_version=3.4.10"))
    }

    @Test
    fun parsesNativeQrImageAndQrUrlResponses() {
        val image = HongguoWebAccount.parseQrStartResponse(
            """{"data":{"token":"session-token","qrcode":"image-data"}}""",
        )
        val url = HongguoWebAccount.parseQrStartResponse(
            """{"data":{"token":"url-token","qrcode_index_url":"https://hongguoduanju.com/login?token=url-token"}}""",
        )
        assertEquals("session-token", image?.token)
        assertEquals("image-data", image?.image)
        assertEquals(180, image?.expiresIn)
        assertEquals("url-token", url?.token)
        assertEquals("https://hongguoduanju.com/login?token=url-token", url?.qrUrl)
    }

    @Test
    fun rejectsQrResponsesWithoutTokenOrPayload() {
        assertNull(HongguoWebAccount.parseQrStartResponse("not-json"))
        assertNull(HongguoWebAccount.parseQrStartResponse("""{"data":{"qrcode":"image-data"}}"""))
        assertNull(HongguoWebAccount.parseQrStartResponse("""{"data":{"token":""}}"""))
    }
}
