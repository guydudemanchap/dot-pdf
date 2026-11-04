package app.dottools.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

enum class Tick { ACCENT, BEAT, SUB }

enum class ClickSound(val title: String) { CLICK("Click"), WOOD("Wood"), SILENT("Silent") }

/**
 * Where each metronome tick falls, in audio frames. Positions are kept as doubles and only rounded
 * when written, so a tempo like 61 BPM never drifts, however long it plays.
 */
class BeatClock(private val sampleRate: Int) {
    var bpm = 120.0
        private set
    var beatsPerBar = 4
        private set
    var subdivision = 1
        private set

    private var next = 0.0
    private var index = 0L

    private val interval: Double get() = sampleRate * 60.0 / bpm / subdivision

    fun start(atFrame: Long, bpm: Double, beatsPerBar: Int, subdivision: Int) {
        this.bpm = bpm.coerceIn(MIN_BPM, MAX_BPM)
        this.beatsPerBar = beatsPerBar.coerceIn(1, 16)
        this.subdivision = subdivision.coerceIn(1, 4)
        next = atFrame.toDouble()
        index = 0
    }

    /** New tempo, keeping the beat's phase: the next tick moves to last tick + new interval. */
    fun retempo(bpm: Double, nowFrame: Long) {
        val b = bpm.coerceIn(MIN_BPM, MAX_BPM)
        if (b == this.bpm) return
        val last = next - interval
        this.bpm = b
        next = maxOf(last + interval, nowFrame.toDouble())
    }

    /** New meter or subdivision: a fresh bar starts on the next beat. */
    fun repattern(beatsPerBar: Int, subdivision: Int) {
        val beats = beatsPerBar.coerceIn(1, 16)
        val sub = subdivision.coerceIn(1, 4)
        if (beats == this.beatsPerBar && sub == this.subdivision) return
        val current = this.subdivision
        val into = (index % current).toInt()
        val pending = if (into == 0) 0 else current - into
        next += pending * interval
        this.beatsPerBar = beats
        this.subdivision = sub
        index = 0
    }

    /** Calls [emit] for every tick in frames [start, start + count), with its offset in the block. */
    fun ticksIn(start: Long, count: Int, emit: (offset: Int, tick: Tick, beatInBar: Int) -> Unit) {
        val end = (start + count).toDouble()
        while (next < end) {
            val offset = (floor(next) - start).toInt().coerceIn(0, count - 1)
            val sub = (index % subdivision).toInt()
            val beat = index / subdivision
            val inBar = (beat % beatsPerBar).toInt()
            val kind = when {
                sub != 0 -> Tick.SUB
                inBar == 0 && beatsPerBar > 1 -> Tick.ACCENT
                else -> Tick.BEAT
            }
            emit(offset, kind, inBar)
            index++
            next += interval
        }
    }

    companion object {
        const val MIN_BPM = 20.0
        const val MAX_BPM = 300.0

        fun tempoName(bpm: Int): String = when {
            bpm < 40 -> "Grave"
            bpm < 60 -> "Largo"
            bpm < 66 -> "Larghetto"
            bpm < 76 -> "Adagio"
            bpm < 108 -> "Andante"
            bpm < 120 -> "Moderato"
            bpm < 156 -> "Allegro"
            bpm < 176 -> "Vivace"
            bpm < 200 -> "Presto"
            else -> "Prestissimo"
        }
    }
}

/** Tap the beat a few times; the tempo is the average gap. A pause of two seconds starts over. */
class TapTempo(private val keep: Int = 6, private val resetMs: Long = 2000) {
    private val taps = ArrayDeque<Long>()

    fun tap(nowMs: Long): Double? {
        if (taps.isNotEmpty() && (nowMs - taps.last() > resetMs || nowMs <= taps.last())) taps.clear()
        taps.addLast(nowMs)
        while (taps.size > keep) taps.removeFirst()
        if (taps.size < 2) return null
        val gap = (taps.last() - taps.first()).toDouble() / (taps.size - 1)
        if (gap <= 0) return null
        return (60_000.0 / gap).coerceIn(BeatClock.MIN_BPM, BeatClock.MAX_BPM)
    }

    val count: Int get() = taps.size
}

/** Short, soft-edged clicks made on the phone, so they start and end without a pop. */
object ClickSynth {
    fun render(sound: ClickSound, tick: Tick, sampleRate: Int): FloatArray {
        val seconds = 0.045
        val n = (sampleRate * seconds).toInt()
        val out = FloatArray(n)
        if (sound == ClickSound.SILENT) return out
        val amp = when (tick) {
            Tick.ACCENT -> 0.9
            Tick.BEAT -> 0.62
            Tick.SUB -> 0.34
        }
        val attack = 0.0006 * sampleRate
        var seed = 0x2545F491L
        var peak = 0.0
        val raw = DoubleArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / sampleRate
            val env = if (i < attack) i / attack else 1.0
            val v = when (sound) {
                ClickSound.CLICK -> {
                    val f = when (tick) {
                        Tick.ACCENT -> 2600.0
                        Tick.BEAT -> 1900.0
                        Tick.SUB -> 1300.0
                    }
                    sin(2 * PI * f * t) * exp(-t / 0.006)
                }
                ClickSound.WOOD -> {
                    val f = when (tick) {
                        Tick.ACCENT -> 1150.0
                        Tick.BEAT -> 880.0
                        Tick.SUB -> 700.0
                    }
                    seed = (seed * 6364136223846793005L + 1442695040888963407L)
                    val noise = ((seed ushr 33).toDouble() / (1L shl 31) - 0.5) * 2.0
                    0.75 * sin(2 * PI * f * t) * exp(-t / 0.011) +
                        0.35 * sin(2 * PI * f * 2.31 * t) * exp(-t / 0.004) +
                        0.25 * noise * exp(-t / 0.0015)
                }
                ClickSound.SILENT -> 0.0
            }
            // A raised-cosine tail guarantees the last samples reach zero.
            val tail = if (i > n * 0.8) 0.5 * (1 + kotlin.math.cos(PI * (i - n * 0.8) / (n * 0.2))) else 1.0
            raw[i] = v * env * tail
            peak = maxOf(peak, abs(raw[i]))
        }
        val scale = if (peak > 0) amp / peak else 0.0
        for (i in 0 until n) out[i] = (raw[i] * scale).toFloat()
        return out
    }
}

/** Stopwatch and timer text. */
object TimeText {
    /** 83 456 ms → ("01:23", ".45"); over an hour → ("1:02:03", ".4"). */
    fun stopwatch(ms: Long): Pair<String, String> {
        val t = maxOf(0L, ms)
        val h = t / 3_600_000
        val m = (t / 60_000) % 60
        val s = (t / 1000) % 60
        return if (h > 0) {
            "$h:${two(m)}:${two(s)}" to ".${(t / 100) % 10}"
        } else {
            "${two(m)}:${two(s)}" to ".${two((t / 10) % 100)}"
        }
    }

    /** Counts down in whole seconds, rounded up, so it reads 00:00 exactly when it ends. */
    fun countdown(ms: Long): String {
        val secs = (maxOf(0L, ms) + 999) / 1000
        val h = secs / 3600
        val m = (secs / 60) % 60
        val s = secs % 60
        return if (h > 0) "$h:${two(m)}:${two(s)}" else "${two(m)}:${two(s)}"
    }

    /** Short form for a tile: "5 min", "1 h 30 min", "45 s". */
    fun short(ms: Long): String {
        val secs = (maxOf(0L, ms) + 999) / 1000
        val h = secs / 3600
        val m = (secs / 60) % 60
        val s = secs % 60
        return when {
            h > 0 && m > 0 -> "$h h $m min"
            h > 0 -> "$h h"
            m > 0 && s > 0 -> "$m min $s s"
            m > 0 -> "$m min"
            else -> "$s s"
        }
    }

    private fun two(v: Long) = v.toString().padStart(2, '0')

    /** Indices of the fastest and slowest laps, once there are two or more. */
    fun lapExtremes(laps: List<Long>): Pair<Int, Int>? {
        if (laps.size < 2) return null
        var fast = 0
        var slow = 0
        for (i in laps.indices) {
            if (laps[i] < laps[fast]) fast = i
            if (laps[i] > laps[slow]) slow = i
        }
        return if (fast == slow) null else fast to slow
    }
}
