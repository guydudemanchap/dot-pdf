package app.glyph4a.hardware

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Visualizer
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.util.Log
import app.glyph4a.core.GlyphMath
import app.glyph4a.data.AudioChannel
import app.glyph4a.data.BuiltInChime
import app.glyph4a.data.GlyphPrefs
import app.glyph4a.data.SoundMaxDuration
import app.glyph4a.data.SoundSlotConfig
import app.glyph4a.data.SoundSourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Clean semantic acoustic audio engine for Nothing Phone (4a)'s stereo speakers.
 *
 * Acoustic Design Rules (Zero Buzz / Zero Clipping):
 * - 48 kHz Stereo (`CHANNEL_OUT_STEREO`), peak-normalized cleanly to `0.72` (never clips).
 * - Zero `tanh` distortion, zero white-noise bursts, zero inharmonic metallic FM, zero muddy delay loops.
 * - Pure additive acoustics: fundamental sine (`0.78`) + soft 2nd harmonic (`0.16`) + fast-decaying
 *   3rd harmonic (`0.06`), smooth `8 ms` cosine fade-in (zero click), and natural exponential release.
 * - Universal Custom Audio File Import (`.mp3/.wav/.ogg/.m4a`) & System Chime (`RingtoneManager`)
 *   with trim, max duration + `150 ms` fade-out, gain, and "Sync Glyph to Imported Sound".
 *
 * Strict Invariants:
 * - Zero audio on launch, Home, idle, or passive charging climb.
 * - Volume Mirror NEVER plays an end-chime at 0% or 100% (optional 14 ms clean tick only).
 */
object GlyphAudio {
    private const val TAG = "Glyph4aAudio"
    const val SR = 48_000
    const val TARGET_PEAK = 0.72

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val chimeCache = ConcurrentHashMap<BuiltInChime, ShortArray>()

    // Pentatonic frequencies mapped to A1 (top, index 0) .. A6 (bottom, index 5)
    private val PENTATONIC_HZ = doubleArrayOf(587.33, 523.25, 440.0, 392.0, 329.63, 261.63)

    @Volatile private var appContext: Context? = null
    @Volatile private var refRunning = false
    private var refThread: Thread? = null
    private val activeRefTrack = AtomicReference<AudioTrack?>(null)

    private val activeOneShotTrack = AtomicReference<AudioTrack?>(null)
    private val activeMediaPlayer = AtomicReference<MediaPlayer?>(null)
    private val activeEnhancer = AtomicReference<LoudnessEnhancer?>(null)
    private val activeVisualizer = AtomicReference<Visualizer?>(null)
    @Volatile private var mediaJob: Job? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun isBlockedByMuteOrDnd(): Boolean {
        val cfg = GlyphPrefs.config.value
        if (cfg.sfxMuted) return true
        if (cfg.respectDnd && GlyphHaptics.isDndActive()) return true
        return false
    }

    private fun buildAudioAttributes(channel: AudioChannel = GlyphPrefs.config.value.audioChannel): AudioAttributes {
        val usage = when (channel) {
            AudioChannel.MEDIA -> AudioAttributes.USAGE_MEDIA
            AudioChannel.NOTIFICATION -> AudioAttributes.USAGE_NOTIFICATION
            AudioChannel.ALARM -> AudioAttributes.USAGE_ALARM
        }
        val content = when (channel) {
            AudioChannel.MEDIA -> AudioAttributes.CONTENT_TYPE_MUSIC
            AudioChannel.NOTIFICATION, AudioChannel.ALARM -> AudioAttributes.CONTENT_TYPE_SONIFICATION
        }
        return AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(content)
            .build()
    }

    // ------------------------------------------------------------------ Universal Slot Playback

    fun playSlot(
        slot: SoundSlotConfig,
        onSyncHwFrame: ((IntArray) -> Unit)? = null,
        onFinished: (() -> Unit)? = null,
    ) {
        if (slot.isSilent || isBlockedByMuteOrDnd()) {
            onFinished?.invoke()
            return
        }
        when (slot.sourceType) {
            SoundSourceType.BUILT_IN -> {
                playBuiltInChime(slot.chime, slot.gainPct, onFinished)
            }
            SoundSourceType.IMPORTED_FILE, SoundSourceType.SYSTEM_RINGTONE -> {
                val uriStr = slot.customUri
                if (uriStr.isNullOrBlank()) {
                    playBuiltInChime(slot.chime, slot.gainPct, onFinished)
                } else {
                    playCustomUri(slot, Uri.parse(uriStr), onSyncHwFrame, onFinished)
                }
            }
        }
    }

    fun playBuiltInChime(
        chime: BuiltInChime,
        gainPct: Int = 100,
        onFinished: (() -> Unit)? = null,
    ) {
        if (chime == BuiltInChime.SILENT || isBlockedByMuteOrDnd()) {
            onFinished?.invoke()
            return
        }
        scope.launch {
            val baseStereo = chimeCache.getOrPut(chime) { synthesizeChimeStereo(chime) }
            val scaled = applyGainPcm(baseStereo, gainPct)
            playStereoPcm(scaled)
            onFinished?.invoke()
        }
    }

    /** 14 ms subtle clean acoustic tick — ONLY optional audio permitted for Volume Mirror (zero end-chime). */
    fun playMechanicalTick() {
        if (isBlockedByMuteOrDnd()) return
        scope.launch {
            val n = (SR * 0.014).toInt()
            val l = DoubleArray(n)
            val r = DoubleArray(n)
            for (i in 0 until n) {
                val t = i.toDouble() / SR
                val fadeIn = cosineFadeIn(t, 0.0025)
                val env = fadeIn * exp(-t * 220.0)
                val v = cleanTone(680.0, t, 3.0) * env
                l[i] = v
                r[i] = v
            }
            playStereoPcm(normalizeStereo(l, r, peakTarget = 0.45))
        }
    }

    fun playMetronomeClick(accent: Boolean, slot: SoundSlotConfig? = null) {
        if (isBlockedByMuteOrDnd()) return
        if (slot != null && !slot.isSilent && slot.sourceType == SoundSourceType.BUILT_IN) {
            val g = if (accent) slot.gainPct else (slot.gainPct * 0.65f).toInt().coerceIn(20, 150)
            playBuiltInChime(slot.chime, g)
            return
        }
        scope.launch {
            val dur = if (accent) 0.024 else 0.018
            val n = (SR * dur).toInt()
            val hz = if (accent) 880.0 else 560.0
            val l = DoubleArray(n)
            val r = DoubleArray(n)
            for (i in 0 until n) {
                val t = i.toDouble() / SR
                val v = cleanTone(hz, t, 1.0) * cosineFadeIn(t, 0.003) * exp(-t * 160.0)
                l[i] = v
                r[i] = v
            }
            playStereoPcm(normalizeStereo(l, r, peakTarget = if (accent) 0.68 else 0.50))
        }
    }

    fun playPentatonicNote(barIndex: Int, durationSec: Double = 0.24, gainPct: Int = 100) {
        if (isBlockedByMuteOrDnd()) return
        val hz = PENTATONIC_HZ[barIndex.coerceIn(0, 5)]
        scope.launch {
            val n = (SR * durationSec).toInt().coerceAtLeast(512)
            val l = DoubleArray(n)
            val r = DoubleArray(n)
            val pan = (barIndex - 2.5) / 6.0
            val lGain = sqrt(0.5 - pan * 0.30)
            val rGain = sqrt(0.5 + pan * 0.30)
            for (i in 0 until n) {
                val t = i.toDouble() / SR
                val env = cosineFadeIn(t, 0.008) * exp(-t * 11.0)
                val v = cleanTone(hz, t, 1.0) * env
                l[i] = v * lGain
                r[i] = v * rGain
            }
            playStereoPcm(applyGainPcm(normalizeStereo(l, r, TARGET_PEAK), gainPct))
        }
    }

    /** Clean pure sine reference tone for Backplate Tuner (stops immediately on release/stopAll). */
    fun startReferenceTone(hz: Float) {
        stopReferenceTone()
        if (isBlockedByMuteOrDnd()) return
        refRunning = true
        refThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(2048)
            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(buildAudioAttributes(AudioChannel.MEDIA))
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SR)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull() ?: return@Thread
            activeRefTrack.set(track)
            val buf = ShortArray(512)
            var phase = 0.0
            var total = 0L
            try {
                track.play()
                while (refRunning && !isBlockedByMuteOrDnd()) {
                    for (i in buf.indices) {
                        val env = if (total < 384) 0.5 * (1.0 - cos(PI * total / 384.0)) else 1.0
                        phase += hz.toDouble() / SR
                        phase -= floor(phase)
                        buf[i] = (sin(2.0 * PI * phase) * 0.42 * env * Short.MAX_VALUE).toInt().toShort()
                        total++
                    }
                    track.write(buf, 0, buf.size)
                }
            } finally {
                activeRefTrack.set(null)
                runCatching { track.stop(); track.release() }
            }
        }, "glyph4a-ref-tone").apply { isDaemon = true; start() }
    }

    fun stopReferenceTone() {
        refRunning = false
        runCatching { activeRefTrack.get()?.stop() }
        refThread?.let { runCatching { it.join(100) } }
        refThread = null
    }

    fun stopAllPlayback() {
        stopReferenceTone()
        mediaJob?.cancel()
        mediaJob = null
        releaseMediaResources()
        activeOneShotTrack.getAndSet(null)?.let { tr ->
            runCatching { tr.stop(); tr.release() }
        }
    }

    private fun releaseMediaResources() {
        activeVisualizer.getAndSet(null)?.let { v ->
            runCatching { v.enabled = false; v.release() }
        }
        activeEnhancer.getAndSet(null)?.let { e ->
            runCatching { e.enabled = false; e.release() }
        }
        activeMediaPlayer.getAndSet(null)?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop(); mp.release() }
        }
    }

    // ------------------------------------------------------------------ Engine B: Imported Audio & System Chimes

    private fun playCustomUri(
        slot: SoundSlotConfig,
        uri: Uri,
        onSyncHwFrame: ((IntArray) -> Unit)?,
        onFinished: (() -> Unit)?,
    ) {
        val ctx = appContext ?: run {
            onFinished?.invoke()
            return
        }
        mediaJob?.cancel()
        releaseMediaResources()

        mediaJob = scope.launch {
            val envelope: FloatArray? = if (slot.syncGlyphToAudio && onSyncHwFrame != null) {
                extractAudioEnvelope(ctx, uri, slot.trimStartMs, slot.maxDuration.ms)
            } else {
                null
            }

            val mp = runCatching {
                MediaPlayer().apply {
                    setAudioAttributes(buildAudioAttributes())
                    setDataSource(ctx, uri)
                    prepare()
                }
            }.onFailure { err ->
                Log.w(TAG, "Custom audio URI failed to prepare; falling back to built-in chime", err)
            }.getOrNull()

            if (mp == null) {
                playBuiltInChime(slot.chime, slot.gainPct, onFinished)
                return@launch
            }

            activeMediaPlayer.set(mp)
            val baseVol = (slot.gainPct / 100f).coerceIn(0.15f, 1.0f)
            runCatching { mp.setVolume(baseVol, baseVol) }

            if (slot.gainPct > 100) {
                runCatching {
                    val boostMb = ((slot.gainPct - 100) * 12).coerceIn(0, 600)
                    val le = LoudnessEnhancer(mp.audioSessionId).apply {
                        setTargetGain(boostMb)
                        enabled = true
                    }
                    activeEnhancer.set(le)
                }
            }

            var vis: Visualizer? = null
            if (slot.syncGlyphToAudio && onSyncHwFrame != null && envelope == null) {
                vis = runCatching {
                    Visualizer(mp.audioSessionId).apply {
                        captureSize = Visualizer.getCaptureSizeRange()[0].coerceAtLeast(128)
                        enabled = true
                    }
                }.getOrNull()
                activeVisualizer.set(vis)
            }

            val totalFileMs = runCatching { mp.duration.toLong() }.getOrDefault(0L).coerceAtLeast(0L)
            val startMs = slot.trimStartMs.coerceIn(0L, (totalFileMs - 250L).coerceAtLeast(0L))
            if (startMs > 0L) runCatching { mp.seekTo(startMs.toInt()) }

            val capMs = if (slot.maxDuration == SoundMaxDuration.FULL) {
                (totalFileMs - startMs).coerceIn(400L, 20_000L)
            } else {
                val rem = if (totalFileMs > 0L) (totalFileMs - startMs).coerceAtLeast(300L) else slot.maxDuration.ms
                min(slot.maxDuration.ms, rem)
            }
            val fadeMs = 150L
            val waveBuf = ByteArray(vis?.captureSize ?: 128)

            try {
                mp.start()
                val t0 = SystemClock.elapsedRealtime()
                while (isActive && runCatching { mp.isPlaying }.getOrDefault(false)) {
                    val elapsed = SystemClock.elapsedRealtime() - t0
                    if (elapsed >= capMs) break

                    if (capMs > fadeMs && elapsed >= capMs - fadeMs) {
                        val remain = (capMs - elapsed).coerceAtLeast(0L).toFloat() / fadeMs
                        val v = (baseVol * remain).coerceIn(0f, 1f)
                        runCatching { mp.setVolume(v, v) }
                    }

                    if (slot.syncGlyphToAudio && onSyncHwFrame != null) {
                        val amp = when {
                            envelope != null && envelope.isNotEmpty() -> {
                                val idx = ((elapsed / 33L).toInt()).coerceIn(0, envelope.lastIndex)
                                envelope[idx]
                            }
                            vis != null -> {
                                val ok = runCatching { vis.getWaveForm(waveBuf) == Visualizer.SUCCESS }.getOrDefault(false)
                                if (ok) {
                                    var sumSq = 0.0
                                    for (b in waveBuf) {
                                        val centered = ((b.toInt() and 0xFF) - 128) / 128.0
                                        sumSq += centered * centered
                                    }
                                    (sqrt(sumSq / waveBuf.size).toFloat() * 3.2f).coerceIn(0f, 1f)
                                } else {
                                    0.35f
                                }
                            }
                            else -> 0.45f
                        }
                        onSyncHwFrame(amplitudeToSyncedHwFrame(amp, elapsed / 1000f))
                    }
                    delay(33L)
                }
            } finally {
                releaseMediaResources()
                if (slot.syncGlyphToAudio && onSyncHwFrame != null) {
                    onSyncHwFrame(GlyphMath.zero())
                }
                onFinished?.invoke()
            }
        }
    }

    fun amplitudeToSyncedHwFrame(amp01: Float, timeSec: Float): IntArray {
        val a = amp01.coerceIn(0f, 1f)
        if (a < 0.04f) return GlyphMath.zero()
        val height = a * 6.0f
        return IntArray(GlyphMath.ZONES) { i ->
            val fromBottom = 5 - i
            val fill = (height - fromBottom).coerceIn(0f, 1f)
            val shimmer = 0.92f + 0.08f * sin(2.0 * PI * (timeSec * 3.5 + i * 0.25)).toFloat()
            if (fill <= 0.02f) 0 else (fill * fill * GlyphMath.MAX_HW_LIGHT * shimmer).toInt().coerceIn(140, GlyphMath.MAX_HW_LIGHT)
        }
    }

    private fun extractAudioEnvelope(ctx: Context, uri: Uri, trimStartMs: Long, maxDurMs: Long): FloatArray? = runCatching {
        val extractor = MediaExtractor()
        extractor.setDataSource(ctx, uri, null)
        var trackIdx = -1
        var mime = ""
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val m = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (m.startsWith("audio/")) {
                trackIdx = i; mime = m; format = f; break
            }
        }
        if (trackIdx < 0 || format == null) {
            extractor.release()
            return null
        }
        extractor.selectTrack(trackIdx)
        val startUs = trimStartMs * 1000L
        if (startUs > 0L) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()

        val sr = runCatching { format.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(44_100)
        val ch = runCatching { format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(1).coerceAtLeast(1)
        val samplesPerBucket = ((sr * ch) / 30).coerceAtLeast(128)
        val maxBuckets = if (maxDurMs > 0L) ((maxDurMs / 33L).toInt() + 6).coerceAtMost(300) else 240

        val buckets = ArrayList<Float>(maxBuckets)
        var accSq = 0.0
        var accCount = 0
        var inputDone = false
        val info = MediaCodec.BufferInfo()
        val deadlineMs = SystemClock.elapsedRealtime() + 650L

        try {
            while (buckets.size < maxBuckets && SystemClock.elapsedRealtime() < deadlineMs) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(4_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val read = extractor.readSampleData(inBuf, 0)
                        if (read < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 4_000L)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.order(ByteOrder.LITTLE_ENDIAN)
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val sb = outBuf.asShortBuffer()
                        while (sb.hasRemaining() && buckets.size < maxBuckets) {
                            val v = sb.get() / 32768.0
                            accSq += v * v
                            accCount++
                            if (accCount >= samplesPerBucket) {
                                buckets.add(sqrt(accSq / accCount).toFloat())
                                accSq = 0.0
                                accCount = 0
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        } finally {
            runCatching { codec.stop(); codec.release() }
            runCatching { extractor.release() }
        }

        if (buckets.isEmpty()) return null
        val peak = (buckets.maxOrNull() ?: 0.2f).coerceAtLeast(0.08f)
        FloatArray(buckets.size) { i -> (buckets[i] / peak).coerceIn(0f, 1f) }
    }.getOrNull()

    // ------------------------------------------------------------------ Clean Musical Acoustics DSP (Zero Distortion)

    /** Smooth cosine fade-in (`fadeSec` default 8 ms) to eliminate click transients completely. */
    private fun cosineFadeIn(t: Double, fadeSec: Double = 0.008): Double =
        if (t <= 0.0) 0.0 else if (t >= fadeSec) 1.0 else 0.5 * (1.0 - cos(PI * t / fadeSec))

    /**
     * Pure harmonic acoustic voice:
     * fundamental sine (0.78) + soft 2nd harmonic (0.16) + fast-decaying 3rd harmonic (0.06).
     */
    private fun cleanTone(hz: Double, localT: Double, h3DecayRate: Double = 18.0): Double {
        val h1 = 0.78 * sin(2.0 * PI * hz * localT)
        val h2 = 0.16 * sin(2.0 * PI * hz * 2.0 * localT) * exp(-localT * 4.0)
        val h3 = 0.06 * sin(2.0 * PI * hz * 3.0 * localT) * exp(-localT * h3DecayRate)
        return h1 + h2 + h3
    }

    private fun renderNotes(
        durationSec: Double,
        notes: List<NoteEvent>,
        peakTarget: Double = TARGET_PEAK,
    ): ShortArray {
        val n = (SR * durationSec).toInt().coerceAtLeast(256)
        val l = DoubleArray(n)
        val r = DoubleArray(n)
        for (note in notes) {
            val startIdx = (note.startSec * SR).toInt().coerceIn(0, n - 1)
            val lGain = sqrt(0.5 - note.pan * 0.28)
            val rGain = sqrt(0.5 + note.pan * 0.28)
            for (i in startIdx until n) {
                val lt = (i - startIdx).toDouble() / SR
                val env = cosineFadeIn(lt, note.attackSec) * exp(-lt / note.releaseTauSec)
                if (env < 1e-4 && lt > note.attackSec) break
                val v = cleanTone(note.hz, lt, note.h3Decay) * env * note.gain
                l[i] += v * lGain
                r[i] += v * rGain
            }
        }
        return normalizeStereo(l, r, peakTarget)
    }

    private data class NoteEvent(
        val hz: Double,
        val startSec: Double,
        val releaseTauSec: Double,
        val gain: Double = 1.0,
        val pan: Double = 0.0,
        val attackSec: Double = 0.008,
        val h3Decay: Double = 18.0,
    )

    /**
     * Synthesizes all curated context-specific semantic chimes at 48 kHz stereo,
     * peak-normalized cleanly to `0.72` with zero clipping or harsh distortion.
     */
    fun synthesizeChimeStereo(chime: BuiltInChime): ShortArray = when (chime) {
        // ---- Charge Ceiling Finale ("Ascending / Resolved") ----
        BuiltInChime.WARM_RESOLVE -> renderNotes(
            durationSec = 0.85,
            notes = listOf(
                NoteEvent(261.63, 0.000, 0.28, gain = 1.00, pan = -0.35), // C4
                NoteEvent(329.63, 0.028, 0.26, gain = 0.90, pan = -0.18), // E4
                NoteEvent(392.00, 0.056, 0.25, gain = 0.88, pan = 0.00),  // G4
                NoteEvent(493.88, 0.086, 0.24, gain = 0.82, pan = 0.18),  // B4
                NoteEvent(587.33, 0.118, 0.24, gain = 0.80, pan = 0.35),  // D5
            ),
        )

        BuiltInChime.ASCENDING_FIFTH -> renderNotes(
            durationSec = 0.56,
            notes = listOf(
                NoteEvent(523.25, 0.000, 0.16, gain = 0.92, pan = -0.18), // C5
                NoteEvent(783.99, 0.105, 0.20, gain = 1.00, pan = 0.18),  // G5
            ),
        )

        BuiltInChime.RISING_TRIAD -> renderNotes(
            durationSec = 0.64,
            notes = listOf(
                NoteEvent(349.23, 0.000, 0.18, gain = 0.90, pan = -0.25), // F4
                NoteEvent(440.00, 0.085, 0.18, gain = 0.95, pan = 0.00),  // A4
                NoteEvent(523.25, 0.170, 0.22, gain = 1.00, pan = 0.25),  // C5
            ),
        )

        BuiltInChime.CRISP_DONE -> renderNotes(
            durationSec = 0.34,
            notes = listOf(
                NoteEvent(880.00, 0.000, 0.055, gain = 0.85, pan = -0.12), // A5
                NoteEvent(1174.66, 0.075, 0.095, gain = 1.00, pan = 0.12), // D6 (~1175 Hz)
            ),
        )

        // ---- Low Battery ("Low / Draining / Descending") ----
        BuiltInChime.POWER_DOWN -> renderNotes(
            durationSec = 0.68,
            notes = listOf(
                NoteEvent(329.63, 0.000, 0.14, gain = 0.90, pan = 0.20),  // E4
                NoteEvent(261.63, 0.115, 0.16, gain = 0.95, pan = 0.00),  // C4
                NoteEvent(220.00, 0.235, 0.22, gain = 1.00, pan = -0.20), // A3
            ),
        )

        BuiltInChime.LOW_DESK_TAP -> renderNotes(
            durationSec = 0.44,
            notes = listOf(
                // Two soft 220 Hz pulses -> deeper 146.8 Hz knock (built for 1-2, 1-2 -> TAP)
                NoteEvent(220.00, 0.000, 0.045, gain = 0.72, pan = 0.0),
                NoteEvent(220.00, 0.095, 0.045, gain = 0.78, pan = 0.0),
                NoteEvent(146.83, 0.215, 0.095, gain = 1.00, pan = 0.0),
            ),
        )

        BuiltInChime.DRAINING_SIGH -> {
            // Smooth continuous B3 (246.94 Hz) -> A3 (220.0 Hz) downward glide
            val dur = 0.50
            val n = (SR * dur).toInt()
            val l = DoubleArray(n)
            val r = DoubleArray(n)
            var phase = 0.0
            for (i in 0 until n) {
                val t = i.toDouble() / SR
                val frac = (t / dur).coerceIn(0.0, 1.0)
                val hz = 246.94 + (220.0 - 246.94) * (0.5 - 0.5 * cos(PI * frac))
                phase += hz / SR
                val env = cosineFadeIn(t, 0.012) * exp(-t * 5.2)
                val v = (0.78 * sin(2.0 * PI * phase) + 0.16 * sin(4.0 * PI * phase) + 0.06 * sin(6.0 * PI * phase) * exp(-t * 14.0)) * env
                l[i] = v
                r[i] = v
            }
            normalizeStereo(l, r, TARGET_PEAK)
        }

        BuiltInChime.MUTED_WARNING -> renderNotes(
            durationSec = 0.48,
            notes = listOf(
                NoteEvent(293.66, 0.000, 0.13, gain = 0.90, pan = 0.12),  // D4
                NoteEvent(246.94, 0.125, 0.18, gain = 1.00, pan = -0.12), // B3
            ),
        )

        // ---- Reverse Share Floor ----
        BuiltInChime.FLOOR_DROP -> renderNotes(
            durationSec = 0.46,
            notes = listOf(
                NoteEvent(392.00, 0.000, 0.11, gain = 0.92, pan = 0.15),  // G4
                NoteEvent(293.66, 0.110, 0.17, gain = 1.00, pan = -0.15), // D4
            ),
        )

        // ---- Utility / Shake Peek / Metronome ----
        BuiltInChime.SOFT_WOOD_TAP -> {
            // 18 ms warm 520 Hz damped sine
            val dur = 0.026
            val n = (SR * dur).toInt()
            val l = DoubleArray(n)
            val r = DoubleArray(n)
            for (i in 0 until n) {
                val t = i.toDouble() / SR
                val env = cosineFadeIn(t, 0.003) * exp(-t / 0.0065)
                val v = cleanTone(520.0, t, 40.0) * env
                l[i] = v
                r[i] = v
            }
            normalizeStereo(l, r, TARGET_PEAK)
        }

        BuiltInChime.GLASS_PIN -> {
            // 28 ms clean 1175 Hz damped sine
            val dur = 0.042
            val n = (SR * dur).toInt()
            val l = DoubleArray(n)
            val r = DoubleArray(n)
            for (i in 0 until n) {
                val t = i.toDouble() / SR
                val env = cosineFadeIn(t, 0.004) * exp(-t / 0.011)
                val v = cleanTone(1175.0, t, 36.0) * env
                l[i] = v
                r[i] = v
            }
            normalizeStereo(l, r, TARGET_PEAK)
        }

        BuiltInChime.SILENT -> ShortArray(0)
    }

    /** Clean linear peak normalization to [peakTarget] (`0.72`) with smooth 6 ms tail fade-out (zero clip/pop). */
    private fun normalizeStereo(
        left: DoubleArray,
        right: DoubleArray,
        peakTarget: Double = TARGET_PEAK,
    ): ShortArray {
        val n = left.size
        if (n == 0) return ShortArray(0)
        var peak = 1e-9
        for (i in 0 until n) {
            peak = max(peak, max(abs(left[i]), abs(right[i])))
        }
        val scale = peakTarget / peak
        val fadeSamples = min((SR * 0.006).toInt(), n / 4).coerceAtLeast(1)
        val out = ShortArray(n * 2)
        for (i in 0 until n) {
            val tail = if (i >= n - fadeSamples) {
                val frac = (n - 1 - i).toDouble() / fadeSamples
                0.5 * (1.0 - cos(PI * frac))
            } else {
                1.0
            }
            out[i * 2] = (left[i] * scale * tail * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
            out[i * 2 + 1] = (right[i] * scale * tail * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    private fun applyGainPcm(pcm: ShortArray, gainPct: Int): ShortArray {
        val g = (gainPct.coerceIn(20, 150) / 100.0).coerceAtMost(1.30) // Keep clean headroom below 0.94 peak
        if (abs(g - 1.0) < 0.01) return pcm
        return ShortArray(pcm.size) { i ->
            (pcm[i] * g).toInt().coerceIn(-30800, 30800).toShort()
        }
    }

    private fun playStereoPcm(pcm: ShortArray) {
        if (pcm.isEmpty()) return
        val bytes = pcm.size * 2
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(buildAudioAttributes())
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SR)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build(),
                )
                .setBufferSizeInBytes(bytes.coerceAtLeast(2048))
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
        }.getOrNull() ?: return

        activeOneShotTrack.getAndSet(track)?.let { prev ->
            runCatching { prev.stop(); prev.release() }
        }
        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            val frames = pcm.size / 2L
            val waitMs = ((frames * 1000L) / SR + 45L).coerceAtMost(1400L)
            Thread.sleep(waitMs)
        } catch (_: Throwable) {
        } finally {
            activeOneShotTrack.compareAndSet(track, null)
            runCatching { track.stop(); track.release() }
        }
    }
}
