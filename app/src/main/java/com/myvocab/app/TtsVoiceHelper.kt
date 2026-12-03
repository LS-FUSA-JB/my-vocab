package com.myvocab.app

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

object TtsVoiceHelper {
    private const val PREFS_NAME = "myvocab_prefs"
    private const val KEY_VOICE_PRESET = "voice_preset"

    const val PRESET_US_DEFAULT = "us_default"
    const val PRESET_US_FEMALE = "us_female"
    const val PRESET_UK_DEFAULT = "uk_default"
    const val PRESET_UK_FEMALE = "uk_female"

    private val US_FEMALE_HINTS = listOf(
        "female", "smtf", "_f_", "-f-", "sfg", "tpf", "iob", "iog", "sfb"
    )
    private val UK_FEMALE_HINTS = listOf(
        "female", "smtf", "_f_", "-f-", "gba", "gbc", "gbg", "fis"
    )
    private val MALE_HINTS = listOf(
        "smtm", "_m_", "-m-", "iom", "tpd", "iol", "gbb", "gbd", "rjs"
    )

    fun normalizePreset(preset: String?): String {
        return when (preset) {
            PRESET_US_FEMALE, PRESET_UK_DEFAULT, PRESET_UK_FEMALE -> preset
            else -> PRESET_US_DEFAULT
        }
    }

    fun getSavedPreset(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return normalizePreset(prefs.getString(KEY_VOICE_PRESET, PRESET_US_DEFAULT))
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

    private fun getOfflineVoicesForCountry(engine: TextToSpeech, countryCode: String): List<Voice> {
        val voices = try {
            engine.voices?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        return voices.filter { v ->
            isOfflineInstalledVoice(v) &&
                v.locale != null &&
                v.locale.language.equals("en", ignoreCase = true) &&
                v.locale.country.equals(countryCode, ignoreCase = true)
        }.sortedByDescending { it.quality }
    }

    private fun isLikelyMale(nameLower: String): Boolean {
        if (nameLower.contains("female")) return false
        if (nameLower.contains("male")) return true
        return MALE_HINTS.any { nameLower.contains(it) }
    }

    private fun isLikelyFemale(nameLower: String, hints: List<String>): Boolean {
        if (isLikelyMale(nameLower)) return false
        return hints.any { nameLower.contains(it) }
    }

    /**
     * Applies the selected English voice preset to the given TextToSpeech engine.
     * Returns true if the requested locale was directly available, or false if UK fell back to US.
     */
    fun applyEnglishVoice(engine: TextToSpeech, rawPreset: String?): Boolean {
        val preset = normalizePreset(rawPreset)
        val wantUk = (preset == PRESET_UK_DEFAULT || preset == PRESET_UK_FEMALE)
        val wantFemale = (preset == PRESET_US_FEMALE || preset == PRESET_UK_FEMALE)

        if (wantUk) {
            val ukVoices = getOfflineVoicesForCountry(engine, "GB")
            val ukAvail = try {
                engine.isLanguageAvailable(Locale.UK) >= TextToSpeech.LANG_COUNTRY_AVAILABLE
            } catch (_: Exception) {
                false
            }
            if (!ukAvail && ukVoices.isEmpty()) {
                applyForLocale(engine, Locale.US, "US", wantFemale, US_FEMALE_HINTS)
                return false
            }
            applyForLocale(engine, Locale.UK, "GB", wantFemale, UK_FEMALE_HINTS)
            return true
        } else {
            applyForLocale(engine, Locale.US, "US", wantFemale, US_FEMALE_HINTS)
            return true
        }
    }

    private fun applyForLocale(
        engine: TextToSpeech,
        locale: Locale,
        countryCode: String,
        wantFemale: Boolean,
        femaleHints: List<String>
    ) {
        engine.language = locale
        val defaultVoiceName = try { engine.voice?.name } catch (_: Exception) { null }
        val voices = getOfflineVoicesForCountry(engine, countryCode)

        if (!wantFemale) {
            engine.setPitch(1.0f)
            val curCountry = try { engine.voice?.locale?.country } catch (_: Exception) { null }
            if (!curCountry.equals(countryCode, ignoreCase = true) && voices.isNotEmpty()) {
                engine.voice = voices.first()
            }
            return
        }

        val femaleVoices = voices.filter { v ->
            isLikelyFemale(v.name.lowercase(Locale.US), femaleHints)
        }
        val distinctFemale = femaleVoices.firstOrNull { it.name != defaultVoiceName }
        if (distinctFemale != null) {
            engine.voice = distinctFemale
            engine.setPitch(1.06f)
            return
        }

        val anyFemale = femaleVoices.firstOrNull()
        if (anyFemale != null) {
            engine.voice = anyFemale
            engine.setPitch(1.16f)
            return
        }

        val curCountry = try { engine.voice?.locale?.country } catch (_: Exception) { null }
        if (!curCountry.equals(countryCode, ignoreCase = true) && voices.isNotEmpty()) {
            engine.voice = voices.first()
        }
        engine.setPitch(1.16f)
    }

    fun applyKoreanVoice(engine: TextToSpeech) {
        engine.setPitch(1.0f)
        engine.language = Locale.KOREAN
    }
}
