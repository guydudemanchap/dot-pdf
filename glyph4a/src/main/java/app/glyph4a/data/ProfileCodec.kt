package app.glyph4a.data

import app.glyph4a.core.CeilingFinalePattern
import app.glyph4a.core.ChargeFillPattern
import app.glyph4a.core.LowBatteryPattern
import app.glyph4a.core.ShakePeekStyle
import app.glyph4a.core.SoundMapping

/**
 * Zero-dependency pure-Kotlin JSON serializer/parser for full Glyph (4a) profile backup/restore,
 * DataStore persistence, and Composer slot JSON import/export. Works identically on Android & JVM tests.
 */
object ProfileCodec {

    fun encodeConfig(c: GlyphConfig): String = encodeAny(configToMap(c))

    fun decodeConfig(raw: String): GlyphConfig? = runCatching {
        if (raw.isBlank()) return null
        val root = parseJson(raw) as? Map<*, *> ?: return null
        if (root.isEmpty()) return null
        val hasKnownKey = root.keys.any { it in KNOWN_CONFIG_KEYS }
        if (!hasKnownKey) return null
        mapToConfig(root)
    }.getOrNull()

    fun encodeComposerSlot(slot: ComposerSlot): String = encodeAny(slotToMap(slot))

    fun decodeComposerSlot(raw: String, fallbackIndex: Int = 0): ComposerSlot? = runCatching {
        if (raw.isBlank()) return null
        val m = parseJson(raw) as? Map<*, *> ?: return null
        val rawSteps = m["steps"] as? List<*> ?: return null
        if (rawSteps.isEmpty()) return null
        mapToSlot(m, fallbackIndex)
    }.getOrNull()

    private val KNOWN_CONFIG_KEYS = setOf(
        "schema", "sfxMuted", "audioChannel", "globalHapticPunch", "masterBrightnessCapPct",
        "nightDimEnabled", "chargeEnabled", "chargeCeilingPct", "chargeFillPattern",
        "lowBatteryEnabled", "volumeMirrorEnabled", "shakePeekEnabled", "soundSlots",
        "eventTuning", "composerSlots",
    )

    private fun configToMap(c: GlyphConfig): Map<String, Any?> = linkedMapOf(
        "schema" to 2,
        "sfxMuted" to c.sfxMuted,
        "audioChannel" to c.audioChannel.name,
        "globalHapticPunch" to c.globalHapticPunch.name,
        "masterBrightnessCapPct" to c.masterBrightnessCapPct,
        "nightDimEnabled" to c.nightDimEnabled,
        "nightDimStartHour" to c.nightDimStartHour,
        "nightDimEndHour" to c.nightDimEndHour,
        "nightDimMaxHwLight" to c.nightDimMaxHwLight,
        "lowBatteryCooldown" to c.lowBatteryCooldown.name,
        "respectDnd" to c.respectDnd,
        "chargeEnabled" to c.chargeEnabled,
        "chargeCeilingPct" to c.chargeCeilingPct,
        "chargeScaleMode" to c.chargeScaleMode.name,
        "chargeFillPattern" to c.chargeFillPattern.name,
        "ceilingFinalePattern" to c.ceilingFinalePattern.name,
        "lowBatteryEnabled" to c.lowBatteryEnabled,
        "lowBatteryThresholdPct" to c.lowBatteryThresholdPct,
        "lowBatteryPattern" to c.lowBatteryPattern.name,
        "reverseShareEnabled" to c.reverseShareEnabled,
        "reverseFloorPct" to c.reverseFloorPct,
        "volumeMirrorEnabled" to c.volumeMirrorEnabled,
        "volumeMechanicalTick" to c.volumeMechanicalTick,
        "progressMirrorEnabled" to c.progressMirrorEnabled,
        "shakePeekEnabled" to c.shakePeekEnabled,
        "shakePeekStyle" to c.shakePeekStyle.name,
        "shakeHoldMs" to c.shakeHoldMs,
        "shakeSensitivity" to c.shakeSensitivity.toDouble(),
        "soundMapping" to c.soundMapping.name,
        "soundSensitivity" to c.soundSensitivity.toDouble(),
        "metronomeBpm" to c.metronomeBpm,
        "metronomeBeats" to c.metronomeBeats,
        "metronomeClick" to c.metronomeClick,
        "dbGuardThreshold" to c.dbGuardThreshold,
        "stopLightBest" to c.stopLightBest,
        "echoBest" to c.echoBest,
        "soundSlots" to EventSlot.entries.associate { slot ->
            val s = c.soundFor(slot)
            slot.name to linkedMapOf(
                "sourceType" to s.sourceType.name,
                "chime" to s.chime.name,
                "customUri" to s.customUri,
                "customTitle" to s.customTitle,
                "trimStartMs" to s.trimStartMs,
                "maxDuration" to s.maxDuration.name,
                "gainPct" to s.gainPct,
                "syncGlyphToAudio" to s.syncGlyphToAudio,
            )
        },
        "eventTuning" to EventSlot.entries.associate { slot ->
            val t = c.tuningFor(slot)
            slot.name to linkedMapOf(
                "customPatternSlot" to t.customPatternSlot,
                "speed" to t.speed.toDouble(),
                "brightnessCapPct" to t.brightnessCapPct,
                "hapticPunch" to t.hapticPunch.name,
                "repeatCount" to t.repeatCount,
            )
        },
        "composerSlots" to c.composerSlots.map { slotToMap(it) },
    )

    private fun slotToMap(s: ComposerSlot): Map<String, Any?> = linkedMapOf(
        "device" to "DEVICE_25111",
        "index" to s.index,
        "name" to s.name,
        "bpm" to s.bpm,
        "steps" to s.steps.map { col -> col.map { it } },
    )

    private fun mapToSlot(m: Map<*, *>, fallbackIndex: Int): ComposerSlot {
        val idx = (m["index"] as? Number)?.toInt()?.coerceIn(0, 5) ?: fallbackIndex
        val name = (m["name"] as? String)?.takeIf { it.isNotBlank() }?.take(24) ?: "Slot ${idx + 1}"
        val bpm = (m["bpm"] as? Number)?.toInt()?.coerceIn(60, 240) ?: 140
        val rawSteps = m["steps"] as? List<*>
        val steps = List(16) { colIdx ->
            val rawCol = rawSteps?.getOrNull(colIdx) as? List<*>
            IntArray(6) { r -> ((rawCol?.getOrNull(r) as? Number)?.toInt() ?: 0).coerceIn(0, 5) }
        }
        return ComposerSlot(idx, name, bpm, steps)
    }

    private fun mapToConfig(m: Map<*, *>): GlyphConfig {
        val d = GlyphConfig()
        val defSounds = defaultSoundSlots()
        val defTuning = defaultEventTuning()

        val rawSounds = m["soundSlots"] as? Map<*, *>
        val soundSlots = EventSlot.entries.associateWith { slot ->
            val sm = rawSounds?.get(slot.name) as? Map<*, *>
            val ds = defSounds.getValue(slot)
            if (sm == null) ds else SoundSlotConfig(
                sourceType = parseEnum(sm["sourceType"] as? String, SoundSourceType.entries, ds.sourceType),
                chime = parseEnum(sm["chime"] as? String, BuiltInChime.entries, ds.chime),
                customUri = sm["customUri"] as? String,
                customTitle = sm["customTitle"] as? String,
                trimStartMs = (sm["trimStartMs"] as? Number)?.toLong()?.coerceIn(0L, 10_000L) ?: ds.trimStartMs,
                maxDuration = parseEnum(sm["maxDuration"] as? String, SoundMaxDuration.entries, ds.maxDuration),
                gainPct = (sm["gainPct"] as? Number)?.toInt()?.coerceIn(20, 150) ?: ds.gainPct,
                syncGlyphToAudio = (sm["syncGlyphToAudio"] as? Boolean) ?: ds.syncGlyphToAudio,
            )
        }

        val rawTuning = m["eventTuning"] as? Map<*, *>
        val eventTuning = EventSlot.entries.associateWith { slot ->
            val tm = rawTuning?.get(slot.name) as? Map<*, *>
            val dt = defTuning.getValue(slot)
            if (tm == null) dt else EventTuning(
                customPatternSlot = (tm["customPatternSlot"] as? Number)?.toInt()?.coerceIn(0, 5),
                speed = (tm["speed"] as? Number)?.toFloat()?.coerceIn(0.5f, 2.0f) ?: dt.speed,
                brightnessCapPct = (tm["brightnessCapPct"] as? Number)?.toInt()?.coerceIn(15, 100) ?: dt.brightnessCapPct,
                hapticPunch = parseEnum(tm["hapticPunch"] as? String, HapticPunch.entries, dt.hapticPunch),
                repeatCount = (tm["repeatCount"] as? Number)?.toInt()?.coerceIn(1, 3) ?: dt.repeatCount,
            )
        }

        val rawSlots = m["composerSlots"] as? List<*>
        val composerSlots = List(6) { idx ->
            val sm = rawSlots?.getOrNull(idx) as? Map<*, *>
            if (sm != null) mapToSlot(sm, idx).copy(index = idx) else ComposerSlot(idx, "Slot ${idx + 1}")
        }

        return GlyphConfig(
            sfxMuted = (m["sfxMuted"] as? Boolean) ?: d.sfxMuted,
            audioChannel = parseEnum(m["audioChannel"] as? String, AudioChannel.entries, d.audioChannel),
            globalHapticPunch = parseEnum(m["globalHapticPunch"] as? String, HapticPunch.entries, d.globalHapticPunch),
            masterBrightnessCapPct = (m["masterBrightnessCapPct"] as? Number)?.toInt()?.coerceIn(15, 100) ?: d.masterBrightnessCapPct,
            nightDimEnabled = (m["nightDimEnabled"] as? Boolean) ?: d.nightDimEnabled,
            nightDimStartHour = (m["nightDimStartHour"] as? Number)?.toInt()?.coerceIn(0, 23) ?: d.nightDimStartHour,
            nightDimEndHour = (m["nightDimEndHour"] as? Number)?.toInt()?.coerceIn(0, 23) ?: d.nightDimEndHour,
            nightDimMaxHwLight = (m["nightDimMaxHwLight"] as? Number)?.toInt()?.coerceIn(280, 3000) ?: d.nightDimMaxHwLight,
            lowBatteryCooldown = parseEnum(m["lowBatteryCooldown"] as? String, LowCooldown.entries, d.lowBatteryCooldown),
            respectDnd = (m["respectDnd"] as? Boolean) ?: d.respectDnd,
            chargeEnabled = (m["chargeEnabled"] as? Boolean) ?: d.chargeEnabled,
            chargeCeilingPct = (m["chargeCeilingPct"] as? Number)?.toInt()?.coerceIn(80, 100) ?: d.chargeCeilingPct,
            chargeScaleMode = parseEnum(m["chargeScaleMode"] as? String, ChargeScaleMode.entries, d.chargeScaleMode),
            chargeFillPattern = parseEnum(m["chargeFillPattern"] as? String, ChargeFillPattern.entries, d.chargeFillPattern),
            ceilingFinalePattern = parseEnum(m["ceilingFinalePattern"] as? String, CeilingFinalePattern.entries, d.ceilingFinalePattern),
            lowBatteryEnabled = (m["lowBatteryEnabled"] as? Boolean) ?: d.lowBatteryEnabled,
            lowBatteryThresholdPct = (m["lowBatteryThresholdPct"] as? Number)?.toInt()?.coerceIn(10, 20) ?: d.lowBatteryThresholdPct,
            lowBatteryPattern = parseEnum(m["lowBatteryPattern"] as? String, LowBatteryPattern.entries, d.lowBatteryPattern),
            reverseShareEnabled = (m["reverseShareEnabled"] as? Boolean) ?: d.reverseShareEnabled,
            reverseFloorPct = (m["reverseFloorPct"] as? Number)?.toInt()?.coerceIn(20, 50) ?: d.reverseFloorPct,
            volumeMirrorEnabled = (m["volumeMirrorEnabled"] as? Boolean) ?: d.volumeMirrorEnabled,
            volumeMechanicalTick = (m["volumeMechanicalTick"] as? Boolean) ?: d.volumeMechanicalTick,
            progressMirrorEnabled = (m["progressMirrorEnabled"] as? Boolean) ?: d.progressMirrorEnabled,
            shakePeekEnabled = (m["shakePeekEnabled"] as? Boolean) ?: d.shakePeekEnabled,
            shakePeekStyle = parseEnum(m["shakePeekStyle"] as? String, ShakePeekStyle.entries, d.shakePeekStyle),
            shakeHoldMs = (m["shakeHoldMs"] as? Number)?.toLong()?.coerceIn(1500L, 4000L) ?: d.shakeHoldMs,
            shakeSensitivity = (m["shakeSensitivity"] as? Number)?.toFloat()?.coerceIn(0.1f, 1.0f) ?: d.shakeSensitivity,
            soundMapping = parseEnum(m["soundMapping"] as? String, SoundMapping.entries, d.soundMapping),
            soundSensitivity = (m["soundSensitivity"] as? Number)?.toFloat()?.coerceIn(0.2f, 1.0f) ?: d.soundSensitivity,
            metronomeBpm = (m["metronomeBpm"] as? Number)?.toInt()?.coerceIn(40, 200) ?: d.metronomeBpm,
            metronomeBeats = (m["metronomeBeats"] as? Number)?.toInt()?.coerceIn(3, 6) ?: d.metronomeBeats,
            metronomeClick = (m["metronomeClick"] as? Boolean) ?: d.metronomeClick,
            dbGuardThreshold = (m["dbGuardThreshold"] as? Number)?.toInt()?.coerceIn(45, 95) ?: d.dbGuardThreshold,
            stopLightBest = (m["stopLightBest"] as? Number)?.toInt()?.coerceAtLeast(0) ?: d.stopLightBest,
            echoBest = (m["echoBest"] as? Number)?.toInt()?.coerceAtLeast(0) ?: d.echoBest,
            soundSlots = soundSlots,
            eventTuning = eventTuning,
            composerSlots = composerSlots,
        )
    }

    private fun <T : Enum<T>> parseEnum(raw: String?, entries: List<T>, fallback: T): T =
        entries.firstOrNull { it.name == raw } ?: fallback

    // ------------------------------------------------------------------ Tiny Pure-Kotlin JSON Engine

    private fun encodeAny(v: Any?): String = when (v) {
        null -> "null"
        is Boolean -> if (v) "true" else "false"
        is Number -> v.toString()
        is String -> buildString(v.length + 2) {
            append('"')
            for (ch in v) {
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
                }
            }
            append('"')
        }
        is Map<*, *> -> v.entries.joinToString(",", "{", "}") { (k, mv) ->
            "${encodeAny(k.toString())}:${encodeAny(mv)}"
        }
        is Iterable<*> -> v.joinToString(",", "[", "]") { encodeAny(it) }
        else -> encodeAny(v.toString())
    }

    private class Parser(private val s: String) {
        private var i = 0
        private var depth = 0

        fun parseRoot(): Any? {
            val value = parse()
            skipWs()
            if (i != s.length) error("Unexpected trailing characters at $i")
            return value
        }

        fun parse(): Any? {
            skipWs()
            if (i >= s.length) error("Unexpected end of JSON")
            return when (s[i]) {
                '{' -> parseObj()
                '[' -> parseArr()
                '"' -> parseStr()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> parseNum()
            }
        }

        private fun skipWs() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        private fun expect(lit: String) {
            if (!s.startsWith(lit, i)) error("Expected $lit at $i")
            i += lit.length
        }

        private fun parseObj(): Map<String, Any?> {
            if (++depth > 32) error("JSON nesting too deep")
            i++ // {
            val out = LinkedHashMap<String, Any?>()
            skipWs()
            if (i < s.length && s[i] == '}') { i++; depth--; return out }
            while (i < s.length) {
                skipWs()
                val k = parseStr()
                skipWs()
                if (i >= s.length || s[i] != ':') error("Expected ':'")
                i++
                out[k] = parse()
                skipWs()
                if (i < s.length && s[i] == ',') { i++; continue }
                if (i < s.length && s[i] == '}') { i++; depth--; return out }
                error("Expected ',' or '}'")
            }
            error("Unterminated object")
        }

        private fun parseArr(): List<Any?> {
            if (++depth > 32) error("JSON nesting too deep")
            i++ // [
            val out = ArrayList<Any?>()
            skipWs()
            if (i < s.length && s[i] == ']') { i++; depth--; return out }
            while (i < s.length) {
                out.add(parse())
                skipWs()
                if (i < s.length && s[i] == ',') { i++; continue }
                if (i < s.length && s[i] == ']') { i++; depth--; return out }
                error("Expected ',' or ']'")
            }
            error("Unterminated array")
        }

        private fun parseStr(): String {
            if (i >= s.length || s[i] != '"') error("Expected '\"'")
            i++
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' && i < s.length -> when (val e = s[i++]) {
                        '"', '\\', '/' -> sb.append(e)
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 > s.length) error("Truncated unicode escape")
                            val hex = s.substring(i, i + 4)
                            sb.append(hex.toInt(16).toChar())
                            i += 4
                        }
                        else -> sb.append(e)
                    }
                    else -> sb.append(c)
                }
            }
            error("Unterminated string")
        }

        private fun parseNum(): Number {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "-+.eE")) i++
            if (start == i) error("Unexpected token at $i")
            val token = s.substring(start, i)
            return if ('.' in token || 'e' in token || 'E' in token) token.toDouble() else token.toLong()
        }
    }

    private fun parseJson(raw: String): Any? = Parser(raw).parseRoot()
}
