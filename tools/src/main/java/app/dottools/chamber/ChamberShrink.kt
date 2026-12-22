package app.dottools.chamber

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dottools.ui.Body
import app.dottools.ui.DotButton
import app.dottools.ui.DotSlider
import app.dottools.ui.HoldButton
import app.dottools.ui.Icons
import app.dottools.ui.Label
import app.dottools.ui.LocalPalette
import app.dottools.ui.Num
import app.dottools.ui.ScreenHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Making one or more sealed videos smaller. A slider picks how far, from "can't tell" to
 * "smallest", and the sizes before and after are shown before anything is changed.
 */
@Composable
internal fun ShrinkPage(ids: List<String>, onDone: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val videos = remember(ids) {
        val all = Chamber.items.value
        ids.mapNotNull { id -> all.firstOrNull { it.id == id && it.kind == Chamber.Kind.VIDEO } }
    }
    val facts by produceState<List<Pair<Chamber.Item, Shrink.Facts>>?>(null, videos) {
        value = withContext(Dispatchers.IO) { videos.mapNotNull { v -> Shrink.facts(v)?.let { v to it } } }
    }
    var level by remember { mutableStateOf(Shrink.Level.CANT_TELL) }
    var working by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var which by remember { mutableIntStateOf(0) }
    var count by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }
    val (said, say) = rememberSaid()

    // A long video takes a while: the screen stays on, and leaving still locks and stops it.
    DisposableEffect(working) {
        view.keepScreenOn = working
        onDispose { view.keepScreenOn = false }
    }
    fun back() {
        if (working) job?.cancel() else onDone()
    }
    BackHandler { back() }

    val known = facts
    val plans = known?.map { (v, f) -> v to Shrink.plan(f, level) }
    val now = videos.sumOf { it.size }
    val after = plans?.sumOf { (v, plan) -> if (plan.worth) plan.estimate else v.size }
    val worth = plans?.any { it.second.worth } == true

    fun start() {
        if (Build.VERSION.SDK_INT < 30) return
        val todo = plans?.filter { it.second.worth }?.map { it.first } ?: return
        val chosen = level
        job = scope.launch {
            working = true
            count = todo.size
            var saved = 0L
            var shrunk = 0
            var failed = 0
            try {
                todo.forEachIndexed { i, v ->
                    which = i
                    progress = 0f
                    val made = try {
                        Shrink.run(context, v, chosen) { progress = it }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (Chamber.qa) android.util.Log.w("DotShrink", "shrink failed", e)
                        null
                    }
                    if (made != null) {
                        saved += v.size - made.size
                        shrunk++
                    } else {
                        failed++
                    }
                }
                Chamber.notice.value = when {
                    shrunk == 0 -> "Couldn't shrink ${if (todo.size == 1) "it" else "them"}"
                    failed > 0 -> "Saved ${sizeText(saved)} · $failed couldn't be"
                    else -> "Saved ${sizeText(saved)}"
                }
                working = false
                onDone()
            } catch (e: CancellationException) {
                working = false
                if (Chamber.session.value != null) {
                    say(if (shrunk > 0) "Stopped · saved ${sizeText(saved)}" else "Stopped · nothing changed")
                }
                throw e
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Shrink", onBack = { back() })
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            Label(if (videos.size == 1) videos[0].name else "${videos.size} videos")
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Num(sizeText(now), 30.sp, color = p.muted)
                Spacer(Modifier.width(12.dp))
                Icon(Icons.Next, null, tint = p.muted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(12.dp))
                Num(if (after == null) "···" else sizeText(after), 30.sp, color = if (worth) p.accent else p.muted)
            }
            Spacer(Modifier.height(8.dp))
            Label(
                when {
                    known == null -> "Measuring"
                    known.isEmpty() -> "Can't read this video"
                    !worth -> "Already small · nothing to gain here"
                    else -> "About ${sizeText(now - (after ?: now))} less"
                },
                color = if (worth) p.fg else p.muted,
            )

            Spacer(Modifier.height(40.dp))
            Label(level.label, color = p.fg, size = 14.sp)
            Spacer(Modifier.height(4.dp))
            Body(level.line, color = p.muted, size = 14.sp)
            Spacer(Modifier.height(16.dp))
            val last = Shrink.Level.entries.lastIndex
            DotSlider(
                value = level.ordinal.toFloat() / last,
                onChange = { if (!working) level = Shrink.Level.entries[(it * last).roundToInt().coerceIn(0, last)] },
                steps = last,
                description = "How much smaller",
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Shrink.Level.entries.forEach { l ->
                    Label(
                        l.label,
                        Modifier.clip(CircleShape).clickable(enabled = !working) { level = l }.padding(vertical = 8.dp, horizontal = 2.dp),
                        color = if (l == level) p.accent else p.muted,
                        size = 9.sp,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }

        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (said != null) Label(said, color = p.accent)
            if (working) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Num("${(progress * 100).roundToInt()}%", 34.sp)
                    Spacer(Modifier.width(10.dp))
                    Label(if (count > 1) "Shrinking ${which + 1} of $count" else "Shrinking", Modifier.padding(bottom = 6.dp))
                }
                Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(p.line)) {
                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(3.dp).background(p.accent))
                }
                DotButton("Stop", Modifier.fillMaxWidth()) { job?.cancel() }
            } else {
                Body("The smaller one takes the original's place. This can't be undone.", color = p.muted, size = 13.sp)
                HoldButton("Hold to shrink", Modifier.fillMaxWidth(), enabled = worth) { start() }
            }
        }
    }
}
