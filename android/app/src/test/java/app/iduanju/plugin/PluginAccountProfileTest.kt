package app.iduanju.plugin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginAccountProfileTest {
    @Test
    fun favoriteBatchSurvivesProfileRefreshButStopsOnAccountChange() {
        val account = PluginAccountProfile(id = "1", nickname = "旧昵称")
        assertTrue(account.matchesAccount(account.copy(nickname = "新昵称", avatarUrl = "new")))
        assertFalse(account.matchesAccount(account.copy(id = "2")))
        assertFalse(account.matchesAccount(null))

        val anonymous = account.copy(id = "")
        assertTrue(anonymous.matchesAccount(anonymous.copy()))
        assertFalse(anonymous.matchesAccount(anonymous.copy(nickname = "其他用户")))
        assertFalse(anonymous.matchesAccount(account))
    }
}
