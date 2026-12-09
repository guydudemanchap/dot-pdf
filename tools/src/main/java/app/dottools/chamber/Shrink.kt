@file:OptIn(UnstableApi::class)

package app.dottools.chamber

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import app.dottools.core.Seal
import androidx.media3.muxer.Mp4Muxer
import androidx.media3.muxer.Muxer
import androidx.media3.muxer.MuxerException
import com.google.common.collect.ImmutableList
import java.io.FileDescriptor
import java.io.FileOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Makes a sealed video smaller by encoding it again. The video is read straight from its sealed
 * form and the new one is written into memory, never to storage, then sealed in place of the old.
 *
 * How much smaller is set by a level. Each level is a quality, not a percentage: a cap on the
 * picture's short side and a number of bits for every pixel of every frame, in the newer HEVC
 * format, which needs about half the bits of the H.264 most phones record in. A video that is
 * already below a level's budget isn't touched, so "Can't tell" never makes a small video worse.
 */
object Shrink {
    enum class Level(val label: String, val line: String, val shortSide: Int, val bitsPerPixel: Double) {
        CANT_TELL("Can't tell", "No difference you'd see on a phone", Int.MAX_VALUE, 0.10),
        CLOSE_LOOK("Close look", "Only shows on a big screen", 1080, 0.07),
        SMALL("Small", "A little soft; fine for keeping", 720, 0.06),
        SMALLEST("Smallest", "Clearly lower quality", 480, 0.05),
    }

    /** What a video is now: its picture, frame rate, and how its bits split between picture and sound. */
    class Facts(
        val width: Int,
        val height: Int,
        val fps: Float,
        val videoBitrate: Long,
        val audioBitrate: Long,
        val durationMs: Long,
        val size: Long,
    )

    /** What a level would do to one video. [worth] is false when it would save too little to bother. */
    class Plan(val shortSide: Int, val scaled: Boolean, val videoBitrate: Int, val estimate: Long, val worth: Boolean)

    /** Memory-only files need Android 11. */
    val available: Boolean get() = Build.VERSION.SDK_INT >= 30

    fun facts(item: Chamber.Item): Facts? {
        if (item.kind != Chamber.Kind.VIDEO) return null
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(SealSource(Chamber.open(item)))
            var w = 0
            var h = 0
            var fps = 30f
            var vbr = 0L
            var abr = 0L
            var hasAudio = false
            var durUs = 0L
            for (t in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(t)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (f.containsKey(MediaFormat.KEY_DURATION)) durUs = max(durUs, f.getLong(MediaFormat.KEY_DURATION))
                val bitrate = if (f.containsKey(MediaFormat.KEY_BIT_RATE)) f.getInteger(MediaFormat.KEY_BIT_RATE).toLong() else 0L
                if (mime.startsWith("video/") && w == 0) {
                    w = f.getInteger(MediaFormat.KEY_WIDTH)
                    h = f.getInteger(MediaFormat.KEY_HEIGHT)
                    if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        fps = try { f.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() } catch (_: Exception) { f.getFloat(MediaFormat.KEY_FRAME_RATE) }
                    }
                    vbr = bitrate
                } else if (mime.startsWith("audio/")) {
                    hasAudio = true
                    abr += if (bitrate > 0) bitrate else 128_000L
                }
            }
            if (w <= 0 || h <= 0) return null
            val durationMs = if (durUs > 0) durUs / 1000 else item.durationMs
            if (durationMs <= 0) return null
            // Containers often leave the picture's bitrate out; then it's what's left after the sound.
            val total = item.size * 8_000 / durationMs
            if (vbr <= 0 || vbr > total) vbr = max(total - (if (hasAudio) abr else 0L), total / 2)
            Facts(w, h, if (fps in 1f..240f) fps else 30f, vbr, if (hasAudio) abr else 0L, durationMs, item.size)
        } catch (_: Exception) {
            null
        } finally {
            try { ex.release() } catch (_: Exception) { }
        }
    }

    fun plan(f: Facts, level: Level): Plan {
        val short = min(f.width, f.height)
        val outShort = min(short, level.shortSide)
        val scale = outShort.toDouble() / short
        // Encoders want even sizes.
        val outW = ((f.width * scale) / 2).roundToInt() * 2
        val outH = ((f.height * scale) / 2).roundToInt() * 2
        // Above 30 frames a second, each extra frame costs about half as much: it's close to its neighbours.
        val fps = min(f.fps, 30f) + 0.5f * max(0f, f.fps - 30f)
        val budget = (level.bitsPerPixel * outW * outH * fps).roundToLong()
        val video = max(250_000L, min(budget, f.videoBitrate))
        val estimate = (video + f.audioBitrate) * f.durationMs / 8_000 + 64 * 1024
        return Plan(outShort, outShort < short, video.toInt(), estimate, estimate < f.size * 0.85)
    }

    /**
     * Shrinks [item] and seals the result in its place. Returns the new item, or null if it couldn't
     * be done (the original is then left as it was). Cancelling stops it and keeps the original.
     */
    /** Only the emulator check hears why something failed; a real phone keeps quiet. */
    private fun note(what: String, e: Throwable? = null) {
        if (Chamber.qa) android.util.Log.w("DotShrink", what, e)
    }

    @RequiresApi(30)
    suspend fun run(context: Context, item: Chamber.Item, level: Level, onProgress: (Float) -> Unit): Chamber.Item? {
        val facts = withContext(Dispatchers.IO) { facts(item) } ?: return null.also { note("no facts") }
        val plan = plan(facts, level)
        note("plan ${facts.width}x${facts.height} ${facts.fps}fps v=${facts.videoBitrate} a=${facts.audioBitrate} -> short=${plan.shortSide} v=${plan.videoBitrate} est=${plan.estimate} worth=${plan.worth}")
        if (!plan.worth) return null
        val made = Os.memfd_create("shrink", 0)
        val out = try { ParcelFileDescriptor.dup(made) } finally { Os.close(made) }
        try {
            try {
                withContext(Dispatchers.Main) { encode(context, item, plan, out.fileDescriptor, onProgress) }
            } catch (e: Exception) {
                note("encode failed", e)
                throw e
            }
            return withContext(Dispatchers.IO) {
                Os.lseek(out.fileDescriptor, 0, OsConstants.SEEK_SET)
                val length = Os.fstat(out.fileDescriptor).st_size
                note("encoded $length bytes from ${item.size}")
                // Only worth keeping if it really came out smaller.
                if (length <= 0 || length >= item.size) return@withContext null
                ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(out.fileDescriptor))
                    .use { Chamber.replace(item, it) }
                    .also { note("sealed in place: ${it?.size}") }
            }
        } finally {
            try { out.close() } catch (_: Exception) { }
        }
    }

    /** Runs the encode on the main thread's looper, which Media3 needs, reporting progress as it goes. */
    private suspend fun encode(context: Context, item: Chamber.Item, plan: Plan, into: FileDescriptor, onProgress: (Float) -> Unit): ExportResult {
        val sealed = ProgressiveMediaSource.Factory { SealDataSource(item) }
        val loader = DefaultAssetLoaderFactory(
            context,
            DefaultDecoderFactory.Builder(context).build(),
            Clock.DEFAULT,
            sealed,
            DataSourceBitmapLoader(context),
        )
        val encoders = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(plan.videoBitrate).build())
            .build()
        val done = CompletableDeferred<ExportResult>()
        val transformer = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H265)
            .setEncoderFactory(encoders)
            .setAssetLoaderFactory(loader)
            .setMuxerFactory(MemoryMuxer(into))
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    done.complete(exportResult)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    done.completeExceptionally(exportException)
                }
            })
            .build()
        val effects = if (plan.scaled) Effects(emptyList(), listOf(Presentation.createForShortSide(plan.shortSide))) else Effects.EMPTY
        val edited = EditedMediaItem.Builder(MediaItem.fromUri(Uri.parse("sealed://video")))
            .setEffects(effects)
            .build()
        // The path is only a name here: the muxer writes into the memory file it was handed.
        transformer.start(edited, "/memory/shrink.mp4")
        val holder = ProgressHolder()
        try {
            while (!done.isCompleted) {
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                Chamber.touch()
                delay(250)
            }
            onProgress(1f)
            return done.await()
        } finally {
            if (!done.isCompleted) transformer.cancel()
        }
    }
}

/** Lets Media3 read a sealed video piece by piece, as the player does. */
private class SealDataSource(private val item: Chamber.Item) : BaseDataSource(false) {
    private var reader: Seal.Reader? = null
    private var uri: Uri? = null
    private var pos = 0L
    private var left = 0L

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val r = Chamber.open(item)
        reader = r
        uri = dataSpec.uri
        pos = dataSpec.position
        if (pos > r.length) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        left = if (dataSpec.length != C.LENGTH_UNSET.toLong()) min(dataSpec.length, r.length - pos) else r.length - pos
        transferStarted(dataSpec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left <= 0) return C.RESULT_END_OF_INPUT
        val n = reader?.read(pos, buffer, offset, min(length.toLong(), left).toInt()) ?: -1
        if (n <= 0) return C.RESULT_END_OF_INPUT
        pos += n
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try { reader?.close() } catch (_: Exception) { }
        reader = null
        if (uri != null) {
            uri = null
            transferEnded()
        }
    }
}

/**
 * Writes the new video into an already-open memory file. Android won't let it be opened again
 * by name, so the muxer is handed the file itself.
 */
private class MemoryMuxer(private val into: FileDescriptor) : Muxer.Factory {
    override fun create(path: String): Muxer = try {
        // Its own handle on the same memory, which the muxer closes when it's done.
        Mp4Muxer.Builder(FileOutputStream(Os.dup(into))).build()
    } catch (e: Exception) {
        throw MuxerException("Couldn't start writing", e)
    }

    override fun getSupportedSampleMimeTypes(trackType: Int): ImmutableList<String> = when (trackType) {
        C.TRACK_TYPE_VIDEO -> Mp4Muxer.SUPPORTED_VIDEO_SAMPLE_MIME_TYPES
        C.TRACK_TYPE_AUDIO -> Mp4Muxer.SUPPORTED_AUDIO_SAMPLE_MIME_TYPES
        else -> ImmutableList.of()
    }
}
