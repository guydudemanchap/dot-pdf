package app.dotpdf

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import app.dotpdf.screens.DotApp
import app.dotpdf.ui.DotTheme
import kotlinx.coroutines.flow.MutableStateFlow

class DotActivity : ComponentActivity() {
    private val incoming = MutableStateFlow<Uri?>(null)
    private val scanRequested = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
        setContent {
            DotTheme {
                DotApp(
                    incoming = incoming,
                    onIncomingHandled = { incoming.value = null },
                    scanRequested = scanRequested,
                    onScanHandled = { scanRequested.value = false },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if (intent?.action == ACTION_SCAN) {
            scanRequested.value = true
            return
        }
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        if (uri != null) incoming.value = uri
    }

    companion object {
        const val ACTION_SCAN = "app.dotpdf.action.SCAN"
    }
}
