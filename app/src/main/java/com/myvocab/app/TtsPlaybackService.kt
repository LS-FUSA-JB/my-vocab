package com.myvocab.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class TtsPlaybackService : Service() {

    data class PlayItem(val id: Long, val en: String, val ko: String)

    companion object {
        const val CHANNEL_ID = "myvocab_tts_channel"
        const val NOTIF_ID = 2026

        const val ACTION_START = "com.jb.myvocab.ACTION_START"
        const val ACTION_TOGGLE_PAUSE = "com.jb.myvocab.ACTION_TOGGLE_PAUSE"
        const val ACTION_PAUSE_ONLY = "com.jb.myvocab.ACTION_PAUSE_ONLY"
        const val ACTION_NEXT = "com.jb.myvocab.ACTION_NEXT"
        const val ACTION_PREV = "com.jb.myvocab.ACTION_PREV"
        const val ACTION_STOP = "com.jb.myvocab.ACTION_STOP"

        const val EXTRA_PLAYLIST_JSON = "playlist_json"
        const val EXTRA_START_INDEX = "start_index"
        const val EXTRA_MODE = "mode"
        const val EXTRA_RATE = "rate"
        const val EXTRA_REPEAT = "repeat"
        const val EXTRA_SHADOW_DELAY = "shadow_delay"
        const val EXTRA_LOOP = "loop"

        @Volatile
        var stateListener: ((String) -> Unit)? = null

        @Volatile
        var pendingPlaylistJson: String? = null

        @Volatile
        private var currentStateJson: String =
            """{"playing":false,"paused":false,"currentId":-1,"currentEn":"","currentKo":"","index":0,"total":0,"mode":"en_only"}"""

        fun getCurrentStateJson(): String = currentStateJson
    }

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingStart = false
    private var serviceDestroyed = false
    private var ttsInitSeq = 0L
    private var lastTtsGeneration = TtsVoiceHelper.ttsGeneration

    private val ttsHandler = Handler(Looper.getMainLooper())
    private val playbackHandler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    private var playlist: List<PlayItem> = emptyList()
    private var currentIndex = 0
    private var mode = "en_only"
    private var speechRate = 0.95f
    private var repeatCount = 1
    private var shadowDelayMs = 2500L
    private var loopEnabled = true

    private var isPlaying = false
    private var isPaused = false
    private var sessionToken = 0L
    private var consecutiveErrors = 0

    private data class SpeechStep(val text: String, val locale: Locale, val delayAfterMs: Long)
    private var currentSteps: List<SpeechStep> = emptyList()
    private var currentStepIndex = 0

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MyVocab::TtsWakeLock")
        initServiceTts()
    }

    private fun initServiceTts() {
        ttsInitSeq += 1L
        val seq = ttsInitSeq
        lastTtsGeneration = TtsVoiceHelper.ttsGeneration
        ttsReady = false
        val old = tts
        tts = null
        try {
            old?.stop()
            old?.shutdown()
        } catch (_: Exception) {}

        val timeoutTask = Runnable {
            if (!serviceDestroyed && seq == ttsInitSeq && !ttsReady) {
                ttsReady = false
                if (pendingStart || isPlaying) {
                    pendingStart = false
                    stopPlaybackAndSelf()
                }
            }
        }
        ttsHandler.postDelayed(timeoutTask, 6000L)

        var created: TextToSpeech? = null
        try {
            created = TextToSpeech(this) { status ->
                ttsHandler.post {
                    ttsHandler.removeCallbacks(timeoutTask)
                    if (serviceDestroyed || seq != ttsInitSeq) {
                        try { created?.shutdown() } catch (_: Exception) {}
                        return@post
                    }
                    if (status == TextToSpeech.SUCCESS) {
                        ttsReady = true
                        val active = created ?: tts
                        active?.setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        active?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {}

                            override fun onDone(utteranceId: String?) {
                                handleUtteranceFinished(utteranceId, hadError = false)
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                handleUtteranceFinished(utteranceId, hadError = true)
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                handleUtteranceFinished(utteranceId, hadError = true)
                            }
                        })
                        if (pendingStart && isPlaying && !isPaused) {
                            pendingStart = false
                            playWordAtCurrentIndex()
                        }
                    } else {
                        ttsReady = false
                        if (pendingStart) {
                            pendingStart = false
                            stopPlaybackAndSelf()
                        }
                    }
                }
            }
            tts = created
        } catch (_: Exception) {
            ttsHandler.removeCallbacks(timeoutTask)
            ttsReady = false
            tts = null
            if (pendingStart) {
                pendingStart = false
                ttsHandler.post { stopPlaybackAndSelf() }
            }
        }
    }

    private fun refreshTtsIfOutdated() {
        if (lastTtsGeneration != TtsVoiceHelper.ttsGeneration) {
            initServiceTts()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY

        when (action) {
            ACTION_START -> {
                val json = pendingPlaylistJson ?: intent.getStringExtra(EXTRA_PLAYLIST_JSON) ?: "[]"
                pendingPlaylistJson = null
                val parsed = parsePlaylist(json)
                if (parsed.isEmpty()) {
                    startAsForeground()
                    stopPlaybackAndSelf()
                    return START_NOT_STICKY
                }
                playlist = parsed
                currentIndex = intent.getIntExtra(EXTRA_START_INDEX, 0).coerceIn(0, playlist.lastIndex)
                mode = intent.getStringExtra(EXTRA_MODE) ?: "en_only"
                speechRate = TtsVoiceHelper.safeRate(intent.getFloatExtra(EXTRA_RATE, 0.95f))
                repeatCount = intent.getIntExtra(EXTRA_REPEAT, 1).coerceIn(1, 5)
                shadowDelayMs = intent.getLongExtra(EXTRA_SHADOW_DELAY, 2500L).coerceIn(0L, 6000L)
                loopEnabled = intent.getBooleanExtra(EXTRA_LOOP, true)

                isPlaying = true
                isPaused = false
                consecutiveErrors = 0
                if (!startAsForeground()) {
                    stopPlaybackAndSelf()
                    return START_NOT_STICKY
                }
                requestAudioFocus()
                acquireWakeLock()
                broadcastState()

                refreshTtsIfOutdated()
                if (ttsReady) {
                    playWordAtCurrentIndex()
                } else {
                    pendingStart = true
                }
            }

            ACTION_TOGGLE_PAUSE -> {
                if (!isPlaying || playlist.isEmpty()) {
                    dismissStaleNotificationAndStop()
                    return START_NOT_STICKY
                }
                if (isPaused) {
                    isPaused = false
                    requestAudioFocus()
                    acquireWakeLock()
                    updateNotification()
                    broadcastState()
                    playWordAtCurrentIndex()
                } else {
                    pauseInternal()
                }
            }

            ACTION_PAUSE_ONLY -> {
                if (isPlaying && !isPaused) {
                    pauseInternal()
                }
            }

            ACTION_NEXT -> {
                if (!isPlaying || playlist.isEmpty()) {
                    dismissStaleNotificationAndStop()
                    return START_NOT_STICKY
                }
                currentIndex = (currentIndex + 1) % playlist.size
                isPaused = false
                requestAudioFocus()
                acquireWakeLock()
                updateNotification()
                broadcastState()
                playWordAtCurrentIndex()
            }

            ACTION_PREV -> {
                if (!isPlaying || playlist.isEmpty()) {
                    dismissStaleNotificationAndStop()
                    return START_NOT_STICKY
                }
                currentIndex = if (currentIndex - 1 < 0) playlist.lastIndex else currentIndex - 1
                isPaused = false
                requestAudioFocus()
                acquireWakeLock()
                updateNotification()
                broadcastState()
                playWordAtCurrentIndex()
            }

            ACTION_STOP -> {
                stopPlaybackAndSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun pauseInternal() {
        isPaused = true
        sessionToken++
        playbackHandler.removeCallbacksAndMessages(null)
        tts?.stop()
        releaseWakeLock()
        abandonAudioFocus()
        updateNotification()
        broadcastState()
    }

    private fun dismissStaleNotificationAndStop() {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.cancel(NOTIF_ID)
        } catch (_: Exception) {}
        stopSelf()
    }

    private fun stopPlaybackAndSelf() {
        isPlaying = false
        isPaused = false
        pendingStart = false
        sessionToken++
        playbackHandler.removeCallbacksAndMessages(null)
        tts?.stop()
        releaseWakeLock()
        abandonAudioFocus()
        broadcastState()
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {}
        stopSelf()
    }

    private fun playWordAtCurrentIndex() {
        if (!isPlaying || isPaused || playlist.isEmpty()) return
        refreshTtsIfOutdated()
        if (!ttsReady) {
            pendingStart = true
            return
        }

        sessionToken++
        val token = sessionToken
        playbackHandler.removeCallbacksAndMessages(null)
        tts?.stop()

        val item = playlist[currentIndex]
        val cleanEn = cleanEnglishForTts(item.en)
        val cleanKo = cleanKoreanForTts(item.ko)
        val steps = ArrayList<SpeechStep>()

        when (mode) {
            "en_ko" -> {
                if (cleanEn.isNotEmpty()) {
                    for (r in 1..repeatCount) {
                        val delay = if (r < repeatCount) 600L else 550L
                        steps.add(SpeechStep(cleanEn, Locale.US, delay))
                    }
                }
                if (cleanKo.isNotEmpty()) {
                    steps.add(SpeechStep(cleanKo, Locale.KOREAN, 1000L))
                }
            }
            "ko_en_shadow" -> {
                if (cleanKo.isNotEmpty()) {
                    steps.add(SpeechStep(cleanKo, Locale.KOREAN, shadowDelayMs))
                }
                if (cleanEn.isNotEmpty()) {
                    for (r in 1..repeatCount) {
                        val delay = if (r < repeatCount) 650L else 1000L
                        steps.add(SpeechStep(cleanEn, Locale.US, delay))
                    }
                }
            }
            else -> {
                if (cleanEn.isNotEmpty()) {
                    for (r in 1..repeatCount) {
                        val delay = if (r < repeatCount) 600L else 950L
                        steps.add(SpeechStep(cleanEn, Locale.US, delay))
                    }
                }
            }
        }

        currentSteps = steps
        currentStepIndex = 0
        updateNotification()
        broadcastState()

        if (currentSteps.isEmpty()) {
            scheduleAdvance(token, 500L)
        } else {
            speakStep(token, 0)
        }
    }

    private fun speakStep(token: Long, stepIdx: Int) {
        if (token != sessionToken || !isPlaying || isPaused) return
        if (stepIdx >= currentSteps.size) {
            advanceToNextWord(token)
            return
        }
        currentStepIndex = stepIdx
        val step = currentSteps[stepIdx]
        val engine = tts ?: return

        if (step.locale == Locale.US) {
            TtsVoiceHelper.applyEnglishVoice(this, engine, TtsVoiceHelper.getSavedPreset(this))
            engine.setSpeechRate(speechRate)
        } else {
            TtsVoiceHelper.applyKoreanVoice(engine)
            engine.setSpeechRate(1.0f)
        }

        val uttId = "${token}_${stepIdx}"
        val res = try {
            engine.speak(step.text, TextToSpeech.QUEUE_FLUSH, null, uttId)
        } catch (_: Exception) {
            TextToSpeech.ERROR
        }
        if (res != TextToSpeech.SUCCESS) {
            consecutiveErrors++
            if (consecutiveErrors >= 5) {
                stopPlaybackAndSelf()
                return
            }
            scheduleNextStep(token, stepIdx, 400L)
        }
    }

    private fun handleUtteranceFinished(utteranceId: String?, hadError: Boolean) {
        if (utteranceId == null) return
        val parts = utteranceId.split("_")
        if (parts.size != 2) return
        val token = parts[0].toLongOrNull() ?: return
        val stepIdx = parts[1].toIntOrNull() ?: return

        playbackHandler.post {
            if (token != sessionToken || !isPlaying || isPaused) return@post
            if (hadError) {
                consecutiveErrors++
                if (consecutiveErrors >= 5) {
                    stopPlaybackAndSelf()
                    return@post
                }
            } else {
                consecutiveErrors = 0
            }
            val delay = currentSteps.getOrNull(stepIdx)?.delayAfterMs ?: 800L
            scheduleNextStep(token, stepIdx, delay)
        }
    }

    private fun scheduleNextStep(token: Long, completedStepIdx: Int, delayMs: Long) {
        val runNext = Runnable {
            if (token != sessionToken || !isPlaying || isPaused) return@Runnable
            if (completedStepIdx + 1 < currentSteps.size) {
                speakStep(token, completedStepIdx + 1)
            } else {
                advanceToNextWord(token)
            }
        }
        if (delayMs <= 0L) {
            playbackHandler.post(runNext)
        } else {
            playbackHandler.postDelayed(runNext, delayMs)
        }
    }

    private fun scheduleAdvance(token: Long, delayMs: Long) {
        playbackHandler.postDelayed({
            if (token != sessionToken || !isPlaying || isPaused) return@postDelayed
            advanceToNextWord(token)
        }, delayMs)
    }

    private fun advanceToNextWord(token: Long) {
        if (token != sessionToken || !isPlaying || isPaused) return
        if (currentIndex + 1 < playlist.size) {
            currentIndex++
            playWordAtCurrentIndex()
        } else if (loopEnabled && playlist.isNotEmpty()) {
            currentIndex = 0
            playWordAtCurrentIndex()
        } else {
            stopPlaybackAndSelf()
        }
    }

    private fun cleanEnglishForTts(text: String): String {
        return text
            .replace("/", ", ")
            .replace("(", " ")
            .replace(")", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun cleanKoreanForTts(text: String): String {
        return text
            .replace("/", ", ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun parsePlaylist(json: String): List<PlayItem> {
        val list = ArrayList<PlayItem>()
        try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    PlayItem(
                        id = obj.optLong("id", -1L),
                        en = obj.optString("en", ""),
                        ko = obj.optString("ko", "")
                    )
                )
            }
        } catch (_: Exception) {}
        return list
    }

    private fun broadcastState() {
        val item = playlist.getOrNull(currentIndex)
        val obj = JSONObject().apply {
            put("playing", isPlaying)
            put("paused", isPaused)
            put("currentId", if (isPlaying && item != null) item.id else -1L)
            put("currentEn", if (isPlaying && item != null) item.en else "")
            put("currentKo", if (isPlaying && item != null) item.ko else "")
            put("index", if (isPlaying) currentIndex else 0)
            put("total", playlist.size)
            put("mode", mode)
        }
        val stateStr = obj.toString()
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")
        currentStateJson = stateStr
        stateListener?.invoke(stateStr)
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "단어 백그라운드 듣기",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "화면이 꺼진 상태에서도 단어 발음을 연속 재생합니다."
            setShowBadge(false)
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val item = playlist.getOrNull(currentIndex)
        val title = if (item != null) item.en else "모든 단어 재생 중"
        val modeLabel = when (mode) {
            "ko_en_shadow" -> "섀도잉"
            "en_ko" -> "영→한"
            else -> "영어만"
        }
        val subtitle = if (item != null) {
            "${item.ko}  (${currentIndex + 1}/${playlist.size} · $modeLabel)"
        } else {
            "단어 듣기 준비 중"
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pausePending = servicePendingIntent(ACTION_TOGGLE_PAUSE, 1)
        val nextPending = servicePendingIntent(ACTION_NEXT, 2)
        val stopPending = servicePendingIntent(ACTION_STOP, 3)

        val pauseIcon = if (isPaused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause
        val pauseLabel = if (isPaused) "재개" else "일시정지"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(openPending)
            .setOngoing(isPlaying && !isPaused)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(pauseIcon, pauseLabel, pausePending)
            .addAction(android.R.drawable.ic_media_next, "다음", nextPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "중지", stopPending)
            .build()
    }

    private fun servicePendingIntent(action: String, reqCode: Int): PendingIntent {
        val intent = Intent(this, TtsPlaybackService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this, reqCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun startAsForeground(): Boolean {
        return try {
            val notif = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, notif)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun updateNotification() {
        if (!isPlaying) return
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIF_ID, buildNotification())
        } catch (_: Exception) {}
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(90 * 60 * 1000L)
            }
        } catch (_: Exception) {}
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {}
    }

    private fun requestAudioFocus() {
        val am = audioManager ?: return
        abandonAudioFocus()
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener({ focusChange ->
                if (focusChange == AudioManager.AUDIOFOCUS_LOSS ||
                    focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                ) {
                    if (isPlaying && !isPaused) {
                        pauseInternal()
                    }
                }
            }, playbackHandler)
            .build()
        audioFocusRequest = req
        am.requestAudioFocus(req)
    }

    private fun abandonAudioFocus() {
        val req = audioFocusRequest ?: return
        audioManager?.abandonAudioFocusRequest(req)
        audioFocusRequest = null
    }

    override fun onDestroy() {
        serviceDestroyed = true
        ttsInitSeq++
        sessionToken++
        ttsHandler.removeCallbacksAndMessages(null)
        playbackHandler.removeCallbacksAndMessages(null)
        tts?.stop()
        tts?.shutdown()
        tts = null
        releaseWakeLock()
        abandonAudioFocus()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
