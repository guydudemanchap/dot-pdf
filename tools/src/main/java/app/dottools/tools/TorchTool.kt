package app.dottools.tools

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.data.Rings
import app.dottools.sensors.Torch
import app.dottools.ui.Body
import app.dottools.ui.DotButton
import app.dottools.ui.DotSlider
import app.dottools.ui.Haptics
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.LocalStyle
import app.dottools.ui.Touch
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun TorchTool(env: ToolEnv) {
    val p = LocalPalette.current
    val s = LocalStyle.current
    val view = LocalView.current
    val on by Torch.on.collectAsState()
    val level by Torch.level.collectAsState()
    val sos by Torch.sos.collectAsState()

    if (!Torch.available) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Body("This phone doesn't let apps use the flash right now. Close the camera if it's open.", color = p.muted, size = 14.sp)
        }
        return
    }

    val lit = on || sos
    val glow by animateColorAsState(if (lit) p.accent else p.raise, label = "glow")
    val press by animateFloatAsState(if (lit) 1f else 0.94f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "press")
    val ringColor = if (lit) p.accent else p.dim

    Column(
        Modifier.fillMaxSize().padding(horizontal = if (env.compact) 16.dp else 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(if (env.compact) 14.dp else 24.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .widthIn(max = if (env.compact) 170.dp else 280.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .scale(press)
                .clip(CircleShape)
                .toggleable(value = lit, role = Role.Switch) {
                    Haptics.play(view, if (lit) Touch.CLICK else Touch.CONFIRM)
                    if (sos) Torch.stopSos() else Torch.toggle()
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val c = center
                val r = size.minDimension / 2f
                drawCircle(glow.copy(alpha = if (lit) 0.18f else 1f), r * 0.86f, c)
                val count = 48
                for (i in 0 until count) {
                    val a = Math.toRadians(i * 360.0 / count - 90)
                    val pt = Offset(c.x + r * 0.95f * cos(a).toFloat(), c.y + r * 0.95f * sin(a).toFloat())
                    if (s.rings == Rings.DOTS) {
                        drawCircle(ringColor, r * 0.018f, pt)
                    } else {
                        val inner = Offset(c.x + r * 0.9f * cos(a).toFloat(), c.y + r * 0.9f * sin(a).toFloat())
                        drawLine(ringColor, inner, pt, strokeWidth = r * 0.012f)
                    }
                }
                drawCircle(if (lit) p.accent else p.surface, r * 0.62f, c)
            }
            Icon(Icons.Power, if (lit) "Turn torch off" else "Turn torch on", tint = if (lit) p.onAccent else p.fg, modifier = Modifier.size(if (env.compact) 34.dp else 48.dp))
        }
        Label(
            when {
                sos -> "SOS · TAP TO STOP"
                on -> "ON"
                else -> "OFF"
            },
            color = if (lit) p.accent else p.muted,
            size = 13.sp,
        )
        if (Torch.maxLevel > 1) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("BRIGHTNESS · ${level} OF ${Torch.maxLevel}")
                val steps = (Torch.maxLevel - 1).coerceAtLeast(1)
                DotSlider(
                    value = (level - 1f) / steps,
                    onChange = { f -> Torch.setLevel(1 + (f * steps).roundToInt()) },
                    steps = steps,
                    description = "Torch brightness",
                )
            }
        }
        DotButton(
            if (sos) "Stop SOS" else "SOS signal",
            Modifier.fillMaxWidth(),
            primary = sos,
            touch = Touch.PRESS,
        ) { if (sos) Torch.stopSos() else Torch.startSos() }
    }
}
