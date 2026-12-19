package app.iduanju.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeFmtTest {
    @Test
    fun compactCountKeepsTheDisplayedUnits() {
        assertEquals("9999", HomeFmt.count(9999))
        assertEquals("1.0万", HomeFmt.count(10_000))
        assertEquals("1.5万", HomeFmt.count(14_999))
        assertEquals("1.0亿", HomeFmt.count(100_000_000))
    }
}
