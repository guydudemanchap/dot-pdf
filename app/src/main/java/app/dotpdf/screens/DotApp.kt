package app.dotpdf.screens

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.dotpdf.DotApplication
import app.dotpdf.ui.BusyOverlay
import app.dotpdf.ui.Dot
import app.dotpdf.ui.Toaster
import kotlinx.coroutines.flow.StateFlow

sealed interface Route {
    data object Home : Route
    data class Reader(val id: String) : Route
    data class Merge(val uris: List<Uri>) : Route
}

@Composable
fun DotApp(
    incoming: StateFlow<Uri?>,
    onIncomingHandled: () -> Unit,
    scanRequested: StateFlow<Boolean>,
    onScanHandled: () -> Unit,
) {
    val lib = DotApplication.library
    var route by remember { mutableStateOf<Route>(Route.Home) }
    var busy by remember { mutableStateOf<String?>(null) }
    val pending by incoming.collectAsState()
    val pendingScan by scanRequested.collectAsState()

    // A PDF opened from another app: copy it in and show it.
    LaunchedEffect(pending) {
        val uri = pending ?: return@LaunchedEffect
        onIncomingHandled()
        busy = "Opening"
        try {
            val entry = lib.importUri(uri)
            route = Route.Reader(entry.id)
        } catch (_: Exception) {
            Toaster.show("That file couldn’t be opened.")
        }
        busy = null
    }

    LaunchedEffect(pendingScan) {
        if (pendingScan && route != Route.Home) {
            route = Route.Home
        }
    }

    Box(Modifier.fillMaxSize().background(Dot.Bg)) {
        when (val r = route) {
            Route.Home -> HomeScreen(
                onOpen = { route = Route.Reader(it) },
                onMerge = { route = Route.Merge(it) },
                setBusy = { busy = it },
                autoScan = pendingScan,
                onAutoScanConsumed = onScanHandled,
            )
            is Route.Reader -> key(r.id) {
                ReaderScreen(
                    id = r.id,
                    onBack = { route = Route.Home },
                    onOpenDoc = { route = Route.Reader(it) },
                    setBusy = { busy = it },
                )
            }
            is Route.Merge -> MergeScreen(
                initial = r.uris,
                onBack = { route = Route.Home },
                onDone = { route = Route.Reader(it) },
                setBusy = { busy = it },
            )
        }
        Toaster.Host(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 120.dp))
        BusyOverlay(busy)
    }
}
