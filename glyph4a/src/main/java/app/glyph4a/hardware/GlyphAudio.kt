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
import kotlin.math.tanh

/**
 * Dual-engine studio audio system for Nothing Phone (4a)'s dual stereo speakers:
 *
 * Engine A — 48 kHz Stereo PCM DSP Synthesizer (16 sculpted chimes, peak-normalized to 0.88 with
 * `tanh` soft-clipping, 3–8 ms filtered attack transients, FM bell/wood ratios, pitch-drop
 * sub-kicks with 2nd/3rd harmonics, and stereo micro-reverb/shimmer).
 *
 * Engine B — Universal Custom Audio File & System Ringtone Player (`MediaPlayer`) with trim start,
 * max duration cap + 150 ms smooth fade-out, 20–150% gain (`LoudnessEnhancer`), and real-time
 * "Sync Glyph to Imported Sound" amplitude envelope extraction driving A1–A6 natively (`0..4000`).
 *
 * Strict Invariants:
 * - Zero audio on app launch, Home, idle, or passive charging climb.
 * - Volume Mirror NEVER plays an end-chime at 0% or 100% (optional 14 ms dry tick only).
 */
object GlyphAudio {
    private const val TAG = "Glyph4aAudio"
    const val SR = 48_000
    private const val TARGET_PEAK = 0.88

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

    /**
     * Plays any configured [SoundSlotConfig] (16 Built-in DSP chimes, Imported Audio File, or System Ringtone).
     * When [onSyncHwFrame] is non-null and [slot.syncGlyphToAudio] is true on an imported/system audio source,
     * streams live 12-bit (`0..4000`) bar levels synced to the audio file's amplitude envelope!
     */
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

    /** 14 ms subtle dry mechanical tick — ONLY optional audio permitted for Volume Mirror (never an end-chime). */
    fun playMechanicalTick() {
        if (isBlockedByMuteOrDnd()) return
        scope.launch {
            val n = (SR * 0.014).toInt()
            val l = DoubleArray(n)
            val r = DoubleArray(n)
            var rng = 0x5EED1234L
            for (i in 0 until n) {
                val t = i.toDouble() / SR
                rng = rng * 6364136223846793005L + 1442695040888963407L
                val noise = ((rng ushr 33).toDouble() / Int.MAX_VALUE) * 2.0 - 1.0
                val click = noise * exp(-t * 950.0) * 0.45
                val body = (sin(2.0 * PI * 1950.0 * t) * 0.65 + sin(2.0 * PI * 3600.0 * t) * 0.35) *
                    exp(-t * 260.0) * (1.0 - exp(-t * 2800.0))
                val v = (click + body) * 0.58
                l[i] = v
                r[i] = v
            }
            playStereoPcm(finalizeStereo(l, r, peakTarget = 0.62, drive = 1.4, addMicroReverb = false))
        }
    }

    fun playMetronomeClick(accent: Boolean, slot: SoundSlotConfig? = null) {
        if (isBlockedByMuteOrDnd()) return
        if (slot != null && !slot.isSilent && slot.sourceType == SoundSourceType.BUILT_IN && !accent) {
            playBuiltInChime(slot.chime, (slot.gainPct * 0.72f).toInt().coerceIn(20, 150))
            return
        }
        if (slot != null && !slot.isSilent && slot.sourceType == SoundSourceType.BUILT_IN && accent) {
            playBuiltInChime(slot.chime, slot.gainPct)
            return
        }
        scope.launch {
            val n = (SR * 0.032).toInt()
            val freq = if (accent) 1420.0 else 920.0
            val l = DoubleArray(n)
            val r = DoubleArray(n)
            for (i in 0 until n) {
                val t = i.toDouble() / SR
                val env = (1.0 - exp(-t * 2600.0)) * exp(-t * 160.0)
                val sub = sin(2.0 * PI * (if (accent) 210.0 else 150.0) * t) * exp(-t * 120.0) * 0.45
                val click = sin(2.0 * PI * freq * t + 1.2 * sin(2.0 * PI * freq * 2.41 * t) * exp(-t * 220.0)) * env
                val v = (click * 0.8 + sub) * (if (accent) 1.0 else 0.72)
                l[i] = v
                r[i] = v
            }
            playStereoPcm(finalizeStereo(l, r, peakTarget = if (accent) 0.84 else 0.68, drive = 1.8, addMicroReverb = false))
        }
    }

    fun playPentatonicNote(barIndex: Int, durationSec: Double = 0.22, gainPct: Int = 100) {
        if (isBlockedByMuteOrDnd()) return
        val hz = PENTATONIC_HZ[barIndex.coerceIn(0, 5)]
        scope.launch {
            val n = (SR * durationSec).toInt().coerceAtLeast(512)
            val l = DoubleArray(n)
            val r = DoubleArray(n)
            val pan = (barIndex - 2.5) / 5.0 // gentle stereo spread across A1..A6
            val lGain = sqrt(0.5 - pan * 0.35)
            val rGain = sqrt(0.5 + pan * 0.35)
            for (i in 0 until n) {
                val t = i.toDouble() / SR
                val env = (1.0 - exp(-t * 320.0)) * exp(-t * 10.0)
                val fm = sin(2.0 * PI * hz * 2.0 * t) * 0.65 * exp(-t * 28.0)
                val body = sin(2.0 * PI * hz * t + fm) * 0.75 + sin(2.0 * PI * hz * 0.5 * t) * 0.25 * exp(-t * 14.0)
                val v = body * env
                l[i] = v * lGain
                r[i] = v * rGain
            }
            val pcm = applyGainPcm(finalizeStereo(l, r, peakTarget = 0.80, drive = 1.6, addMicroReverb = true), gainPct)
            playStereoPcm(pcm)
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
                        val env = if (total < 360) total / 360.0 else 1.0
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
            // Pre-extract amplitude envelope when Sync Glyph to Imported Sound is enabled (works with 0 mic permission!)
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

            // Boost > 100% safely via LoudnessEnhancer (up to +700 mB at 150%)
            if (slot.gainPct > 100) {
                runCatching {
                    val boostMb = ((slot.gainPct - 100) * 14).coerceIn(0, 750)
                    val le = LoudnessEnhancer(mp.audioSessionId).apply {
                        setTargetGain(boostMb)
                        enabled = true
                    }
                    activeEnhancer.set(le)
                }
            }

            // Optional Visualizer fallback if envelope extraction wasn't available (e.g., restricted ringtone URI)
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
            if (startMs > 0L) {
                runCatching { mp.seekTo(startMs.toInt()) }
            }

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

                    // Automatic 150 ms smooth fade-out at cap boundary
                    if (capMs > fadeMs && elapsed >= capMs - fadeMs) {
                        val remain = (capMs - elapsed).coerceAtLeast(0L).toFloat() / fadeMs
                        val v = (baseVol * remain).coerceIn(0f, 1f)
                        runCatching { mp.setVolume(v, v) }
                    }

                    // Drive 6-zone native 0..4000 Glyph Bar in sync with imported sound!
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

    /** Maps normalized audio envelope `[0, 1]` to organic 12-bit (`0..4000`) A1–A6 hardware bars. */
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

    /**
     * Decodes a real 30 fps RMS amplitude envelope (`33 ms/bucket`) directly from an imported
     * `.mp3/.wav/.ogg/.m4a/.flac` URI via `MediaExtractor` + `MediaCodec` — zero mic permission needed!
     */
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
                trackIdx = i
                mime = m
                format = f
                break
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
        val deadlineMs = SystemClock.elapsedRealtime() + 650L // Never stall UI > 650 ms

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

    // ------------------------------------------------------------------ Engine A: 16 Sculpted 48 kHz Stereo DSP Chimes

    /**
     * Synthesizes all 16 studio-grade 48 kHz stereo PCM chimes (never thin sine beeps).
     * Public for JVM unit verification of peak normalization, stereo non-zero body, and silence invariant.
     */
    fun synthesizeChimeStereo(chime: BuiltInChime): ShortArray {
        if (chime == BuiltInChime.SILENT) return ShortArray(0)

        return when (chime) {
            // ---------------- TACTILE ----------------
            BuiltInChime.DESK_KNOCK -> {
                // Woody resonant sub-tap for `1-2, 1-2 -> TAP`: 4ms filtered noise strike + pitch-dropping hollow body
                val n = (SR * 0.24).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                var rng = 0x1A2B3C4DL
                var lp = 0.0
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    rng = rng * 6364136223846793005L + 1L
                    val wn = ((rng ushr 33).toDouble() / Int.MAX_VALUE) * 2.0 - 1.0
                    lp = lp * 0.62 + wn * 0.38
                    val atk = lp * exp(-t * 420.0) * 0.85
                    val fSub = 118.0 + 190.0 * exp(-t * 85.0)
                    val sub = (sin(2.0 * PI * fSub * t) + 0.45 * sin(2.0 * PI * fSub * 2.0 * t) + 0.22 * sin(2.0 * PI * fSub * 3.0 * t)) *
                        exp(-t * 24.0) * (1.0 - exp(-t * 1800.0))
                    val wood = sin(2.0 * PI * 465.0 * t + 1.6 * sin(2.0 * PI * 1160.0 * t) * exp(-t * 95.0)) * exp(-t * 36.0)
                    val v = atk + sub * 0.72 + wood * 0.55
                    l[i] = v * 0.96
                    r[i] = v * 1.00
                }
                finalizeStereo(l, r, drive = 2.1, addMicroReverb = true, revWet = 0.14)
            }

            BuiltInChime.BRAUN_RELAY -> {
                // Crisp Dieter Rams electromechanical solenoid relay snap + metallic settle
                val n = (SR * 0.16).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                var rng = 0x77112233L
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    rng = rng * 6364136223846793005L + 1L
                    val wn = ((rng ushr 33).toDouble() / Int.MAX_VALUE) * 2.0 - 1.0
                    val p1 = (wn * 0.6 + sin(2.0 * PI * 2400.0 * t)) * exp(-t * 480.0)
                    val t2 = t - 0.022
                    val p2 = if (t2 > 0) (sin(2.0 * PI * 1680.0 * t2 + 1.8 * sin(2.0 * PI * 4100.0 * t2) * exp(-t2 * 140.0)) * exp(-t2 * 95.0) +
                        sin(2.0 * PI * 180.0 * t2) * exp(-t2 * 70.0) * 0.55) else 0.0
                    l[i] = p1 + p2 * 0.92
                    r[i] = p1 * 0.92 + p2
                }
                finalizeStereo(l, r, drive = 2.2, addMicroReverb = false)
            }

            BuiltInChime.CARBON_TICK -> {
                // Ultra-dry carbon fiber precision detent with tight 5ms transient
                val n = (SR * 0.11).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                var rng = 0x99887766L
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    rng = rng * 6364136223846793005L + 1L
                    val wn = ((rng ushr 33).toDouble() / Int.MAX_VALUE) * 2.0 - 1.0
                    val click = wn * exp(-t * 680.0) * 0.75
                    val body = sin(2.0 * PI * 1340.0 * t + 2.1 * sin(2.0 * PI * 3240.0 * t) * exp(-t * 210.0)) * exp(-t * 115.0)
                    val thump = sin(2.0 * PI * (145.0 + 180.0 * exp(-t * 140.0)) * t) * exp(-t * 80.0) * 0.65
                    val v = click + body * 0.7 + thump
                    l[i] = v; r[i] = v
                }
                finalizeStereo(l, r, drive = 2.0, addMicroReverb = false)
            }

            BuiltInChime.POCKET_OPERATOR -> {
                // Punchy Teenage-Engineering-inspired micro-blip + crisp bit-edged harmonic snap
                val n = (SR * 0.26).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                val notes = doubleArrayOf(523.25, 783.99, 1046.50)
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    val idx = min((t / 0.055).toInt(), notes.lastIndex)
                    val lt = t - idx * 0.055
                    val f = notes[idx]
                    val env = (1.0 - exp(-lt * 1600.0)) * exp(-lt * 22.0)
                    val sq = tanh(2.6 * sin(2.0 * PI * f * t)) * 0.55 + sin(2.0 * PI * f * 2.0 * t) * 0.25
                    val punch = sin(2.0 * PI * (120.0 + 220.0 * exp(-lt * 120.0)) * lt) * exp(-lt * 45.0) * 0.5
                    l[i] = (sq + punch) * env
                    r[i] = (sq * 0.94 + punch * 1.04) * env
                }
                finalizeStereo(l, r, drive = 2.0, addMicroReverb = true, revWet = 0.16)
            }

            // ---------------- HARMONIC ----------------
            BuiltInChime.NOTHING_GLASS -> {
                // Crystalline FM glass bell (1 : 2.756 inharmonic ratio) with wide stereo shimmer
                val n = (SR * 0.68).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                val f0 = 659.25 // E5
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    val env = (1.0 - exp(-t * 900.0)) * exp(-t * 5.2)
                    val mod = sin(2.0 * PI * f0 * 2.756 * t) * 2.4 * exp(-t * 14.0)
                    val c1 = sin(2.0 * PI * f0 * t + mod)
                    val c2 = sin(2.0 * PI * (f0 * 1.498) * t + mod * 0.5) * 0.55 * exp(-t * 6.5)
                    val sub = sin(2.0 * PI * (f0 * 0.25) * t) * 0.42 * exp(-t * 7.5)
                    val shimmerL = sin(2.0 * PI * (f0 * 2.003) * t) * 0.24 * exp(-t * 4.5)
                    val shimmerR = sin(2.0 * PI * (f0 * 1.997) * t) * 0.24 * exp(-t * 4.5)
                    l[i] = (c1 + c2 + sub + shimmerL) * env
                    r[i] = (c1 + c2 + sub + shimmerR) * env
                }
                finalizeStereo(l, r, drive = 1.6, addMicroReverb = true, revWet = 0.28)
            }

            BuiltInChime.CRYSTAL_BLOOM -> {
                // Hero chord for `1-2-3 -> Full Glow`: warm sub foundation + staggered FM crystalline triad bloom
                val n = (SR * 0.88).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                val freqs = doubleArrayOf(261.63, 329.63, 392.00, 493.88, 587.33, 783.99)
                val delays = doubleArrayOf(0.0, 0.018, 0.036, 0.056, 0.078, 0.105)
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    // Warm punchy sub-bloom underneath so phone speakers feel full
                    val subF = 130.81 + 45.0 * exp(-t * 32.0)
                    val sub = (sin(2.0 * PI * subF * t) * 0.65 + sin(2.0 * PI * subF * 2.0 * t) * 0.35) *
                        (1.0 - exp(-t * 380.0)) * exp(-t * 4.2)
                    var sumL = sub * 0.65
                    var sumR = sub * 0.65
                    for (k in freqs.indices) {
                        val lt = t - delays[k]
                        if (lt <= 0.0) continue
                        val f = freqs[k]
                        val env = (1.0 - exp(-lt * 650.0)) * exp(-lt * (3.6 + k * 0.35))
                        val fm = sin(2.0 * PI * f * 2.0 * lt) * 1.4 * exp(-lt * 16.0)
                        val note = sin(2.0 * PI * f * lt + fm) * env
                        val pan = (k / (freqs.size - 1.0)) * 0.6 - 0.3
                        sumL += note * (0.5 - pan * 0.45)
                        sumR += note * (0.5 + pan * 0.45)
                    }
                    l[i] = sumL; r[i] = sumR
                }
                finalizeStereo(l, r, drive = 1.75, addMicroReverb = true, revWet = 0.30)
            }

            BuiltInChime.ANALOG_RHODES -> {
                // Warm electric piano tine (2-op FM bell attack + warm chorus body)
                val n = (SR * 0.72).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                val chord = doubleArrayOf(220.0, 277.18, 329.63, 415.30) // A maj7
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    val tremL = 0.88 + 0.12 * sin(2.0 * PI * 4.2 * t)
                    val tremR = 0.88 + 0.12 * cos(2.0 * PI * 4.2 * t)
                    var s = 0.0
                    for (f in chord) {
                        val env = (1.0 - exp(-t * 450.0)) * exp(-t * 3.8)
                        val tine = sin(2.0 * PI * f * 7.0 * t) * 0.85 * exp(-t * 28.0)
                        s += (sin(2.0 * PI * f * t + tine) + 0.28 * sin(2.0 * PI * f * 2.0 * t)) * env
                    }
                    l[i] = s * tremL
                    r[i] = s * tremR
                }
                finalizeStereo(l, r, drive = 1.9, addMicroReverb = true, revWet = 0.24)
            }

            BuiltInChime.BELL_SHIMMER -> {
                // Dual-strike harmonic chime (C6 -> G6) with stereo shimmer tail
                val n = (SR * 0.62).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    val b1 = sin(2.0 * PI * 523.25 * t + 1.8 * sin(2.0 * PI * 1569.75 * t) * exp(-t * 22.0)) *
                        (1.0 - exp(-t * 1100.0)) * exp(-t * 7.0)
                    val t2 = t - 0.11
                    val b2 = if (t2 > 0) sin(2.0 * PI * 783.99 * t2 + 1.6 * sin(2.0 * PI * 2351.97 * t2) * exp(-t2 * 18.0)) *
                        (1.0 - exp(-t2 * 1100.0)) * exp(-t2 * 5.2) else 0.0
                    l[i] = b1 * 0.85 + b2 * 0.65
                    r[i] = b1 * 0.65 + b2 * 0.90
                }
                finalizeStereo(l, r, drive = 1.65, addMicroReverb = true, revWet = 0.28)
            }

            // ---------------- DEEP ----------------
            BuiltInChime.SUB_THUD_RESOLVE -> {
                // Chest-felt pitch-drop sub thud (with 2nd/3rd harmonics) resolving into a crisp fifth
                val n = (SR * 0.56).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    val fKick = 72.0 + 185.0 * exp(-t * 52.0)
                    val kick = (sin(2.0 * PI * fKick * t) + 0.52 * sin(2.0 * PI * fKick * 2.0 * t) + 0.28 * sin(2.0 * PI * fKick * 3.0 * t)) *
                        (1.0 - exp(-t * 1600.0)) * exp(-t * 14.0)
                    val t2 = t - 0.095
                    val resolve = if (t2 > 0) (sin(2.0 * PI * 293.66 * t2) + 0.65 * sin(2.0 * PI * 440.0 * t2)) *
                        (1.0 - exp(-t2 * 600.0)) * exp(-t2 * 6.5) else 0.0
                    l[i] = kick * 0.9 + resolve * 0.68
                    r[i] = kick * 0.9 + resolve * 0.74
                }
                finalizeStereo(l, r, drive = 2.3, addMicroReverb = true, revWet = 0.18)
            }

            BuiltInChime.PULSE_808 -> {
                // Saturated 808 sub-drop with punchy 2nd/3rd harmonic grit for small phone speakers
                val n = (SR * 0.44).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    val f = 68.0 + 210.0 * exp(-t * 68.0)
                    val body = sin(2.0 * PI * f * t) + 0.58 * sin(2.0 * PI * f * 2.0 * t) + 0.34 * sin(2.0 * PI * f * 3.0 * t)
                    val env = (1.0 - exp(-t * 2200.0)) * exp(-t * 8.5)
                    val click = sin(2.0 * PI * 1400.0 * t) * exp(-t * 320.0) * 0.45
                    val v = body * env + click
                    l[i] = v; r[i] = v
                }
                finalizeStereo(l, r, drive = 2.6, addMicroReverb = true, revWet = 0.12)
            }

            BuiltInChime.SONAR_DEEP -> {
                // Submarine sonar resonant ping with rich octave warmth and stereo tail
                val n = (SR * 0.70).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    val env = (1.0 - exp(-t * 700.0)) * exp(-t * 4.5)
                    val f = 311.13 // D#4
                    val ping = sin(2.0 * PI * f * t + 0.9 * sin(2.0 * PI * f * 2.0 * t) * exp(-t * 16.0)) +
                        0.45 * sin(2.0 * PI * (f * 0.5) * t)
                    l[i] = ping * env * (0.95 + 0.05 * sin(2.0 * PI * 3.0 * t))
                    r[i] = ping * env * (0.95 + 0.05 * cos(2.0 * PI * 3.0 * t))
                }
                finalizeStereo(l, r, drive = 1.8, addMicroReverb = true, revWet = 0.32)
            }

            BuiltInChime.LOW_EMBER -> {
                // Warm low-mid double pulse for subtle low-battery notice
                val n = (SR * 0.46).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    val p1 = (sin(2.0 * PI * 196.0 * t) + 0.45 * sin(2.0 * PI * 392.0 * t)) *
                        (1.0 - exp(-t * 500.0)) * exp(-t * 16.0)
                    val t2 = t - 0.145
                    val p2 = if (t2 > 0) (sin(2.0 * PI * 164.81 * t2) + 0.45 * sin(2.0 * PI * 329.63 * t2)) *
                        (1.0 - exp(-t2 * 500.0)) * exp(-t2 * 12.0) else 0.0
                    l[i] = p1 * 0.85 + p2
                    r[i] = p1 + p2 * 0.85
                }
                finalizeStereo(l, r, drive = 2.0, addMicroReverb = true, revWet = 0.20)
            }

            // ---------------- MINIMAL ----------------
            BuiltInChime.TEENAGE_PERC -> {
                // Minimal dry synth woodblock + filtered snap
                val n = (SR * 0.18).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    val f = 740.0 + 180.0 * exp(-t * 95.0)
                    val wood = sin(2.0 * PI * f * t + 1.5 * sin(2.0 * PI * f * 1.62 * t) * exp(-t * 110.0)) *
                        (1.0 - exp(-t * 2000.0)) * exp(-t * 28.0)
                    val sub = sin(2.0 * PI * 185.0 * t) * exp(-t * 42.0) * 0.42
                    l[i] = wood + sub
                    r[i] = wood * 0.94 + sub
                }
                finalizeStereo(l, r, drive = 1.9, addMicroReverb = true, revWet = 0.12)
            }

            BuiltInChime.SOFT_MARIMBA -> {
                // Organic rosewood marimba bar (1 : 3.98 overtone ratio) with mallet thump
                val n = (SR * 0.36).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                val f0 = 392.0 // G4
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    val fund = sin(2.0 * PI * f0 * t) * exp(-t * 11.5)
                    val over = sin(2.0 * PI * f0 * 3.98 * t) * 0.36 * exp(-t * 36.0)
                    val mallet = sin(2.0 * PI * 140.0 * t) * 0.45 * exp(-t * 55.0)
                    val env = 1.0 - exp(-t * 1200.0)
                    val v = (fund + over + mallet) * env
                    l[i] = v * 0.96
                    r[i] = v * 1.00
                }
                finalizeStereo(l, r, drive = 1.6, addMicroReverb = true, revWet = 0.20)
            }

            BuiltInChime.WARM_PING -> {
                // Refined warm harmonic ping with subtle octave air
                val n = (SR * 0.42).toInt()
                val l = DoubleArray(n); val r = DoubleArray(n)
                val f0 = 440.0
                for (i in 0 until n) {
                    val t = i.toDouble() / SR
                    val env = (1.0 - exp(-t * 750.0)) * exp(-t * 8.2)
                    val body = sin(2.0 * PI * f0 * t) * 0.72 +
                        sin(2.0 * PI * f0 * 2.0 * t) * 0.28 * exp(-t * 14.0) +
                        sin(2.0 * PI * f0 * 0.5 * t) * 0.35 * exp(-t * 10.0)
                    l[i] = body * env
                    r[i] = body * env * 0.97
                }
                finalizeStereo(l, r, drive = 1.65, addMicroReverb = true, revWet = 0.22)
            }

            BuiltInChime.SILENT -> ShortArray(0)
        }
    }

    /**
     * Applies optional short stereo micro-reverb (11 ms L / 17 ms R cross-fed delay lines),
     * `tanh` soft-clipping, and exact peak normalization to [peakTarget] (`0.88`).
     */
    private fun finalizeStereo(
        left: DoubleArray,
        right: DoubleArray,
        peakTarget: Double = TARGET_PEAK,
        drive: Double = 1.8,
        addMicroReverb: Boolean = true,
        revWet: Double = 0.22,
    ): ShortArray {
        val n = left.size
        val outL = left.copyOf()
        val outR = right.copyOf()

        if (addMicroReverb && n > 1024) {
            val dL = (SR * 0.0113).toInt() // 11.3 ms
            val dR = (SR * 0.0171).toInt() // 17.1 ms
            val dL2 = (SR * 0.0293).toInt()
            val dR2 = (SR * 0.0379).toInt()
            for (i in 0 until n) {
                var wetL = 0.0
                var wetR = 0.0
                if (i >= dL) wetL += right[i - dL] * 0.52
                if (i >= dR) wetR += left[i - dR] * 0.52
                if (i >= dL2) wetL += outL[i - dL2] * 0.32
                if (i >= dR2) wetR += outR[i - dR2] * 0.32
                outL[i] += wetL * revWet
                outR[i] += wetR * revWet
            }
        }

        // Remove any residual DC + apply tanh soft saturation
        var peak = 1e-9
        val normDenom = tanh(drive)
        for (i in 0 until n) {
            outL[i] = tanh(outL[i] * drive) / normDenom
            outR[i] = tanh(outR[i] * drive) / normDenom
            peak = max(peak, max(abs(outL[i]), abs(outR[i])))
        }

        // Click-free 4 ms tail fade + exact peak normalization to 0.88
        val scale = peakTarget / peak
        val fadeSamples = min((SR * 0.004).toInt(), n / 4)
        val interleaved = ShortArray(n * 2)
        for (i in 0 until n) {
            val tailEnv = if (i >= n - fadeSamples) (n - 1 - i).toDouble() / fadeSamples.coerceAtLeast(1) else 1.0
            val lv = (outL[i] * scale * tailEnv * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
            val rv = (outR[i] * scale * tailEnv * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
            interleaved[i * 2] = lv
            interleaved[i * 2 + 1] = rv
        }
        return interleaved
    }

    private fun applyGainPcm(pcm: ShortArray, gainPct: Int): ShortArray {
        val g = gainPct.coerceIn(20, 150) / 100.0
        if (abs(g - 1.0) < 0.01) return pcm
        return ShortArray(pcm.size) { i ->
            val v = (pcm[i] / 32768.0) * g
            val sat = if (g > 1.0) tanh(v * 1.15) / tanh(1.15) else v
            (sat * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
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
