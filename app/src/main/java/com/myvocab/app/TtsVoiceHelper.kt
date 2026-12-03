package com.myvocab.app

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

object TtsVoiceHelper {
    private const val PREFS_NAME = "myvocab_prefs"
    private const val KEY_VOICE_PRESET = "voice_preset_v2"

    const val PRESET_VOICE_1 = "voice_1"
    const val PRESET_VOICE_2 = "voice_2"

    private val FEMALE_NAME_HINTS = listOf(
        "female", "smtf", "_f_", "-f-", "f00", "f01", "f02",
        "sfg", "tpf", "tpc", "iob", "iog", "sfb"
    )
    private val MALE_NAME_HINTS = listOf(
        "smtm", "_m_", "-m-", "m00", "m01", "m02",
        "iom", "tpd", "iol", "rjs", "gbb", "gbd"
    )

    fun normalizePreset(preset: String?): String {
        return when (preset) {
            PRESET_VOICE_2 -> PRESET_VOICE_2
            else -> PRESET_VOICE_1
        }
    }

    fun getSavedPreset(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return normalizePreset(prefs.getString(KEY_VOICE_PRESET, PRESET_VOICE_1))
    }

    fun savePreset(context: Context, preset: String): String {
        val clean = normalizePreset(preset)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_VOICE_PRESET, clean)
            .apply()
        return clean
    }

    private fun isOfflineInstalledVoice(v: Voice): Boolean {
        if (v.isNetworkConnectionRequired) return false
        val features = v.features
        if (features != null && features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) {
            return false
        }
        return true
    }

    private fun isUsEnglishLocale(locale: Locale?): Boolean {
        if (locale == null) return false
        val lang = locale.language.lowercase(Locale.US)
        val country = locale.country.uppercase(Locale.US)
        val langOk = (lang == "en" || lang == "eng")
        val countryOk = (country == "US" || country == "USA")
        return langOk && countryOk
    }

    private fun getOfflineUsVoices(engine: TextToSpeech): List<Voice> {
        val voices = try {
            engine.voices?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        return voices.filter { v ->
            isOfflineInstalledVoice(v) && isUsEnglishLocale(v.locale)
        }.sortedByDescending { it.quality }
    }

    private fun featureTokens(v: Voice): String {
        return try {
            v.features?.joinToString(" ")?.lowercase(Locale.US) ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun isLikelyMale(v: Voice): Boolean {
        val nameLower = v.name.lowercase(Locale.US)
        val feats = featureTokens(v)
        val combined = "$nameLower $feats"
        if (combined.contains("female")) return false
        if (Regex("\bmale\b").containsMatchIn(combined)) return true
        return MALE_NAME_HINTS.any { nameLower.contains(it) }
    }

    private fun isLikelyFemale(v: Voice): Boolean {
        if (isLikelyMale(v)) return false
        val nameLower = v.name.lowercase(Locale.US)
        val feats = featureTokens(v)
        val combined = "$nameLower $feats"
        if (combined.contains("female")) return true
        return FEMALE_NAME_HINTS.any { nameLower.contains(it) }
    }

    /**
     * Applies English voice preset (voice_1 or voice_2) cleanly on any Android device:
     * - If both offline female & male US voices exist: voice_1 = female (pitch 1.0), voice_2 = male (pitch 1.0).
     * - If only 1 gender/voice exists and device default is male: voice_1 = default (pitch 1.0), voice_2 = lighter tone (pitch 1.18).
     * - If only 1 gender/voice exists and device default is female/unknown: voice_1 = default (pitch 1.0), voice_2 = deeper tone (pitch 0.82).
     */
    fun applyEnglishVoice(engine: TextToSpeech, rawPreset: String?) {
        val preset = normalizePreset(rawPreset)
        engine.language = Locale.US

        val defaultVoice = try { engine.voice } catch (_: Exception) { null }
        val voices = getOfflineUsVoices(engine)

        val femaleVoices = voices.filter { isLikelyFemale(it) }
        val maleVoices = voices.filter { isLikelyMale(it) }
        val otherVoices = voices.filter { !isLikelyFemale(it) && !isLikelyMale(it) }

        val defaultIsUs = isUsEnglishLocale(defaultVoice?.locale)
        val defaultIsMale = defaultVoice != null && isLikelyMale(defaultVoice)

        // Case 1: Both female and male offline US voices are installed
        if (femaleVoices.isNotEmpty() && maleVoices.isNotEmpty()) {
            val target = if (preset == PRESET_VOICE_1) {
                if (defaultVoice != null && defaultIsUs && isLikelyFemale(defaultVoice)) defaultVoice else femaleVoices.first()
            } else {
                if (defaultVoice != null && defaultIsUs && isLikelyMale(defaultVoice)) defaultVoice else maleVoices.first()
            }
            engine.voice = target
            engine.setPitch(1.0f)
            return
        }

        // Case 2: Male voice(s) exist, no explicitly tagged female voice
        if (maleVoices.isNotEmpty()) {
            val nonMaleOther = otherVoices.firstOrNull { it.name != maleVoices.first().name }
            if (nonMaleOther != null) {
                engine.voice = if (preset == PRESET_VOICE_1) nonMaleOther else maleVoices.first()
                engine.setPitch(1.0f)
                return
            }
            val baseVoice = if (defaultVoice != null && defaultIsUs) defaultVoice else maleVoices.first()
            engine.voice = baseVoice
            engine.setPitch(if (preset == PRESET_VOICE_1) 1.0f else 1.18f)
            return
        }

        // Case 3: Only female voice(s) exist (typical default Galaxy)
        if (femaleVoices.isNotEmpty()) {
            val baseVoice = if (defaultVoice != null && defaultIsUs) defaultVoice else femaleVoices.first()
            engine.voice = baseVoice
            engine.setPitch(if (preset == PRESET_VOICE_1) 1.0f else 0.82f)
            return
        }

        // Case 4: No gender metadata detected
        if (preset == PRESET_VOICE_1) {
            if (!defaultIsUs && voices.isNotEmpty()) {
                engine.voice = voices.first()
            }
            engine.setPitch(1.0f)
        } else {
            val distinctVoice = voices.firstOrNull { it.name != defaultVoice?.name }
            if (distinctVoice != null) {
                engine.voice = distinctVoice
                engine.setPitch(1.0f)
            } else {
                if (!defaultIsUs && voices.isNotEmpty()) {
                    engine.voice = voices.first()
                }
                engine.setPitch(if (defaultIsMale) 1.18f else 0.82f)
            }
        }
    }

    fun applyKoreanVoice(engine: TextToSpeech) {
        engine.language = Locale.KOREAN
        engine.setPitch(1.0f)
    }
}
