package app.iduanju.ui.profile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.ui.components.dsCard
import app.iduanju.ui.theme.IdjThemeColors

/** iOS LicensesView (我的 → 开源许可), Android libraries + the shared ports. */
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    SettingsListPage("开源许可", onBack, spacing = 14.dp) {
        license("MangaDex API", null, "MangaDex API 仅请求全年龄 / 轻度分级内容。")
    }
}

/** One card per project, like iOS. */
private fun LazyListScope.license(name: String, license: String?, note: String?) = item(name, "license") {
    val c = IdjThemeColors
    Column(Modifier.fillMaxWidth().dsCard(18.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(name, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        license?.let { Text(it, color = c.secondary, fontSize = 14.sp, lineHeight = 19.sp) }
        note?.let { Text(it, color = c.secondary, fontSize = 12.sp, lineHeight = 17.sp) }
    }
}
