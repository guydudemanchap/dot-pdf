package app.dotpdf.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

/** Reads text aloud with the phone's text-to-speech voice. */
class Speaker(context: Context) : TextToSpeech.OnInitListener {
    private val main = Handler(Looper.getMainLooper())
    private val tts = TextToSpeech(context.applicationContext, this)
    private var ready = false
    private var pending: Pair<String, () -> Unit>? = null
    private var onDone: (() -> Unit)? = null
    private var session = 0

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (utteranceId?.startsWith("last-") == true) {
                    val s = utteranceId.removePrefix("last-").toIntOrNull()
                    main.post { if (s == session) onDone?.invoke() }
                }
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                main.post { if (utteranceId?.startsWith("last-") == true) onDone?.invoke() }
            }
        })
        pending?.let { (text, done) -> pending = null; speak(text, done) }
    }

    val available: Boolean get() = ready

    fun speak(text: String, done: () -> Unit) {
        if (!ready) {
            pending = text to done
            return
        }
        session++
        onDone = done
        val parts = chunks(text, (TextToSpeech.getMaxSpeechInputLength() - 100).coerceIn(200, 3800))
        if (parts.isEmpty()) {
            done()
            return
        }
        parts.forEachIndexed { i, part ->
            val id = if (i == parts.lastIndex) "last-$session" else "p$i-$session"
            tts.speak(part, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
        }
    }

    fun stop() {
        session++
        onDone = null
        pending = null
        tts.stop()
    }

    fun shutdown() {
        stop()
        tts.shutdown()
    }

    private fun chunks(text: String, max: Int): List<String> {
        val clean = text.replace(Regex("-\\s*\\n\\s*"), "").replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var rest = clean
        while (rest.length > max) {
            val cut = rest.lastIndexOf(". ", max).takeIf { it > max / 3 }?.plus(1)
                ?: rest.lastIndexOf(' ', max).takeIf { it > max / 3 }
                ?: max
            out.add(rest.substring(0, cut).trim())
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out.add(rest)
        return out
    }
}
