package com.myvocab.app

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

object TtsVoiceHelper {
    private const val PREFS_NAME = "myvocab_prefs"
    private const val KEY_VOICE_PRESET = "voice_preset_v2"
    private const val KEY_CUSTOM_3_NAME = "custom_voice_3_name"
    private const val KEY_CUSTOM_3_LABEL = "custom_voice_3_label"
    private const val KEY_CUSTOM_4_NAME = "custom_voice_4_name"
    private const val KEY_CUSTOM_4_LABEL = "custom_voice_4_label"

    const val PRESET_VOICE_1 = "voice_1"
    const val PRESET_VOICE_2 = "voice_2"
    const val PRESET_VOICE_3 = "voice_3"
    const val PRESET_VOICE_4 = "voice_4"

    @Volatile
    var ttsGeneration: Long = 0L
        private set

    fun bumpTtsGeneration(): Long {
        ttsGeneration += 1L
        return ttsGeneration
    }

    private const val MAX_VOICE_NAME_LEN = 200
    private const val MAX_VOICE_LABEL_LEN = 60

    private val MALE_WORD_REGEX = Regex("""\bmale\b""")

    private val FEMALE_NAME_HINTS = listOf(
        "female", "smtf", "_f_", "-f-", "f00", "f01", "f02",
        "sfg", "tpf", "tpc", "iob", "iog", "sfb", "gba", "gbc", "gbg", "fis", "afa", "afc"
    )
    private val MALE_NAME_HINTS = listOf(
        "smtm", "_m_", "-m-", "m00", "m01", "m02",
        "iom", "tpd", "iol", "rjs", "gbb", "gbd", "afb", "afd", "-end-", "-ene-"
    )

    private val COUNTRY_PRIORITY = mapOf(
        "US" to 0, "USA" to 0,
        "GB" to 1, "GBR" to 1, "UK" to 1,
        "AU" to 2, "AUS" to 2,
        "CA" to 3, "CAN" to 3,
        "IN" to 4, "IND" to 4,
        "IE" to 5, "IRL" to 5,
        "NZ" to 6, "NZL" to 6
    )

    private val COUNTRY_KO_LABELS = mapOf(
        "US" to "미국", "USA" to "미국",
        "GB" to "영국", "GBR" to "영국", "UK" to "영국",
        "AU" to "호주", "AUS" to "호주",
        "CA" to "캐나다", "CAN" to "캐나다",
        "IN" to "인도", "IND" to "인도",
        "IE" to "아일랜드", "IRL" to "아일랜드",
        "NZ" to "뉴질랜드", "NZL" to "뉴질랜드",
        "ZA" to "남아공", "ZAF" to "남아공",
        "SG" to "싱가포르", "SGP" to "싱가포르",
        "NG" to "나이지리아", "NGA" to "나이지리아",
        "PH" to "필리핀", "PHL" to "필리핀"
    )

    fun normalizePreset(preset: String?): String {
        return when (preset) {
            PRESET_VOICE_2, PRESET_VOICE_3, PRESET_VOICE_4 -> preset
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

    fun getCustomVoiceName(context: Context, slot: String): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return when (slot) {
            PRESET_VOICE_3 -> prefs.getString(KEY_CUSTOM_3_NAME, "") ?: ""
            PRESET_VOICE_4 -> prefs.getString(KEY_CUSTOM_4_NAME, "") ?: ""
            else -> ""
        }
    }

    fun getCustomVoiceLabel(context: Context, slot: String): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return when (slot) {
            PRESET_VOICE_3 -> prefs.getString(KEY_CUSTOM_3_LABEL, "") ?: ""
            PRESET_VOICE_4 -> prefs.getString(KEY_CUSTOM_4_LABEL, "") ?: ""
            else -> ""
        }
    }

    fun saveCustomVoice(context: Context, slot: String, voiceName: String, label: String): Boolean {
        if (slot != PRESET_VOICE_3 && slot != PRESET_VOICE_4) return false
        val cleanName = voiceName.trim().take(MAX_VOICE_NAME_LEN)
        val cleanLabel = label.trim().take(MAX_VOICE_LABEL_LEN)
        if (cleanName.isEmpty()) return false

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (slot == PRESET_VOICE_3) {
            editor.putString(KEY_CUSTOM_3_NAME, cleanName)
            editor.putString(KEY_CUSTOM_3_LABEL, cleanLabel.ifEmpty { "기기 음성" })
        } else {
            editor.putString(KEY_CUSTOM_4_NAME, cleanName)
            editor.putString(KEY_CUSTOM_4_LABEL, cleanLabel.ifEmpty { "기기 음성" })
        }
        editor.apply()
        return true
    }

    fun clearCustomVoice(context: Context, slot: String): Boolean {
        if (slot != PRESET_VOICE_3 && slot != PRESET_VOICE_4) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (slot == PRESET_VOICE_3) {
            editor.remove(KEY_CUSTOM_3_NAME)
            editor.remove(KEY_CUSTOM_3_LABEL)
        } else {
            editor.remove(KEY_CUSTOM_4_NAME)
            editor.remove(KEY_CUSTOM_4_LABEL)
        }
        if (getSavedPreset(context) == slot) {
            editor.putString(KEY_VOICE_PRESET, PRESET_VOICE_1)
        }
        editor.apply()
        return true
    }

    private fun isOfflineInstalledVoice(v: Voice): Boolean {
        if (v.isNetworkConnectionRequired) return false
        if (v.name.lowercase(Locale.US).contains("-network")) return false
        val features = v.features
        if (features != null && features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) {
            return false
        }
        return true
    }

    private fun isEnglishLocale(locale: Locale?): Boolean {
        if (locale == null) return false
        val lang = locale.language.lowercase(Locale.US)
        return lang == "en" || lang == "eng"
    }

    private fun isUsEnglishLocale(locale: Locale?): Boolean {
        if (!isEnglishLocale(locale)) return false
        val country = locale?.country?.uppercase(Locale.US) ?: ""
        return country == "US" || country == "USA"
    }

    fun getAllOfflineEnglishVoices(engine: TextToSpeech): List<Voice> {
        val voices = try {
            engine.voices?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        return voices.filter { v ->
            isOfflineInstalledVoice(v) && isEnglishLocale(v.locale)
        }.sortedWith(
            compareBy<Voice> { COUNTRY_PRIORITY[it.locale?.country?.uppercase(Locale.US) ?: ""] ?: 50 }
                .thenBy { it.locale?.country?.uppercase(Locale.US) ?: "" }
                .thenByDescending { it.quality }
                .thenBy { it.name }
        )
    }

    private fun getOfflineUsVoices(engine: TextToSpeech): List<Voice> {
        return getAllOfflineEnglishVoices(engine)
            .filter { isUsEnglishLocale(it.locale) }
            .sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.name })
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
        if (MALE_WORD_REGEX.containsMatchIn(combined)) return true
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

    private fun regionKo(locale: Locale?): String {
        val country = locale?.country?.uppercase(Locale.US) ?: ""
        if (country.isEmpty()) return "영어"
        return COUNTRY_KO_LABELS[country] ?: locale?.getDisplayCountry(Locale.KOREAN)?.ifBlank { country } ?: country
    }

    private fun genderKo(v: Voice): String {
        return when {
            isLikelyMale(v) -> "남성"
            isLikelyFemale(v) -> "여성"
            else -> ""
        }
    }

    private fun localeTag(locale: Locale?): String {
        if (locale == null) return "en"
        val country = locale.country.uppercase(Locale.US)
        return if (country.isNotEmpty()) "en-$country" else "en"
    }

    /**
     * Returns JSON catalog of installed offline English voices and custom slot assignments (voice_3, voice_4).
     */
    fun buildVoiceCatalogJson(context: Context, engine: TextToSpeech?): String {
        val voices = if (engine != null) getAllOfflineEnglishVoices(engine) else emptyList()
        val voiceNamesSet = voices.map { it.name }.toSet()

        // Count duplicates per base label to append clean numbering (1, 2, 3...)
        val baseKeys = voices.map { v ->
            val region = regionKo(v.locale)
            val gender = genderKo(v)
            if (gender.isNotEmpty()) "$region · $gender" else "$region 영어"
        }
        val groupTotals = baseKeys.groupingBy { it }.eachCount()
        val groupCounters = HashMap<String, Int>()

        val voicesArr = JSONArray()
        for (i in voices.indices) {
            val v = voices[i]
            val base = baseKeys[i]
            val total = groupTotals[base] ?: 1
            val seq = (groupCounters[base] ?: 0) + 1
            groupCounters[base] = seq
            val displayLabel = if (total > 1) "$base $seq" else base

            val item = JSONObject().apply {
                put("name", v.name)
                put("label", displayLabel)
                put("region", regionKo(v.locale))
                put("gender", genderKo(v))
                put("locale", localeTag(v.locale))
                put("quality", v.quality)
            }
            voicesArr.put(item)
        }

        val v3Name = getCustomVoiceName(context, PRESET_VOICE_3)
        val v3Label = getCustomVoiceLabel(context, PRESET_VOICE_3)
        val v4Name = getCustomVoiceName(context, PRESET_VOICE_4)
        val v4Label = getCustomVoiceLabel(context, PRESET_VOICE_4)

        val slotsObj = JSONObject().apply {
            put(PRESET_VOICE_3, JSONObject().apply {
                put("name", v3Name)
                put("label", v3Label)
                put("available", v3Name.isNotEmpty() && (engine == null || v3Name in voiceNamesSet))
            })
            put(PRESET_VOICE_4, JSONObject().apply {
                put("name", v4Name)
                put("label", v4Label)
                put("available", v4Name.isNotEmpty() && (engine == null || v4Name in voiceNamesSet))
            })
        }

        val root = JSONObject().apply {
            put("activePreset", getSavedPreset(context))
            put("ttsReady", engine != null)
            put("slots", slotsObj)
            put("voices", voicesArr)
        }
        return root.toString()
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")
    }

    /**
     * Applies a specific offline English voice by its system Voice.name (for picker preview).
     */
    fun applySpecificVoiceByName(engine: TextToSpeech, voiceName: String): Boolean {
        val target = getAllOfflineEnglishVoices(engine).firstOrNull { it.name == voiceName } ?: return false
        return try {
            if (target.locale != null) {
                engine.language = target.locale
            }
            val applied = safeSetVoice(engine, target)
            if (applied) {
                engine.setPitch(1.0f)
            }
            applied
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Applies English voice preset (voice_1 ~ voice_4) deterministically on any Android device:
     * - voice_3 / voice_4: Uses the user-selected offline English voice stored in SharedPreferences (pitch 1.0).
     *   If unassigned or removed after an engine switch, gracefully falls back to voice_1.
     * - voice_1 / voice_2: Automatic default 2-voice selection (female/male or natural pitch adjustment).
     */
    fun applyEnglishVoice(context: Context, engine: TextToSpeech, rawPreset: String?) {
        val preset = normalizePreset(rawPreset)

        if (preset == PRESET_VOICE_3 || preset == PRESET_VOICE_4) {
            val savedName = getCustomVoiceName(context, preset)
            if (savedName.isNotEmpty() && applySpecificVoiceByName(engine, savedName)) {
                return
            }
            // Fallback gracefully to voice_1 if custom voice is empty or unavailable on current engine
            applyDefaultTwoVoice(engine, PRESET_VOICE_1)
            return
        }

        applyDefaultTwoVoice(engine, preset)
    }

    private fun applyDefaultTwoVoice(engine: TextToSpeech, preset: String) {
        engine.language = Locale.US

        val systemDefaultVoice = try { engine.defaultVoice } catch (_: Exception) { null }
        val voices = getOfflineUsVoices(engine)

        val femaleVoices = voices.filter { isLikelyFemale(it) }
        val maleVoices = voices.filter { isLikelyMale(it) }
        val otherVoices = voices.filter { !isLikelyFemale(it) && !isLikelyMale(it) }

        val defaultIsUs = isUsEnglishLocale(systemDefaultVoice?.locale)
        val baseDefaultVoice = if (systemDefaultVoice != null && defaultIsUs) systemDefaultVoice else voices.firstOrNull()
        val defaultIsMale = baseDefaultVoice != null && isLikelyMale(baseDefaultVoice)

        // Case 1: Both female and male offline US voices are installed
        if (femaleVoices.isNotEmpty() && maleVoices.isNotEmpty()) {
            val target = if (preset == PRESET_VOICE_1) {
                if (systemDefaultVoice != null && defaultIsUs && isLikelyFemale(systemDefaultVoice)) {
                    systemDefaultVoice
                } else {
                    femaleVoices.first()
                }
            } else {
                if (systemDefaultVoice != null && defaultIsUs && isLikelyMale(systemDefaultVoice)) {
                    systemDefaultVoice
                } else {
                    maleVoices.first()
                }
            }
            safeSetVoice(engine, target)
            engine.setPitch(1.0f)
            return
        }

        // Case 2: Male voice(s) exist, no explicitly tagged female voice
        if (maleVoices.isNotEmpty()) {
            val nonMaleOther = otherVoices.firstOrNull { it.name != maleVoices.first().name }
            if (nonMaleOther != null) {
                safeSetVoice(engine, if (preset == PRESET_VOICE_1) nonMaleOther else maleVoices.first())
                engine.setPitch(1.0f)
                return
            }
            val baseVoice = if (systemDefaultVoice != null && defaultIsUs) systemDefaultVoice else maleVoices.first()
            safeSetVoice(engine, baseVoice)
            engine.setPitch(if (preset == PRESET_VOICE_1) 1.0f else 1.18f)
            return
        }

        // Case 3: Only female voice(s) exist (typical default Galaxy)
        if (femaleVoices.isNotEmpty()) {
            val baseVoice = if (systemDefaultVoice != null && defaultIsUs) systemDefaultVoice else femaleVoices.first()
            safeSetVoice(engine, baseVoice)
            engine.setPitch(if (preset == PRESET_VOICE_1) 1.0f else 0.82f)
            return
        }

        // Case 4: No gender metadata detected
        if (preset == PRESET_VOICE_1) {
            if (baseDefaultVoice != null) {
                safeSetVoice(engine, baseDefaultVoice)
            }
            engine.setPitch(1.0f)
        } else {
            val distinctVoice = voices.firstOrNull { it.name != baseDefaultVoice?.name }
            if (distinctVoice != null) {
                safeSetVoice(engine, distinctVoice)
                engine.setPitch(1.0f)
            } else {
                if (baseDefaultVoice != null) {
                    safeSetVoice(engine, baseDefaultVoice)
                }
                engine.setPitch(if (defaultIsMale) 1.18f else 0.82f)
            }
        }
    }

    private fun safeSetVoice(engine: TextToSpeech, voice: Voice?): Boolean {
        if (voice == null) return false
        return try {
            engine.setVoice(voice) == TextToSpeech.SUCCESS
        } catch (_: Exception) {
            false
        }
    }

    fun applyKoreanVoice(engine: TextToSpeech) {
        try {
            engine.language = Locale.KOREAN
            engine.setPitch(1.0f)
        } catch (_: Exception) {}
    }
}
