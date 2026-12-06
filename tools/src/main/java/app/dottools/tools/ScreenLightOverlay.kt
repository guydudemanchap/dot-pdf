package app.dottools.tools

import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.dottools.ui.DotButton
import app.dottools.ui.Label
import app.dottools.ui.Touch
import app.dottools.ui.findActivity
import app.dottools.ui.haptics

enum class ScreenLightColor { WHITE, RED }

/**
 * Full-screen White (softbox) and Night-Vision Red (dark-adaptation safe) AMOLED light.
 * Drives Nothing Phone (4a)'s 1,549-nit display at max window brightness, hides system bars
 * edge-to-edge so the entire front glass illuminates, and restores brightness & bars on exit.
 */
@Composable
fun ScreenLightOverlay(
    initialColor: ScreenLightColor,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val haptic = haptics()
    var colorMode by remember { mutableStateOf(initialColor) }
    var dim by remember { mutableFloatStateOf(1f) }

    DisposableEffect(view) {
        val window = context.findActivity()?.window
        val prevBrightness = window?.attributes?.screenBrightness ?: -1f
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        window?.let {
            it.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val lp = it.attributes
            lp.screenBrightness = dim.coerceIn(0.05f, 1f)
            it.attributes = lp
        }
        controller?.let {
            it.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            window?.let {
                it.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                val lp = it.attributes
                lp.screenBrightness = prevBrightness
                it.attributes = lp
            }
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    LaunchedEffect(dim) {
        val window = context.findActivity()?.window ?: return@LaunchedEffect
        val lp = window.attributes
        lp.screenBrightness = dim.coerceIn(0.05f, 1f)
        window.attributes = lp
    }

    val fill = when (colorMode) {
        ScreenLightColor.WHITE -> Color(dim, dim, dim, 1f)
        // Pure deep red preserves scotopic dark adaptation and cuts OLED power ~65%
        ScreenLightColor.RED -> Color(0.15f + dim * 0.85f, 0.02f, 0.04f, 1f)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(fill)
            .pointerInput(Unit) {
                detectVerticalDragGestures { _, dragAmount ->
                    dim = (dim - dragAmount / size.height).coerceIn(0.1f, 1f)
                }
            }
            .displayCutoutPadding()
            .padding(horizontal = 20.dp, vertical = 24.dp),
    ) {
        Row(
            Modifier.align(Alignment.TopStart),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Label(
                text = "${if (colorMode == ScreenLightColor.WHITE) "WHITE" else "NIGHT RED"} · ${(dim * 100).toInt()}%",
                color = if (colorMode == ScreenLightColor.WHITE && dim > 0.5f) Color.Black else Color.White,
            )
        }

        DotButton(
            text = "Exit",
            modifier = Modifier.align(Alignment.TopEnd),
            onClick = {
                haptic(Touch.CLICK)
                onClose()
            },
        )

        Row(
            Modifier.align(Alignment.BottomCenter),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DotButton(
                text = "White",
                primary = colorMode == ScreenLightColor.WHITE,
                onClick = { colorMode = ScreenLightColor.WHITE },
            )
            DotButton(
                text = "Night Red",
                primary = colorMode == ScreenLightColor.RED,
                onClick = { colorMode = ScreenLightColor.RED },
            )
        }
    }
}
