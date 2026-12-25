package app.iduanju.core

import app.iduanju.core.hls.HLSLocal
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HLSLocalTest {
    private val base = URI("https://example.org/path/master.m3u8")

    @Test fun peakBandwidthWinsInEitherAttributeOrder() {
        for (first in listOf("AVERAGE-BANDWIDTH=1200,BANDWIDTH=5000", "BANDWIDTH=5000,AVERAGE-BANDWIDTH=1200")) {
            val text = "#EXTM3U\n#EXT-X-STREAM-INF:$first\nhigh.m3u8\n" +
                "#EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=2000,BANDWIDTH=3000\nlow.m3u8"
            assertEquals("https://example.org/path/high.m3u8", HLSLocal.bestVariant(text, base))
        }
    }

    @Test fun quotedValuesAndSimilarKeysCannotSupplyBandwidth() {
        val text = """
            #EXTM3U
            #EXT-X-STREAM-INF:NAME="primary,BANDWIDTH=9900",BANDWIDTH=200
            low.m3u8
            #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=8800
            average.m3u8
            #EXT-X-STREAM-INF:CODECS="avc1,mp4a",bandwidth=500
            # comment

            ../first.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=500
            tied.m3u8
        """.trimIndent()
        assertEquals("https://example.org/first.m3u8", HLSLocal.bestVariant(text, base))
        assertNull(HLSLocal.bestVariant("#EXTM3U\n#EXTINF:5,\na.ts", base))
    }

    @Test fun nestedMasterVisitsEachPlaylistOnceAndResolvesRelativeMedia() {
        val fetched = mutableListOf<String>()
        val output = HLSLocal.prepare(base.toString()) { url ->
            fetched.add(url)
            when (fetched.size) {
                1 -> "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nsub/one.m3u8"
                2 -> "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2\ntwo.m3u8"
                else -> "#EXTM3U\n#EXTINF:5,\na.ts\n#EXT-X-ENDLIST"
            }
        }
        assertEquals(listOf(base.toString(), "https://example.org/path/sub/one.m3u8", "https://example.org/path/sub/two.m3u8"), fetched)
        assertEquals("#EXTM3U\n#EXTINF:5,\nhttps://example.org/path/sub/a.ts\n#EXT-X-ENDLIST", output.text)
    }
}
