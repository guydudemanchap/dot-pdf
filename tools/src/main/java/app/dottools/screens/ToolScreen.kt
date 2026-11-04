package app.dottools.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.dottools.data.ToolId
import app.dottools.tools.ToolContent
import app.dottools.tools.ToolEnv
import app.dottools.ui.LocalPalette
import app.dottools.ui.ScreenHeader

@Composable
fun ToolScreen(id: ToolId, onBack: () -> Unit, requestPermissions: (Array<String>) -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxSize().background(p.bg).statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader(id.title, onBack)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            ToolContent(id, ToolEnv(compact = false, edgeOnRight = false, requestPermissions = requestPermissions))
        }
    }
}
