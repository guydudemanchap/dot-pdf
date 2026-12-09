package app.glyph4a.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

private val Context.glyphDataStore: DataStore<Preferences> by preferencesDataStore(name = "glyph4a_profile_ds")

/**
 * Jetpack DataStore-backed configuration store for Glyph (4a).
 * Persists all global settings, per-slot sound/URI/tuning configs, and 6 named Composer slots,
 * plus full JSON profile export/import.
 */
object GlyphPrefs {
    private val KEY_PROFILE_JSON = stringPreferencesKey("profile_json_v2")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var dataStore: DataStore<Preferences>? = null
    private val _config = MutableStateFlow(GlyphConfig())
    val config: StateFlow<GlyphConfig> = _config

    @Synchronized
    fun init(context: Context) {
        if (dataStore != null) return
        val ds = context.applicationContext.glyphDataStore
        dataStore = ds
        // Load persisted profile synchronously once at app launch so monitors & UI start with real state
        val raw = runCatching {
            runBlocking(Dispatchers.IO) { ds.data.first()[KEY_PROFILE_JSON] }
        }.getOrNull()
        if (!raw.isNullOrBlank()) {
            ProfileCodec.decodeConfig(raw)?.let { _config.value = it }
        }
    }

    fun update(transform: (GlyphConfig) -> GlyphConfig) {
        val next = transform(_config.value)
        _config.value = next
        persist(next)
    }

    fun updateSound(slot: EventSlot, transform: (SoundSlotConfig) -> SoundSlotConfig) {
        update { cfg ->
            val nextSlots = cfg.soundSlots.toMutableMap()
            nextSlots[slot] = transform(cfg.soundFor(slot))
            cfg.copy(soundSlots = nextSlots)
        }
    }

    fun updateTuning(slot: EventSlot, transform: (EventTuning) -> EventTuning) {
        update { cfg ->
            val nextTuning = cfg.eventTuning.toMutableMap()
            nextTuning[slot] = transform(cfg.tuningFor(slot))
            cfg.copy(eventTuning = nextTuning)
        }
    }

    fun saveComposerSlot(slot: ComposerSlot) {
        val idx = slot.index.coerceIn(0, 5)
        update { cfg ->
            val list = cfg.composerSlots.toMutableList()
            while (list.size < 6) list.add(ComposerSlot(list.size, "Slot ${list.size + 1}"))
            list[idx] = slot.copy(index = idx)
            cfg.copy(composerSlots = list)
        }
    }

    fun exportProfileJson(): String = ProfileCodec.encodeConfig(_config.value)

    fun importProfileJson(json: String): Boolean {
        val decoded = ProfileCodec.decodeConfig(json) ?: return false
        _config.value = decoded
        persist(decoded)
        return true
    }

    private fun persist(cfg: GlyphConfig) {
        val ds = dataStore ?: return
        val encoded = ProfileCodec.encodeConfig(cfg)
        scope.launch {
            runCatching {
                ds.edit { prefs -> prefs[KEY_PROFILE_JSON] = encoded }
            }
        }
    }
}
