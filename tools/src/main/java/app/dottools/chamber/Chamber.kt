package app.dottools.chamber

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.LruCache
import android.webkit.MimeTypeMap
import app.dottools.core.Backup
import app.dottools.core.Binder
import app.dottools.core.Keyring
import app.dottools.core.Morse
import app.dottools.core.Seal
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import kotlin.math.max

/** A keyed hash whose key lives in the phone's secure hardware and cannot be copied out. */
private class PhoneBinder : Binder {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN).build())
        return gen.generateKey()
    }

    @Synchronized
    override fun mac(data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").apply { init(key()) }.doFinal(data)

    private companion object {
        const val ALIAS = "dot.bind"
    }
}

/** Lets Android's media player and frame grabber read a sealed file piece by piece. */
class SealSource(private val reader: Seal.Reader) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int =
        reader.read(position, buffer, offset, size)

    override fun getSize(): Long = reader.length

    override fun close() = reader.close()
}

/**
 * The sealed space behind the torch. Photos, videos, files and notes are encrypted one by one
 * with their own keys; those keys sit in an index that only the chamber's master key opens; and
 * the master key is only ever unwrapped by the right Morse phrase at the right brightness, on
 * this phone. Nothing is written in the clear, and nothing here is included in Android backups.
 */
object Chamber {
    enum class Kind { PHOTO, VIDEO, AUDIO, FILE, NOTE, SECRET, CHECKLIST }

    enum class WpmTolerance(val label: String) {
        EXACT("Exact"),
        TOLERANT("±3 WPM"),
        ANY("Any"),
    }

    class Item(
        val id: String,
        val kind: Kind,
        val name: String,
        val mime: String,
        val size: Long,
        val added: Long,
        val blob: String,
        val key: ByteArray,
        val thumb: String?,
        val width: Int,
        val height: Int,
        val durationMs: Long,
        val rotation: Int,
    )

    /** [idleSeconds] 0 means never lock for being left untouched (supports 15, 60, 300, 0). */
    data class Prefs(
        val lockOnLeave: Boolean = true,
        val shakeToLock: Boolean = false,
        val faceDownLock: Boolean = false,
        val idleSeconds: Int = 60,
        val name: String = "CHAMBER",
        val sigil: Int = DEFAULT_SIGIL,
        val wpmTolerance: WpmTolerance = WpmTolerance.EXACT,
    ) {
        val idleMinutes: Int get() = idleSeconds / 60
    }

    const val DEFAULT_SIGIL = 0b00100_01110_11111_01110_00100

    class Session(val opened: Keyring.Opened, val secret: String, val level: Int, val wpm: Int)


    val session = MutableStateFlow<Session?>(null)
    val items = MutableStateFlow<List<Item>>(emptyList())
    val prefs = MutableStateFlow(Prefs())
    /** True only on a phone that has never been through the one-time setup. */
    val needsSetup = MutableStateFlow(false)

    /** What a long job is doing right now ("Moving in 3 of 12"), or null. */
    val busy = MutableStateFlow<String?>(null)

    /** A short line to show once inside the chamber, or null. */
    val notice = MutableStateFlow<String?>(null)

    /** When the chamber was last touched, for locking it when left alone. */
    @Volatile var lastActive = 0L
        private set

    fun touch() {
        lastActive = SystemClock.uptimeMillis()
    }

    /** True while one of Android's own file pickers is in front, so leaving for it doesn't lock. */
    @Volatile var away = false

    /** True once any chamber has ever been made, so a phone without one never pays for the check. */
    @Volatile var any = false
        private set

    /** Set only by the debug build's emulator check, which needs to take screenshots. */
    @Volatile var qa = false
    val jump = MutableStateFlow<String?>(null)

    /** The emulator check puts a message in the Morse box through this; its own typing is unreliable. */
    val qaMessage = MutableStateFlow<String?>(null)

    const val MIN_PHRASE = 6

    private lateinit var app: Context
    private lateinit var dir: File
    private lateinit var ring: Keyring
    private val gate = Any()
    private val thumbs = LruCache<String, Bitmap>(96)

    private lateinit var settings: android.content.SharedPreferences

    fun init(context: Context) {
        app = context.applicationContext
        dir = File(app.noBackupFilesDir, "c").apply { mkdirs() }
        ring = Keyring(File(dir, "k"), PhoneBinder())
        settings = app.getSharedPreferences("dottools", Context.MODE_PRIVATE)
        // A phone that already has a chamber never sees the setup; nor does one that has been through it.
        val seen = settings.getBoolean("intro", false)
        needsSetup.value = !seen && !ring.exists()
        if (!seen && ring.exists()) settings.edit().putBoolean("intro", true).apply()
        any = ring.exists()
    }

    /**
     * The one-time setup's seal: makes the first chamber and ends the setup in one step, before the
     * screen changes to the open chamber (which would cancel anything the setup screen still had to do).
     */
    fun setup(phrase: String, level: Int, wpm: Int): String? {
        val problem = create(phrase, level, wpm)
        if (problem == null) finishSetup()
        return problem
    }

    /**
     * Ends the one-time setup, chamber made or skipped. Either way the key file now exists, so its
     * presence on a phone says nothing about whether a chamber was ever made.
     */
    fun finishSetup() {
        try { ring.ensure() } catch (_: Exception) { }
        any = ring.exists()
        settings.edit().putBoolean("intro", true).apply()
        needsSetup.value = false
    }

    // ------------------------------------------------------------ the way in

    /** Letters and digits that count toward a phrase's length. */
    fun weight(phrase: String): Int = Morse.normalize(phrase).count { it != ' ' }

    /** The speeds the torch offers, by name, for showing which one is part of a key. */
    fun speedName(wpm: Int): String = when {
        wpm <= 5 -> "SLOW"
        wpm >= 12 -> "FAST"
        else -> "NORMAL"
    }

    /**
     * Opens the chamber this phrase, brightness and speed belong to, if there is one.
     * A chamber made before the speed counted opens with phrase and brightness alone, once:
     * from then on the speed it was opened at is part of its key too.
     */
    fun knock(phrase: String, level: Int, wpm: Int): Boolean {
        synchronized(gate) {
            if (session.value != null) return true
            if (!any) return false
            val text = Morse.normalize(phrase)
            if (text.isEmpty()) return false
            val secret = Keyring.secret(text, level, wpm)
            return try {
                val opened = if (ring.hint(secret)) ring.open(secret) else null
                if (opened != null) {
                    enter(opened, secret, level, wpm)
                    return true
                }
                // Check ±3 WPM tolerance candidates (fast 2-byte MAC hint avoids slow KDF on misses)
                for (delta in intArrayOf(-1, 1, -2, 2, -3, 3)) {
                    val candidateWpm = (wpm + delta).coerceAtLeast(1)
                    val candSecret = Keyring.secret(text, level, candidateWpm)
                    if (ring.hint(candSecret)) {
                        val cand = ring.open(candSecret)
                        if (cand != null) {
                            val (_, candPrefs) = loadIndex(cand)
                            if (candPrefs.wpmTolerance == WpmTolerance.TOLERANT) {
                                enter(cand, candSecret, level, candidateWpm)
                                return true
                            }
                            cand.master.fill(0)
                        }
                    }
                }
                // Speed-independent key (either WpmTolerance.ANY or pre-speed legacy chamber)
                val legacy = Keyring.secret(text, level)
                val old = if (ring.hint(legacy)) ring.open(legacy) else null
                if (old == null) return false
                val (_, oldPrefs) = loadIndex(old)
                if (oldPrefs.wpmTolerance == WpmTolerance.ANY) {
                    enter(old, legacy, level, wpm)
                    return true
                }
                ring.rewrap(old, secret)
                enter(old, secret, level, wpm)
                notice.value = "SPEED ${speedName(wpm)} BOUND"
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    /** Makes a chamber for this phrase, brightness and speed, and opens it. Null on success, or what went wrong. */
    fun create(phrase: String, level: Int, wpm: Int): String? {
        synchronized(gate) {
            if (knock(phrase, level, wpm)) return null
            val secret = Keyring.secret(phrase, level, wpm)
            return try {
                val opened = ring.create(secret)
                any = true
                items.value = emptyList()
                prefs.value = Prefs()
                touch()
                session.value = Session(opened, secret, level, wpm)
                saveIndex()
                null
            } catch (_: Keyring.Full) {
                "This phone can't hold another one."
            } catch (_: Exception) {
                "This phone's secure storage isn't answering. Restart the phone and try again."
            }
        }
    }

    /**
     * Makes another chamber from inside this one, with its own key. It is sealed empty and left
     * closed; it opens from the torch like any other. Null on success, or why not.
     */
    fun createAnother(phrase: String, level: Int, wpm: Int): String? {
        synchronized(gate) {
            if (session.value == null) return "The chamber is locked."
            if (weight(phrase) < MIN_PHRASE) return "Use at least $MIN_PHRASE letters or numbers."
            val secret = Keyring.secret(phrase, level, wpm)
            return try {
                if (ring.hint(secret) && ring.open(secret) != null) return "That key already opens a chamber."
                val made = ring.create(secret)
                val root = JSONObject().put("v", 1).put("prefs", JSONObject()).put("items", JSONArray())
                Seal.write(indexFile(made), made.master, root.toString().toByteArray(Charsets.UTF_8))
                made.master.fill(0)
                null
            } catch (_: Keyring.Full) {
                "This phone can't hold another one."
            } catch (_: Exception) {
                "That didn't work."
            }
        }
    }

    private fun enter(opened: Keyring.Opened, secret: String, level: Int, wpm: Int) {
        val (list, p) = loadIndex(opened)
        items.value = list
        prefs.value = p
        touch()
        session.value = Session(opened, secret, level, wpm)
    }

    /** Closes the chamber. Never waits for anything, so it is safe from any thread. */
    fun lock() {
        if (qa && session.value != null) android.util.Log.w("DotShrink", "locking", Throwable())
        session.value = null
        items.value = emptyList()
        busy.value = null
        notice.value = null
        thumbs.evictAll()
    }

    /** The app is going to the background. */
    fun leaving() {
        if (session.value != null && prefs.value.lockOnLeave && !away) lock()
    }

    // ------------------------------------------------------------ index

    private fun indexFile(o: Keyring.Opened) = File(dir, o.indexId)
    private fun indexSpare(o: Keyring.Opened) = File(dir, o.indexId + "1")

    private fun loadIndex(o: Keyring.Opened): Pair<List<Item>, Prefs> {
        for (f in listOf(indexFile(o), indexSpare(o))) {
            if (!f.exists()) continue
            try {
                return parse(String(Seal.read(f, o.master), Charsets.UTF_8))
            } catch (_: Exception) {
                // Cut off mid-write once; the spare copy from the save before is tried next.
            }
        }
        return emptyList<Item>() to Prefs()
    }

    private fun parse(json: String): Pair<List<Item>, Prefs> {
        val root = JSONObject(json)
        val arr = root.optJSONArray("items") ?: JSONArray()
        val list = (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val blob = o.getString("blob")
            if (!File(dir, blob).exists()) return@mapNotNull null
            val mime = o.optString("mime", "application/octet-stream")
            val stored = Kind.entries.firstOrNull { it.name == o.optString("kind") } ?: Kind.FILE
            Item(
                id = o.getString("id"),
                kind = if (stored == Kind.FILE && mime.startsWith("audio/")) Kind.AUDIO else stored,
                name = o.optString("name", "File"),
                mime = mime,
                size = o.optLong("size"),
                added = o.optLong("added"),
                blob = blob,
                key = Keyring.unhex(o.getString("key")),
                thumb = o.optString("thumb", "").ifEmpty { null },
                width = o.optInt("w"),
                height = o.optInt("h"),
                durationMs = o.optLong("dur"),
                rotation = o.optInt("rot"),
            )
        }
        val s = root.optJSONObject("prefs")
        val legacyMins = s?.optInt("idleMinutes", 1) ?: 1
        val idleSecs = if (s != null && s.has("idleSeconds")) s.optInt("idleSeconds", 60) else legacyMins * 60
        val tol = WpmTolerance.entries.firstOrNull { it.name == s?.optString("wpmTol") } ?: WpmTolerance.EXACT
        return list to Prefs(
            lockOnLeave = s?.optBoolean("lockOnLeave", true) ?: true,
            shakeToLock = s?.optBoolean("shakeToLock", false) ?: false,
            faceDownLock = s?.optBoolean("faceDownLock", false) ?: false,
            idleSeconds = idleSecs,
            name = s?.optString("name", "CHAMBER")?.takeIf { it.isNotBlank() } ?: "CHAMBER",
            sigil = if (s != null && s.has("sigil")) s.optInt("sigil", DEFAULT_SIGIL) else DEFAULT_SIGIL,
            wpmTolerance = tol,
        )
    }

    private fun describe(i: Item, withKeys: Boolean): JSONObject {
        val o = JSONObject()
            .put("kind", i.kind.name).put("name", i.name).put("mime", i.mime).put("size", i.size)
            .put("added", i.added).put("w", i.width).put("h", i.height).put("dur", i.durationMs).put("rot", i.rotation)
        if (withKeys) o.put("id", i.id).put("blob", i.blob).put("key", Keyring.hex(i.key)).put("thumb", i.thumb ?: "")
        return o
    }

    /** Call with [gate] held. */
    private fun saveIndex() {
        val s = session.value ?: return
        val arr = JSONArray()
        items.value.forEach { arr.put(describe(it, withKeys = true)) }
        val p = prefs.value
        val prefsJson = JSONObject()
            .put("lockOnLeave", p.lockOnLeave)
            .put("shakeToLock", p.shakeToLock)
            .put("faceDownLock", p.faceDownLock)
            .put("idleSeconds", p.idleSeconds)
            .put("idleMinutes", p.idleSeconds / 60)
            .put("name", p.name)
            .put("sigil", p.sigil)
            .put("wpmTol", p.wpmTolerance.name)
        val root = JSONObject()
            .put("v", 1)
            .put("prefs", prefsJson)
            .put("items", arr)
        val tmp = File(dir, s.opened.indexId + "t")
        Seal.write(tmp, s.opened.master, root.toString().toByteArray(Charsets.UTF_8))
        val cur = indexFile(s.opened)
        val spare = indexSpare(s.opened)
        if (cur.exists()) {
            spare.delete()
            cur.renameTo(spare)
        }
        if (!tmp.renameTo(cur)) {
            tmp.copyTo(cur, overwrite = true)
            tmp.delete()
        }
    }

    fun setPrefs(change: (Prefs) -> Prefs) {
        synchronized(gate) {
            if (session.value == null) return
            prefs.value = change(prefs.value)
            saveIndex()
        }
    }

    // ------------------------------------------------------------ moving in

    private fun newName(): String = Keyring.hex(Seal.randomBytes(16))

    private fun nameOf(uri: Uri): String {
        try {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "File"
    }

    private fun mimeOf(uri: Uri, name: String): String {
        app.contentResolver.getType(uri)?.takeIf { it != "application/octet-stream" }?.let { return it }
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    /** Seals each file into the chamber. Returns the ones that made it in, so their originals can be removed. */
    fun addAll(uris: List<Uri>): List<Uri> {
        val start = session.value ?: return emptyList()
        val done = ArrayList<Uri>()
        uris.forEachIndexed { i, uri ->
            if (session.value !== start) return done
            busy.value = if (uris.size == 1) "Moving in" else "Moving in ${i + 1} of ${uris.size}"
            val name = nameOf(uri)
            val ok = try {
                val src = app.contentResolver.openInputStream(uri)
                src != null && src.use { seal(start, name, mimeOf(uri, name), System.currentTimeMillis(), it, null) != null }
            } catch (_: Exception) {
                false
            }
            if (ok) done.add(uri)
        }
        if (session.value === start) busy.value = null
        return done
    }

    /** Seals a few bytes made inside the app. */
    fun addBytes(name: String, mime: String, bytes: ByteArray): Item? {
        val s = session.value ?: return null
        return seal(s, name, mime, System.currentTimeMillis(), bytes.inputStream(), null)
    }

    /**
     * Writes one item: the data sealed under a fresh key, then (for pictures and videos) a small
     * sealed preview made by reading the sealed copy back, which also proves the copy is good.
     */
    /**
     * Seals [data] as the new form of [old] (a video made smaller), in the same place in the list and
     * under the same id, then removes the old one. Null if it couldn't be sealed or the chamber locked.
     */
    fun replace(old: Item, data: InputStream): Item? {
        val s = session.value ?: return null
        val name = old.name.substringBeforeLast('.', old.name) + ".mp4"
        return seal(s, name, "video/mp4", old.added, data, old.kind, replacing = old)
    }

    private fun seal(s: Session, name: String, mime: String, added: Long, data: InputStream, forceKind: Kind?, replacing: Item? = null): Item? {
        val key = Seal.newKey()
        val blob = newName()
        val file = File(dir, blob)
        var thumbName: String? = null
        try {
            Seal.Writer(file.outputStream(), key).use { data.copyTo(it, 64 * 1024) }
            var kind = forceKind ?: when {
                mime.startsWith("image/") -> Kind.PHOTO
                mime.startsWith("video/") -> Kind.VIDEO
                mime.startsWith("audio/") -> Kind.AUDIO
                else -> Kind.FILE
            }
            var w = 0
            var h = 0
            var dur = 0L
            var rot = 0
            var small: Bitmap? = null
            var size = 0L
            val reader = Seal.Reader(file, key)
            try {
                size = reader.length
                when (kind) {
                    Kind.PHOTO -> {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeStream(reader.stream(), null, bounds)
                        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                            w = bounds.outWidth
                            h = bounds.outHeight
                            rot = rotationOf(reader)
                            small = decode(reader, 360, rot)
                        }
                        // A picture this phone can't draw (some camera raw files) is kept as a plain file.
                        if (small == null) kind = Kind.FILE
                    }
                    Kind.AUDIO -> {
                        val grab = MediaMetadataRetriever()
                        try {
                            grab.setDataSource(SealSource(reader))
                            dur = grab.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        } catch (_: Exception) {
                        } finally {
                            try { grab.release() } catch (_: Exception) { }
                        }
                    }
                    Kind.VIDEO -> {
                        val grab = MediaMetadataRetriever()
                        try {
                            grab.setDataSource(SealSource(reader))
                            dur = grab.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                            w = grab.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                            h = grab.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                            rot = grab.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                            small = grab.frameAtTime?.let { shrink(it, 360) }
                        } catch (_: Exception) {
                            // No preview; it may still play.
                        } finally {
                            try { grab.release() } catch (_: Exception) { }
                        }
                    }
                    else -> Unit
                }
            } finally {
                reader.close()
            }
            small?.let { bmp ->
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
                thumbName = newName()
                Seal.write(File(dir, thumbName!!), key, out.toByteArray())
            }
            val item = Item(replacing?.id ?: newName(), kind, name, mime, size, added, blob, key, thumbName, w, h, dur, rot)
            synchronized(gate) {
                if (session.value !== s) throw IllegalStateException("Locked while moving in")
                val now = items.value
                items.value = if (replacing != null && now.any { it.id == replacing.id }) {
                    now.map { if (it.id == replacing.id) item else it }
                } else {
                    listOf(item) + now
                }
                saveIndex()
                if (replacing != null) {
                    File(dir, replacing.blob).delete()
                    replacing.thumb?.let { File(dir, it).delete() }
                    thumbs.remove(replacing.id)
                }
            }
            small?.let { thumbs.put(item.id, it) }
            return item
        } catch (_: Exception) {
            file.delete()
            thumbName?.let { File(dir, it).delete() }
            return null
        }
    }

    /**
     * Splits moved-in files into ones Android's media store knows (deleted through its own prompt,
     * which works for anything on the phone) and the rest (deleted directly, where the app holding them allows).
     */
    fun mediaUris(uris: List<Uri>): Pair<List<Uri>, List<Uri>> {
        if (Build.VERSION.SDK_INT < 30) return emptyList<Uri>() to uris
        val media = ArrayList<Uri>()
        val other = ArrayList<Uri>()
        for (u in uris) {
            val m = try { MediaStore.getMediaUri(app, u) } catch (_: Exception) { null }
            if (m != null) media.add(m) else other.add(u)
        }
        return media to other
    }

    /** Deletes documents directly. Returns how many went. */
    fun deleteDocuments(uris: List<Uri>): Int {
        var n = 0
        for (uri in uris) {
            try {
                if (DocumentsContract.deleteDocument(app.contentResolver, uri)) n++
            } catch (_: Exception) {
                // The app holding it doesn't allow deleting from here.
            }
        }
        return n
    }

    // ------------------------------------------------------------ sealing as it is made

    /** A sealed file being written now (a voice note while it records). */
    class Sealing(val blob: String, val file: File, val key: ByteArray, val session: Session)

    fun startSealing(): Sealing? {
        val s = session.value ?: return null
        val blob = newName()
        return Sealing(blob, File(dir, blob), Seal.newKey(), s)
    }

    /** Adds a finished sealed file to the chamber. Null if it was locked meanwhile (the file is then removed). */
    fun finishSealing(sealing: Sealing, kind: Kind, name: String, mime: String, durationMs: Long): Item? {
        try {
            val size = Seal.Reader(sealing.file, sealing.key).use { it.length }
            val item = Item(newName(), kind, name, mime, size, System.currentTimeMillis(), sealing.blob, sealing.key, null, 0, 0, durationMs, 0)
            synchronized(gate) {
                if (session.value !== sealing.session) throw IllegalStateException("Locked")
                items.value = listOf(item) + items.value
                saveIndex()
            }
            return item
        } catch (_: Exception) {
            sealing.file.delete()
            return null
        }
    }

    fun abandon(sealing: Sealing) {
        sealing.file.delete()
    }

    // ------------------------------------------------------------ looking

    fun resolver(): android.content.ContentResolver = app.contentResolver

    fun open(item: Item): Seal.Reader = Seal.Reader(File(dir, item.blob), item.key)

    private fun rotationOf(reader: Seal.Reader): Int = try {
        when (ExifInterface(reader.stream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (_: Exception) {
        0
    }

    private fun decode(reader: Seal.Reader, maxSide: Int, rotation: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(reader.stream(), null, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bmp = BitmapFactory.decodeStream(reader.stream(), null, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        if (rotation == 0) return bmp
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
    }

    private fun shrink(bmp: Bitmap, maxSide: Int): Bitmap {
        val big = max(bmp.width, bmp.height)
        if (big <= maxSide) return bmp
        val f = maxSide.toFloat() / big
        return Bitmap.createScaledBitmap(bmp, (bmp.width * f).toInt().coerceAtLeast(1), (bmp.height * f).toInt().coerceAtLeast(1), true)
    }

    fun cachedThumb(item: Item): Bitmap? = thumbs.get(item.id)

    fun thumb(item: Item): Bitmap? {
        thumbs.get(item.id)?.let { return it }
        val name = item.thumb ?: return null
        return try {
            val bytes = Seal.read(File(dir, name), item.key)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { thumbs.put(item.id, it) }
        } catch (_: Exception) {
            null
        }
    }

    /** The whole picture, scaled to fit a screen. */
    fun picture(item: Item, maxSide: Int = 2400): Bitmap? = try {
        open(item).use { decode(it, maxSide, item.rotation) }
    } catch (_: Throwable) {
        null
    }

    /** A text file or note, up to two megabytes of it. */
    fun text(item: Item): String = try {
        open(item).use { r ->
            val n = minOf(r.length, 2L * 1024 * 1024).toInt()
            val buf = ByteArray(n)
            var done = 0
            while (done < n) {
                val got = r.read(done.toLong(), buf, done, n - done)
                if (got <= 0) break
                done += got
            }
            String(buf, 0, done, Charsets.UTF_8)
        }
    } catch (_: Exception) {
        ""
    }

    // ------------------------------------------------------------ notes

    private fun titleOf(text: String): String =
        text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.take(60) ?: "Note"

    /** Saves a note. A new one when [id] is null; an empty one is removed. Returns the note's id, or null. */
    fun saveNote(id: String?, text: String): String? {
        val s = session.value ?: return id
        val old = id?.let { want -> items.value.firstOrNull { it.id == want } }
        if (text.isBlank()) {
            old?.let { delete(it) }
            return null
        }
        val key = Seal.newKey()
        val blob = newName()
        val bytes = text.toByteArray(Charsets.UTF_8)
        return try {
            Seal.write(File(dir, blob), key, bytes)
            val item = Item(
                old?.id ?: newName(), Kind.NOTE, titleOf(text), "text/plain", bytes.size.toLong(),
                old?.added ?: System.currentTimeMillis(), blob, key, null, 0, 0, 0L, 0,
            )
            synchronized(gate) {
                if (session.value !== s) throw IllegalStateException("Locked")
                items.value = if (old == null) listOf(item) + items.value else items.value.map { if (it.id == old.id) item else it }
                saveIndex()
            }
            old?.let { File(dir, it.blob).delete() }
            item.id
        } catch (_: Exception) {
            File(dir, blob).delete()
            id
        }
    }

    /** Saves an encrypted structured record (Kind.SECRET or Kind.CHECKLIST) as JSON. */
    fun saveStructured(id: String?, kind: Kind, title: String, payloadJson: String): String? {
        val s = session.value ?: return id
        val old = id?.let { want -> items.value.firstOrNull { it.id == want } }
        val key = Seal.newKey()
        val blob = newName()
        val bytes = payloadJson.toByteArray(Charsets.UTF_8)
        val cleanTitle = title.trim().ifEmpty { if (kind == Kind.SECRET) "Secret" else "Checklist" }.take(60)
        return try {
            Seal.write(File(dir, blob), key, bytes)
            val item = Item(
                old?.id ?: newName(), kind, cleanTitle, "application/json", bytes.size.toLong(),
                old?.added ?: System.currentTimeMillis(), blob, key, null, 0, 0, 0L, 0,
            )
            synchronized(gate) {
                if (session.value !== s) throw IllegalStateException("Locked")
                items.value = if (old == null) listOf(item) + items.value else items.value.map { if (it.id == old.id) item else it }
                saveIndex()
            }
            old?.let { File(dir, it.blob).delete() }
            item.id
        } catch (_: Exception) {
            File(dir, blob).delete()
            id
        }
    }

    // ------------------------------------------------------------ moving out, removing

    /** Writes a readable copy wherever the user chose. The sealed one stays. */
    fun export(item: Item, to: Uri): Boolean = try {
        val out = app.contentResolver.openOutputStream(to) ?: throw IllegalStateException()
        out.use { o -> open(item).use { it.stream().copyTo(o, 64 * 1024) } }
        true
    } catch (_: Exception) {
        false
    }

    /** Writes readable copies of several items into a folder the user picked. Returns how many. */
    fun exportAll(list: List<Item>, tree: Uri): Int {
        var n = 0
        val parent = try {
            DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        } catch (_: Exception) {
            return 0
        }
        list.forEachIndexed { i, item ->
            busy.value = "Moving out ${i + 1} of ${list.size}"
            try {
                val made = DocumentsContract.createDocument(app.contentResolver, parent, item.mime, item.name)
                if (made != null && export(item, made)) n++
            } catch (_: Exception) {
            }
        }
        busy.value = null
        return n
    }

    fun deleteAll(list: List<Item>) {
        synchronized(gate) {
            if (session.value == null) return
            val gone = list.map { it.id }.toSet()
            items.value = items.value.filterNot { it.id in gone }
            saveIndex()
        }
        list.forEach { i ->
            File(dir, i.blob).delete()
            i.thumb?.let { File(dir, it).delete() }
            thumbs.remove(i.id)
        }
    }

    fun delete(item: Item) {
        synchronized(gate) {
            if (session.value == null) return
            items.value = items.value.filterNot { it.id == item.id }
            saveIndex()
            File(dir, item.blob).delete()
            item.thumb?.let { File(dir, it).delete() }
            thumbs.remove(item.id)
        }
    }

    /** Erases the open chamber: its files, its index and its key. */
    fun destroy() {
        synchronized(gate) {
            val s = session.value ?: return
            items.value.forEach { i ->
                File(dir, i.blob).delete()
                i.thumb?.let { File(dir, it).delete() }
            }
            indexFile(s.opened).delete()
            indexSpare(s.opened).delete()
            try { ring.erase(s.opened.slot) } catch (_: Exception) { }
            lock()
        }
    }

    /** Gives the open chamber a new phrase, brightness, speed, and WPM tolerance. Null on success. */
    fun rekey(phrase: String, level: Int, wpm: Int, tolerance: WpmTolerance = prefs.value.wpmTolerance): String? {
        synchronized(gate) {
            val s = session.value ?: return "The chamber is locked."
            if (weight(phrase) < MIN_PHRASE) return "Use at least $MIN_PHRASE letters or numbers."
            val secret = if (tolerance == WpmTolerance.ANY) Keyring.secret(phrase, level) else Keyring.secret(phrase, level, wpm)
            return try {
                if (secret != s.secret) {
                    if (ring.hint(secret) && ring.open(secret) != null) return "Choose a different phrase."
                    ring.rewrap(s.opened, secret)
                    session.value = Session(s.opened, secret, level, wpm)
                }
                prefs.value = prefs.value.copy(wpmTolerance = tolerance)
                saveIndex()
                null
            } catch (_: Exception) {
                "That didn't work. The old way in still works."
            }
        }
    }

    // ------------------------------------------------------------ sealed backup

    fun backup(to: Uri): Boolean {
        val s = session.value ?: return false
        val list = items.value
        return try {
            val out = app.contentResolver.openOutputStream(to) ?: return false
            val entries = list.map { i ->
                val small = i.thumb?.let { name -> try { Seal.read(File(dir, name), i.key) } catch (_: Exception) { null } }
                Backup.Entry(describe(i, withKeys = false).toString(), i.size, small) {
                    val r = open(i)
                    object : FilterInputStream(r.stream()) {
                        override fun close() = r.close()
                    }
                }
            }
            busy.value = "Sealing"
            Backup.write(out, s.secret, entries) { i -> busy.value = "Sealing ${i + 1} of ${list.size}" }
            true
        } catch (_: Exception) {
            false
        } finally {
            busy.value = null
        }
    }

    /**
     * Opens a sealed backup with its phrase, brightness and speed, and moves everything in it into
     * the open chamber. Null on success, or what went wrong.
     */
    fun restore(from: Uri, phrase: String, level: Int, wpm: Int): String? {
        val start = session.value ?: return "The chamber is locked."
        val temp = File(app.cacheDir, "in-" + newName())
        try {
            busy.value = "Opening the backup"
            val src = app.contentResolver.openInputStream(from) ?: return "That file couldn't be read."
            src.use { s -> temp.outputStream().use { s.copyTo(it, 64 * 1024) } }
            // Backups made before the speed counted are locked with phrase and brightness alone.
            val secret = try {
                Backup.read(temp, Keyring.secret(phrase, level, wpm), { _, _, _, _, _ -> throw Found() }, { })
                Keyring.secret(phrase, level, wpm)
            } catch (_: Found) {
                Keyring.secret(phrase, level, wpm)
            } catch (_: Backup.WrongSecret) {
                Keyring.secret(phrase, level)
            }
            var failed = 0
            var brought = 0
            Backup.read(
                temp, secret,
                onEntry = { i, count, meta, _, data ->
                    if (session.value !== start) throw IllegalStateException("Locked")
                    busy.value = "Bringing in ${i + 1} of $count"
                    val o = JSONObject(meta)
                    val kind = Kind.entries.firstOrNull { it.name == o.optString("kind") }
                    val item = seal(start, o.optString("name", "File"), o.optString("mime", "application/octet-stream"), o.optLong("added"), data, kind)
                    if (item == null) failed++ else brought++
                },
                onThumb = { },
            )
            return if (failed == 0) null else "$brought brought in, $failed couldn't be"
        } catch (_: Backup.WrongSecret) {
            return "That key doesn't open this backup"
        } catch (e: IllegalStateException) {
            return e.message ?: "That didn't work."
        } catch (_: Exception) {
            return "Not a Dot Tools backup, or it is damaged"
        } finally {
            temp.delete()
            busy.value = null
        }
    }
}

/** Thrown to stop reading a backup once it is known to open. */
private class Found : RuntimeException()
