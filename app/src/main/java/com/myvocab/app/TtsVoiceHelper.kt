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
    private val FEMALE_INDEX_REGEX = Regex("""(?:^|[-_]|smt)f\d{2}(?:$|[-_])""")
    private val MALE_INDEX_REGEX = Regex("""(?:^|[-_]|smt)m\d{2}(?:$|[-_])""")

    private val FEMALE_NAME_HINTS = listOf(
        "female", "smtf", "_f_", "-f-",
        "sfg", "tpf", "tpc", "iob", "iog", "sfb", "gba", "gbc", "gbg", "fis", "afa", "afc"
    )
    private val MALE_NAME_HINTS = listOf(
        "smtm", "_m_", "-m-",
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

    private val ISO3_TO_ISO2_COUNTRY = mapOf(
        "USA" to "US", "GBR" to "GB", "AUS" to "AU", "CAN" to "CA",
        "IND" to "IN", "IRL" to "IE", "NZL" to "NZ", "ZAF" to "ZA",
        "SGP" to "SG", "NGA" to "NG", "PHL" to "PH"
    )

    fun safeRate(rate: Float): Float {
        return if (rate.isFinite()) rate.coerceIn(0.5f, 1.8f) else 0.9f
    }

    private fun normalizeEnglishLocale(locale: Locale?): Locale {
        if (locale == null) return Locale.US
        val rawCountry = locale.country.uppercase(Locale.US)
        val iso2 = ISO3_TO_ISO2_COUNTRY[rawCountry] ?: rawCountry
        return if (iso2.isNotEmpty()) Locale("en", iso2) else Locale.ENGLISH
    }

    private fun bestLanguageAvailability(engine: TextToSpeech, locale: Locale?): Int {
        if (locale == null) return TextToSpeech.LANG_NOT_SUPPORTED
        return try {
            val direct = engine.isLanguageAvailable(locale)
            val normalized = normalizeEnglishLocale(locale)
            val normScore = if (normalized != locale) {
                engine.isLanguageAvailable(normalized)
            } else {
                TextToSpeech.LANG_NOT_SUPPORTED
            }
            maxOf(direct, normScore)
        } catch (_: Exception) {
            TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    private fun isLocaleAvailableOnEngine(engine: TextToSpeech, locale: Locale?): Boolean {
        return bestLanguageAvailability(engine, locale) >= TextToSpeech.LANG_AVAILABLE
    }

    private fun isCountryAvailableOnEngine(engine: TextToSpeech, locale: Locale?): Boolean {
        return bestLanguageAvailability(engine, locale) >= TextToSpeech.LANG_COUNTRY_AVAILABLE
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
        val candidates = voices.filter { v ->
            isOfflineInstalledVoice(v) && isEnglishLocale(v.locale)
        }
        if (candidates.isEmpty()) return emptyList()

        // Measure language availability per unique locale once.
        // If the engine reports LANG_COUNTRY_AVAILABLE (>= 1) for any English locale,
        // require country-level availability for country-specific voices to filter out
        // uninstalled ghost voices (e.g., UK listed when only US is installed).
        val scoreByLocale = HashMap<String, Int>()
        for (v in candidates) {
            val key = v.locale?.toString() ?: "en"
            if (!scoreByLocale.containsKey(key)) {
                scoreByLocale[key] = bestLanguageAvailability(engine, v.locale)
            }
        }
        val engineDistinguishesCountry = scoreByLocale.values.any { it >= TextToSpeech.LANG_COUNTRY_AVAILABLE }

        return candidates.filter { v ->
            val key = v.locale?.toString() ?: "en"
            val score = scoreByLocale[key] ?: TextToSpeech.LANG_NOT_SUPPORTED
            val hasCountry = !v.locale?.country.isNullOrBlank()
            if (hasCountry && engineDistinguishesCountry) {
                score >= TextToSpeech.LANG_COUNTRY_AVAILABLE
            } else {
                score >= TextToSpeech.LANG_AVAILABLE
            }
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
        if (MALE_INDEX_REGEX.containsMatchIn(nameLower)) return true
        return MALE_NAME_HINTS.any { nameLower.contains(it) }
    }

    private fun isLikelyFemale(v: Voice): Boolean {
        if (isLikelyMale(v)) return false
        val nameLower = v.name.lowercase(Locale.US)
        val feats = featureTokens(v)
        val combined = "$nameLower $feats"
        if (combined.contains("female")) return true
        if (FEMALE_INDEX_REGEX.containsMatchIn(nameLower)) return true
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
     * Checks whether usable offline US English (en-US) TTS data is installed on the device.
     */
    fun hasUsEnglishTtsAvailable(engine: TextToSpeech?): Boolean {
        if (engine == null) return false
        if (getOfflineUsVoices(engine).isNotEmpty()) return true
        return try {
            val allVoices = try { engine.voices?.toList().orEmpty() } catch (_: Exception) { emptyList() }
            val anyUsListed = allVoices.any { isUsEnglishLocale(it.locale) }
            // If engine lists US voices explicitly yet none passed offline installed check, US data is missing
            if (anyUsListed) return false
            if (isCountryAvailableOnEngine(engine, Locale.US)) return true
            // Legacy/minimal engines that return empty voices list and only LANG_AVAILABLE (0) for Locale.US
            if (allVoices.isEmpty() && isLocaleAvailableOnEngine(engine, Locale.US)) return true
            false
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Checks whether any usable offline English TTS data (US, UK, AU, etc.) is installed on the device.
     */
    fun hasEnglishTtsAvailable(engine: TextToSpeech?): Boolean {
        if (engine == null) return false
        if (hasUsEnglishTtsAvailable(engine)) return true
        if (getAllOfflineEnglishVoices(engine).isNotEmpty()) return true
        return try {
            val hasInstalledLang =
                isLocaleAvailableOnEngine(engine, Locale.US) ||
                    isLocaleAvailableOnEngine(engine, Locale.ENGLISH)
            if (!hasInstalledLang) return false
            val allVoices = try { engine.voices?.toList().orEmpty() } catch (_: Exception) { emptyList() }
            val anyEnglishListed = allVoices.any { isEnglishLocale(it.locale) }
            !anyEnglishListed
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Returns JSON catalog of installed offline English voices and custom slot assignments (voice_3, voice_4).
     */
    fun buildVoiceCatalogJson(
        context: Context,
        engine: TextToSpeech?,
        ttsChecked: Boolean = (engine != null)
    ): String {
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
                put("available", v3Name.isNotEmpty() && (!ttsChecked || (engine != null && v3Name in voiceNamesSet)))
            })
            put(PRESET_VOICE_4, JSONObject().apply {
                put("name", v4Name)
                put("label", v4Label)
                put("available", v4Name.isNotEmpty() && (!ttsChecked || (engine != null && v4Name in voiceNamesSet)))
            })
        }

        val usAvailable = hasUsEnglishTtsAvailable(engine)
        val anyEnglishAvailable = usAvailable || hasEnglishTtsAvailable(engine)
        val usVoices = if (engine != null) getOfflineUsVoices(engine) else emptyList()
        val usFemaleVoices = usVoices.filter { isLikelyFemale(it) }
        val usMaleVoices = usVoices.filter { isLikelyMale(it) }
        val usOtherVoices = usVoices.filter { !isLikelyFemale(it) && !isLikelyMale(it) }

        val usFemaleMode = when {
            !usAvailable -> "missing"
            usFemaleVoices.isNotEmpty() -> "native"
            usMaleVoices.isNotEmpty() && usOtherVoices.isNotEmpty() -> "native"
            usMaleVoices.isNotEmpty() -> "pitch"
            else -> "native"
        }
        val usMaleMode = when {
            !usAvailable -> "missing"
            usMaleVoices.isNotEmpty() -> "native"
            usFemaleVoices.isEmpty() && usVoices.size >= 2 -> "native"
            else -> "pitch"
        }

        val root = JSONObject().apply {
            put("activePreset", getSavedPreset(context))
            put("ttsReady", engine != null)
            put("ttsChecked", ttsChecked)
            put("usTtsAvailable", usAvailable)
            put("englishTtsAvailable", anyEnglishAvailable)
            put("usFemaleMode", usFemaleMode)
            put("usMaleMode", usMaleMode)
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
                safeSetLanguage(engine, target.locale)
            }
            val applied = safeSetVoice(engine, target)
            if (applied) {
                safeSetPitch(engine, 1.0f)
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

    /**
     * Applies default US Female (voice_1) or US Male (voice_2) voice deterministically:
     * - If both female & male voices exist: voice_1 = female (pitch 1.0), voice_2 = male (pitch 1.0).
     * - If only male voice exists: voice_1 (US Female) = lighter pitch 1.18, voice_2 (US Male) = pitch 1.0.
     * - If only female/unknown voice exists: voice_1 (US Female) = pitch 1.0, voice_2 (US Male) = deeper pitch 0.82.
     */
    private fun applyDefaultTwoVoice(engine: TextToSpeech, preset: String) {
        safeSetLanguage(engine, Locale.US)

        val systemDefaultVoice = try { engine.defaultVoice } catch (_: Exception) { null }
        val usVoices = getOfflineUsVoices(engine)
        val voices = if (usVoices.isNotEmpty()) usVoices else getAllOfflineEnglishVoices(engine)
        if (usVoices.isEmpty() && voices.isNotEmpty() && voices.first().locale != null) {
            safeSetLanguage(engine, voices.first().locale)
        }

        val femaleVoices = voices.filter { isLikelyFemale(it) }
        val maleVoices = voices.filter { isLikelyMale(it) }
        val otherVoices = voices.filter { !isLikelyFemale(it) && !isLikelyMale(it) }

        val defaultMatchesPool = if (usVoices.isNotEmpty()) {
            isUsEnglishLocale(systemDefaultVoice?.locale)
        } else {
            isEnglishLocale(systemDefaultVoice?.locale)
        }
        val baseDefaultVoice = if (systemDefaultVoice != null && defaultMatchesPool) {
            systemDefaultVoice
        } else {
            voices.firstOrNull()
        }

        // Case 1: Both female and male offline English voices are installed
        if (femaleVoices.isNotEmpty() && maleVoices.isNotEmpty()) {
            val target = if (preset == PRESET_VOICE_1) {
                if (systemDefaultVoice != null && defaultMatchesPool && isLikelyFemale(systemDefaultVoice)) {
                    systemDefaultVoice
                } else {
                    femaleVoices.first()
                }
            } else {
                if (systemDefaultVoice != null && defaultMatchesPool && isLikelyMale(systemDefaultVoice)) {
                    systemDefaultVoice
                } else {
                    maleVoices.first()
                }
            }
            safeSetVoice(engine, target)
            safeSetPitch(engine, 1.0f)
            return
        }

        // Case 2: Male voice(s) exist, no explicitly tagged female voice
        if (maleVoices.isNotEmpty()) {
            val nonMaleOther = otherVoices.firstOrNull { it.name != maleVoices.first().name }
            if (nonMaleOther != null) {
                safeSetVoice(engine, if (preset == PRESET_VOICE_1) nonMaleOther else maleVoices.first())
                safeSetPitch(engine, 1.0f)
                return
            }
            val baseVoice = if (systemDefaultVoice != null && defaultMatchesPool) systemDefaultVoice else maleVoices.first()
            safeSetVoice(engine, baseVoice)
            // voice_1 = US Female (higher tone), voice_2 = US Male (natural 1.0)
            safeSetPitch(engine, if (preset == PRESET_VOICE_1) 1.18f else 1.0f)
            return
        }

        // Case 3: Only female voice(s) exist (typical default Galaxy)
        if (femaleVoices.isNotEmpty()) {
            val baseVoice = if (systemDefaultVoice != null && defaultMatchesPool) systemDefaultVoice else femaleVoices.first()
            safeSetVoice(engine, baseVoice)
            // voice_1 = US Female (natural 1.0), voice_2 = US Male (deeper tone)
            safeSetPitch(engine, if (preset == PRESET_VOICE_1) 1.0f else 0.82f)
            return
        }

        // Case 4: No gender metadata detected
        if (preset == PRESET_VOICE_1) {
            if (baseDefaultVoice != null) {
                safeSetVoice(engine, baseDefaultVoice)
            }
            safeSetPitch(engine, 1.0f)
        } else {
            val distinctVoice = voices.firstOrNull { it.name != baseDefaultVoice?.name }
            if (distinctVoice != null) {
                safeSetVoice(engine, distinctVoice)
                safeSetPitch(engine, 1.0f)
            } else {
                if (baseDefaultVoice != null) {
                    safeSetVoice(engine, baseDefaultVoice)
                }
                safeSetPitch(engine, 0.82f)
            }
        }
    }

    private fun safeSetLanguage(engine: TextToSpeech, locale: Locale?) {
        if (locale == null) return
        try {
            engine.language = locale
        } catch (_: Exception) {}
    }

    private fun safeSetPitch(engine: TextToSpeech, pitch: Float) {
        try {
            engine.setPitch(if (pitch.isFinite()) pitch.coerceIn(0.5f, 2.0f) else 1.0f)
        } catch (_: Exception) {}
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
        safeSetLanguage(engine, Locale.KOREAN)
        safeSetPitch(engine, 1.0f)
    }
}
