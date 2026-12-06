package app.dottools.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.dottools.data.ToolId
import app.dottools.tools.ToolContent
import app.dottools.tools.ToolEnv
import app.dottools.ui.FullScreenOverlayHost
import app.dottools.ui.ImmersiveSystemBars
import app.dottools.ui.LocalFullScreenOverlay
import app.dottools.ui.LocalPalette
import app.dottools.ui.LocalStyle
import app.dottools.ui.ScreenHeader

private val ImmersiveTools = setOf(ToolId.RULER, ToolId.LEVEL, ToolId.COMPASS, ToolId.SUN, ToolId.TRAIL)

@Composable
fun ToolScreen(id: ToolId, onBack: () -> Unit, requestPermissions: (Array<String>) -> Unit) {
    val p = LocalPalette.current
    val style = LocalStyle.current
    val immersive = style.fullScreenTools && id in ImmersiveTools
    val overlayHost = remember(id) { FullScreenOverlayHost() }

    if (immersive) ImmersiveSystemBars(active = true)

    CompositionLocalProvider(LocalFullScreenOverlay provides overlayHost) {
        Box(Modifier.fillMaxSize().background(p.bg)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (immersive) Modifier.displayCutoutPadding()
                        else Modifier.statusBarsPadding().navigationBarsPadding(),
                    ),
            ) {
                ScreenHeader(id.title, onBack)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    ToolContent(id, ToolEnv(compact = false, edgeOnRight = false, requestPermissions = requestPermissions))
                }
            }
            overlayHost.content?.invoke()
        }
    }
}
