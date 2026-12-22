package app.dottools.core

/**
 * International Morse code (ITU-R M.1677) and light-signal timing.
 * A dot is one unit, a dash three; one unit between marks, three between letters, seven between words.
 */
object Morse {
    private val table: Map<Char, String> = mapOf(
        'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".", 'F' to "..-.",
        'G' to "--.", 'H' to "....", 'I' to "..", 'J' to ".---", 'K' to "-.-", 'L' to ".-..",
        'M' to "--", 'N' to "-.", 'O' to "---", 'P' to ".--.", 'Q' to "--.-", 'R' to ".-.",
        'S' to "...", 'T' to "-", 'U' to "..-", 'V' to "...-", 'W' to ".--", 'X' to "-..-",
        'Y' to "-.--", 'Z' to "--..",
        '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--", '4' to "....-",
        '5' to ".....", '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----.",
        '.' to ".-.-.-", ',' to "--..--", '?' to "..--..", '\'' to ".----.", '!' to "-.-.--",
        '/' to "-..-.", '(' to "-.--.", ')' to "-.--.-", '&' to ".-...", ':' to "---...",
        ';' to "-.-.-.", '=' to "-...-", '+' to ".-.-.", '-' to "-....-", '"' to ".-..-.",
        '@' to ".--.-.",
    )

    fun code(c: Char): String? = table[c.uppercaseChar()]

    private val back: Map<String, Char> by lazy { table.entries.associate { (k, v) -> v to k } }

    /** ".-" → 'A'. Null for a pattern that isn't a letter, digit or sign. */
    fun letter(code: String): Char? = back[code]

    /** Letters and digits in order, for a reference chart. */
    val chart: List<Pair<Char, String>> by lazy { (('A'..'Z') + ('0'..'9')).map { it to table.getValue(it) } }

    /** Upper-case, keep only what Morse can send, single spaces between words. */
    fun normalize(text: String): String =
        text.uppercase()
            .map { if (it.isWhitespace()) ' ' else it }
            .filter { it == ' ' || table.containsKey(it) }
            .joinToString("")
            .replace(Regex(" +"), " ")
            .trim()

    /** "SOS" → "... --- ..."; words are separated by " / ". */
    fun encode(text: String): String =
        normalize(text).split(' ').filter { it.isNotEmpty() }
            .joinToString(" / ") { w -> w.map { table.getValue(it) }.joinToString(" ") }

    /** Milliseconds per unit at a speed in words per minute (the PARIS standard: 50 units a word). */
    fun unitMs(wpm: Int): Long = (1200L / wpm.coerceIn(3, 40)).coerceAtLeast(30L)

    /**
     * The flashes for a message, ending with a word gap so a repeat is spaced correctly.
     * Each step remembers which character of [normalize]d text it belongs to, for highlighting.
     */
    fun timeline(text: String, unitMs: Long): List<Step> {
        val t = normalize(text)
        val out = ArrayList<Step>()
        for ((i, c) in t.withIndex()) {
            if (c == ' ') {
                // The letter gap (3) already follows the last letter; a word gap is 7 in all.
                extendGap(out, 4 * unitMs, -1)
                continue
            }
            val marks = table.getValue(c)
            for ((m, mark) in marks.withIndex()) {
                out.add(Step(true, if (mark == '.') unitMs else 3 * unitMs, i))
                out.add(Step(false, if (m == marks.lastIndex) 3 * unitMs else unitMs, i))
            }
        }
        if (out.isNotEmpty()) extendGap(out, 4 * unitMs, -1)
        return out
    }

    private fun extendGap(out: MutableList<Step>, extra: Long, index: Int) {
        val last = out.lastOrNull()
        if (last != null && !last.on) out[out.lastIndex] = last.copy(ms = last.ms + extra) else out.add(Step(false, extra, index))
    }
}

/** One stretch of the light: on or off, for so long, belonging to a character (−1 for none). */
data class Step(val on: Boolean, val ms: Long, val charIndex: Int = -1)

/** Ready-made light signals. Morse ones are sent at a speed that's easy to read by eye. */
enum class Signal(val title: String, val text: String?, val note: String) {
    SOS("SOS", "SOS", "··· ––– ···, the international distress signal."),
    ALPINE("Alpine", null, "Alpine distress: six flashes a minute, then a minute's pause. Used by mountain rescue; the reply is three a minute."),
    BEACON("Beacon", null, "A short flash every two seconds, so people can find you."),
    STROBE("Strobe", null, "Fast flashing to draw attention. Avoid it near anyone sensitive to flashing light."),
    HELP("HELP", "HELP", "The word HELP in Morse."),
    OK("I'm OK", "OK", "OK in Morse, to answer someone signalling you."),
    ;

    fun steps(unitMs: Long = Morse.unitMs(8)): List<Step> = when (this) {
        ALPINE -> List(6) { listOf(Step(true, 1000), Step(false, 9000)) }.flatten() + Step(false, 60_000)
        BEACON -> listOf(Step(true, 250), Step(false, 1750))
        STROBE -> listOf(Step(true, 90), Step(false, 110))
        else -> Morse.timeline(text!!, unitMs)
    }
}
