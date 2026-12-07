package com.myvocab.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.view.ViewGroup
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    companion object {
        private val ALLOWED_EXTERNAL_HOSTS = setOf(
            "en.dict.naver.com",
            "youglish.com"
        )
    }

    private lateinit var webView: WebView
    private lateinit var dbHelper: VocabDbHelper
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    @Volatile
    private var singleTts: TextToSpeech? = null
    @Volatile
    private var singleTtsReady = false
    @Volatile
    private var ttsChecked = false
    private var ttsInitSeq = 0L
    private var needsTtsRefreshOnResume = false
    private var pendingDelayedRecheck = false
    private var lastBackPressedTime = 0L

    private val exportCsvLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri: Uri? ->
        if (uri == null || ioExecutor.isShutdown) return@registerForActivityResult
        ioExecutor.execute {
            try {
                contentResolver.openOutputStream(uri)?.use { out ->
                    val count = dbHelper.exportCsvStream(out)
                    toast("CSV 백업 완료 (${count}개 단어)")
                } ?: toast("파일을 저장할 수 없습니다.")
            } catch (_: Exception) {
                toast("CSV 내보내기 중 오류가 발생했습니다.")
            }
        }
    }

    private val importCsvLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null || ioExecutor.isShutdown) return@registerForActivityResult
        ioExecutor.execute {
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    val (added, skipped) = dbHelper.importCsvStream(input)
                    toast("불러오기 완료: 추가 ${added}개, 중복 제외 ${skipped}개")
                    pushWordsRefreshToWeb()
                } ?: toast("파일을 읽을 수 없습니다.")
            } catch (_: VocabDbHelper.FileTooLargeException) {
                toast("파일 크기가 너무 큽니다 (최대 15MB).")
            } catch (_: Exception) {
                toast("CSV 불러오기 중 오류가 발생했습니다. 파일 형식을 확인해 주세요.")
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        dbHelper = VocabDbHelper(applicationContext)

        webView = WebView(this).apply {
            setBackgroundColor(0xFF121212.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            @Suppress("DEPRECATION")
            settings.allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            settings.allowUniversalAccessFromFileURLs = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val uri = request?.url ?: return false
                    if (uri.scheme == "file" && uri.path == "/android_asset/index.html") {
                        return false
                    }
                    openSafeExternalUri(uri)
                    return true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    pushVoiceCatalogToWeb()
                    val stateJson = TtsPlaybackService.getCurrentStateJson()
                    evalJsSafe("window.onPlaybackState && window.onPlaybackState($stateJson);")
                }
            }
            webChromeClient = WebChromeClient()
            addJavascriptInterface(AndroidBridge(), "Android")
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        val rootContainer = FrameLayout(this).apply {
            setBackgroundColor(0xFF121212.toInt())
            addView(
                webView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            WindowInsetsCompat.CONSUMED
        }

        setContentView(rootContainer)
        webView.loadUrl("file:///android_asset/index.html")
        initSingleTts(bumpGeneration = false)

        TtsPlaybackService.stateListener = { stateJson ->
            evalJsSafe("window.onPlaybackState && window.onPlaybackState($stateJson);")
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isFinishing || isDestroyed) return
                webView.evaluateJavascript(
                    "(function(){ return window.handleAndroidBack ? window.handleAndroidBack() : false; })();"
                ) { result ->
                    if (result != "true") {
                        val now = System.currentTimeMillis()
                        if (now - lastBackPressedTime < 1800) {
                            finish()
                        } else {
                            lastBackPressedTime = now
                            toast("한 번 더 누르면 종료합니다.")
                        }
                    }
                }
            }
        })
    }

    private fun initSingleTts(bumpGeneration: Boolean, allowDelayedRetry: Boolean = false) {
        if (bumpGeneration) {
            TtsVoiceHelper.bumpTtsGeneration()
        }
        ttsInitSeq += 1L
        val seq = ttsInitSeq
        singleTtsReady = false
        ttsChecked = false
        pendingDelayedRecheck = allowDelayedRetry
        val old = singleTts
        singleTts = null
        try {
            old?.stop()
            old?.shutdown()
        } catch (_: Exception) {}

        if (bumpGeneration) {
            pushVoiceCatalogToWeb()
        }

        var created: TextToSpeech? = null
        val timeoutTask = Runnable {
            if (!isFinishing && !isDestroyed && seq == ttsInitSeq && !ttsChecked) {
                ttsChecked = true
                singleTtsReady = false
                pendingDelayedRecheck = false
                pushVoiceCatalogToWeb()
            }
        }
        mainHandler.postDelayed(timeoutTask, 4500L)

        try {
            created = TextToSpeech(this) { status ->
                mainHandler.post {
                    mainHandler.removeCallbacks(timeoutTask)
                    if (isFinishing || isDestroyed || seq != ttsInitSeq) {
                        try { created?.shutdown() } catch (_: Exception) {}
                        return@post
                    }
                    ttsChecked = true
                    if (status == TextToSpeech.SUCCESS) {
                        singleTtsReady = true
                        val active = created ?: singleTts
                        active?.let { tts ->
                            tts.setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                    .build()
                            )
                            TtsVoiceHelper.applyEnglishVoice(this, tts, TtsVoiceHelper.getSavedPreset(this))
                        }
                        pushVoiceCatalogToWeb()

                        // If user just returned from TTS install screen and voice pack is still unpacking,
                        // perform one automatic silent re-check 2.5 seconds later.
                        if (pendingDelayedRecheck && !TtsVoiceHelper.hasUsEnglishTtsAvailable(active)) {
                            pendingDelayedRecheck = false
                            mainHandler.postDelayed({
                                if (!isFinishing && !isDestroyed && seq == ttsInitSeq &&
                                    !TtsVoiceHelper.hasUsEnglishTtsAvailable(currentReadyTts())
                                ) {
                                    initSingleTts(bumpGeneration = true, allowDelayedRetry = false)
                                }
                            }, 2500L)
                        } else {
                            pendingDelayedRecheck = false
                        }
                    } else {
                        singleTtsReady = false
                        pendingDelayedRecheck = false
                        pushVoiceCatalogToWeb()
                    }
                }
            }
            singleTts = created
        } catch (_: Exception) {
            mainHandler.removeCallbacks(timeoutTask)
            ttsChecked = true
            singleTtsReady = false
            pendingDelayedRecheck = false
            singleTts = null
            pushVoiceCatalogToWeb()
        }
    }

    private fun recreateSingleTts(allowDelayedRetry: Boolean = false) {
        initSingleTts(bumpGeneration = true, allowDelayedRetry = allowDelayedRetry)
    }

    private fun currentReadyTts(): TextToSpeech? {
        return if (singleTtsReady) singleTts else null
    }

    private fun pushVoiceCatalogToWeb() {
        val catalogJson = TtsVoiceHelper.buildVoiceCatalogJson(this, currentReadyTts(), ttsChecked)
        evalJsSafe("window.onVoiceCatalogUpdated && window.onVoiceCatalogUpdated($catalogJson);")
    }

    override fun onResume() {
        super.onResume()
        val stateJson = TtsPlaybackService.getCurrentStateJson()
        evalJsSafe("window.onPlaybackState && window.onPlaybackState($stateJson);")
        if (needsTtsRefreshOnResume) {
            needsTtsRefreshOnResume = false
            recreateSingleTts(allowDelayedRetry = true)
        }
    }

    override fun onDestroy() {
        ttsInitSeq++
        singleTtsReady = false
        mainHandler.removeCallbacksAndMessages(null)
        TtsPlaybackService.stateListener = null
        val old = singleTts
        singleTts = null
        try {
            old?.stop()
            old?.shutdown()
        } catch (_: Exception) {}
        ioExecutor.shutdown()
        if (::webView.isInitialized) {
            try {
                webView.stopLoading()
                webView.removeJavascriptInterface("Android")
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.destroy()
            } catch (_: Exception) {}
        }
        super.onDestroy()
    }

    private fun evalJsSafe(script: String) {
        runOnUiThread {
            if (!isFinishing && !isDestroyed && ::webView.isInitialized) {
                webView.evaluateJavascript(script, null)
            }
        }
    }

    private fun safeStartService(intent: Intent) {
        try {
            startService(intent)
        } catch (_: Exception) {}
    }

    private fun openSafeExternalUri(uri: Uri) {
        val scheme = uri.scheme?.lowercase(Locale.US)
        val host = uri.host?.lowercase(Locale.US)
        if (scheme != "https" || host == null || host !in ALLOWED_EXTERNAL_HOSTS) {
            toast("허용되지 않은 외부 링크입니다.")
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: Exception) {
            toast("브라우저를 열 수 없습니다.")
        }
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                ActivityCompat.requestPermissions(
                    this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001
                )
            }
        }
    }

    private fun pushWordsRefreshToWeb() {
        evalJsSafe("window.reloadFromNative && window.reloadFromNative();")
    }

    private fun toast(msg: String) {
        runOnUiThread {
            if (!isDestroyed) {
                Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun cleanEnglish(text: String): String {
        return text
            .replace("/", ", ")
            .replace("(", " ")
            .replace(")", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun pauseBackgroundIfPlaying() {
        val stateObj = try {
            JSONObject(TtsPlaybackService.getCurrentStateJson())
        } catch (_: Exception) {
            JSONObject()
        }
        if (stateObj.optBoolean("playing", false) && !stateObj.optBoolean("paused", false)) {
            val pauseIntent = Intent(this@MainActivity, TtsPlaybackService::class.java).apply {
                action = TtsPlaybackService.ACTION_PAUSE_ONLY
            }
            safeStartService(pauseIntent)
        }
    }

    inner class AndroidBridge {

        @JavascriptInterface
        fun getAllWords(): String = dbHelper.getAllWordsJson()

        @JavascriptInterface
        fun addWord(en: String, ko: String, tag: String, memo: String): String =
            dbHelper.addWord(en, ko, tag, memo)

        @JavascriptInterface
        fun updateWord(id: Long, en: String, ko: String, tag: String, memo: String): String =
            dbHelper.updateWord(id, en, ko, tag, memo)

        @JavascriptInterface
        fun deleteWord(id: Long): String = dbHelper.deleteWord(id)

        @JavascriptInterface
        fun setStar(id: Long, starred: Boolean): String = dbHelper.setStar(id, starred)

        @JavascriptInterface
        fun bulkAddLines(rawText: String): String = dbHelper.bulkAddLines(rawText)

        @JavascriptInterface
        fun setVoicePreset(preset: String, preview: Boolean, rate: Float) {
            val saved = TtsVoiceHelper.savePreset(this@MainActivity, preset)
            if (!preview) return
            runOnUiThread {
                pauseBackgroundIfPlaying()
                if (singleTtsReady) {
                    singleTts?.let { tts ->
                        tts.stop()
                        TtsVoiceHelper.applyEnglishVoice(this@MainActivity, tts, saved)
                        tts.setSpeechRate(TtsVoiceHelper.safeRate(rate))
                        tts.speak(
                            "Hello. Let's practice English words together.",
                            TextToSpeech.QUEUE_FLUSH,
                            null,
                            "voice_preview"
                        )
                    }
                }
            }
        }

        @JavascriptInterface
        fun getVoiceCatalog(): String {
            return TtsVoiceHelper.buildVoiceCatalogJson(
                this@MainActivity,
                currentReadyTts(),
                ttsChecked
            )
        }

        @JavascriptInterface
        fun previewVoiceByName(voiceName: String, rate: Float) {
            runOnUiThread {
                pauseBackgroundIfPlaying()
                if (singleTtsReady) {
                    singleTts?.let { tts ->
                        tts.stop()
                        if (TtsVoiceHelper.applySpecificVoiceByName(tts, voiceName)) {
                            tts.setSpeechRate(TtsVoiceHelper.safeRate(rate))
                            tts.speak(
                                "Hello. Let's practice English words together.",
                                TextToSpeech.QUEUE_FLUSH,
                                null,
                                "voice_picker_preview"
                            )
                        } else {
                            toast("선택한 음성을 재생할 수 없습니다.")
                        }
                    }
                }
            }
        }

        @JavascriptInterface
        fun assignCustomVoice(
            slot: String,
            voiceName: String,
            label: String,
            activateAndPreview: Boolean,
            rate: Float
        ): String {
            val ok = TtsVoiceHelper.saveCustomVoice(this@MainActivity, slot, voiceName, label)
            if (ok && activateAndPreview) {
                val saved = TtsVoiceHelper.savePreset(this@MainActivity, slot)
                runOnUiThread {
                    pauseBackgroundIfPlaying()
                    if (singleTtsReady) {
                        singleTts?.let { tts ->
                            tts.stop()
                            TtsVoiceHelper.applyEnglishVoice(this@MainActivity, tts, saved)
                            tts.setSpeechRate(TtsVoiceHelper.safeRate(rate))
                            tts.speak(
                                "Hello. Let's practice English words together.",
                                TextToSpeech.QUEUE_FLUSH,
                                null,
                                "voice_preview"
                            )
                        }
                    }
                }
            }
            val catalogObj = JSONObject(
                TtsVoiceHelper.buildVoiceCatalogJson(
                    this@MainActivity,
                    currentReadyTts(),
                    ttsChecked
                )
            )
            catalogObj.put("ok", ok)
            return catalogObj.toString()
        }

        @JavascriptInterface
        fun clearCustomVoice(slot: String): String {
            TtsVoiceHelper.clearCustomVoice(this@MainActivity, slot)
            return TtsVoiceHelper.buildVoiceCatalogJson(
                this@MainActivity,
                currentReadyTts(),
                ttsChecked
            )
        }

        @JavascriptInterface
        fun refreshDeviceVoices() {
            runOnUiThread {
                recreateSingleTts()
            }
        }

        @JavascriptInterface
        fun openTtsVoiceInstall() {
            runOnUiThread {
                needsTtsRefreshOnResume = true
                val activeEnginePkg = try {
                    singleTts?.defaultEngine?.takeIf { it.isNotBlank() }
                } catch (_: Exception) {
                    null
                }
                val targetedIntent = if (activeEnginePkg != null) {
                    Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
                        setPackage(activeEnginePkg)
                    }
                } else {
                    null
                }
                val candidates = listOfNotNull(
                    targetedIntent,
                    Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA),
                    Intent("com.android.settings.TTS_SETTINGS"),
                    Intent(Settings.ACTION_SETTINGS)
                )
                for (intent in candidates) {
                    try {
                        if (intent.resolveActivity(packageManager) != null) {
                            startActivity(intent)
                            return@runOnUiThread
                        }
                    } catch (_: Exception) {}
                }
                // Fallback: attempt direct launch without resolveActivity filter
                for (intent in candidates) {
                    try {
                        startActivity(intent)
                        return@runOnUiThread
                    } catch (_: Exception) {}
                }
                needsTtsRefreshOnResume = false
                toast("설정 > 일반 > 글자 읽어주기에서 미국 영어 음성을 추가해 주세요.")
            }
        }

        @JavascriptInterface
        fun openTtsSettings() {
            runOnUiThread {
                needsTtsRefreshOnResume = true
                try {
                    startActivity(Intent("com.android.settings.TTS_SETTINGS"))
                } catch (_: Exception) {
                    try {
                        startActivity(Intent(Settings.ACTION_SETTINGS))
                    } catch (_: Exception) {
                        needsTtsRefreshOnResume = false
                        toast("기기의 글자 읽어주기 설정을 열 수 없습니다.")
                    }
                }
            }
        }

        @JavascriptInterface
        fun speakSingle(text: String, rate: Float) {
            runOnUiThread {
                pauseBackgroundIfPlaying()
                val cleaned = cleanEnglish(text)
                if (cleaned.isEmpty()) return@runOnUiThread
                if (singleTtsReady) {
                    singleTts?.let { tts ->
                        tts.stop()
                        TtsVoiceHelper.applyEnglishVoice(
                            this@MainActivity,
                            tts,
                            TtsVoiceHelper.getSavedPreset(this@MainActivity)
                        )
                        tts.setSpeechRate(TtsVoiceHelper.safeRate(rate))
                        tts.speak(cleaned, TextToSpeech.QUEUE_FLUSH, null, "single")
                    }
                } else if (!ttsChecked) {
                    toast("음성 엔진 준비 중입니다. 잠시 후 다시 눌러주세요.")
                }
            }
        }

        @JavascriptInterface
        fun startContinuousPlay(
            playlistJson: String,
            startIndex: Int,
            mode: String,
            rate: Float,
            repeatCount: Int,
            shadowDelayMs: Long,
            loopEnabled: Boolean
        ) {
            runOnUiThread {
                ensureNotificationPermission()
                singleTts?.stop()
                TtsPlaybackService.pendingPlaylistJson = playlistJson
                val intent = Intent(this@MainActivity, TtsPlaybackService::class.java).apply {
                    action = TtsPlaybackService.ACTION_START
                    putExtra(TtsPlaybackService.EXTRA_START_INDEX, startIndex)
                    putExtra(TtsPlaybackService.EXTRA_MODE, mode)
                    putExtra(TtsPlaybackService.EXTRA_RATE, rate)
                    putExtra(TtsPlaybackService.EXTRA_REPEAT, repeatCount)
                    putExtra(TtsPlaybackService.EXTRA_SHADOW_DELAY, shadowDelayMs)
                    putExtra(TtsPlaybackService.EXTRA_LOOP, loopEnabled)
                }
                try {
                    ContextCompat.startForegroundService(this@MainActivity, intent)
                } catch (_: Exception) {
                    TtsPlaybackService.pendingPlaylistJson = null
                    toast("백그라운드 재생을 시작할 수 없습니다.")
                }
            }
        }

        @JavascriptInterface
        fun togglePausePlay() {
            runOnUiThread {
                val intent = Intent(this@MainActivity, TtsPlaybackService::class.java).apply {
                    action = TtsPlaybackService.ACTION_TOGGLE_PAUSE
                }
                safeStartService(intent)
            }
        }

        @JavascriptInterface
        fun nextWord() {
            runOnUiThread {
                val intent = Intent(this@MainActivity, TtsPlaybackService::class.java).apply {
                    action = TtsPlaybackService.ACTION_NEXT
                }
                safeStartService(intent)
            }
        }

        @JavascriptInterface
        fun prevWord() {
            runOnUiThread {
                val intent = Intent(this@MainActivity, TtsPlaybackService::class.java).apply {
                    action = TtsPlaybackService.ACTION_PREV
                }
                safeStartService(intent)
            }
        }

        @JavascriptInterface
        fun stopContinuousPlay() {
            runOnUiThread {
                val intent = Intent(this@MainActivity, TtsPlaybackService::class.java).apply {
                    action = TtsPlaybackService.ACTION_STOP
                }
                safeStartService(intent)
            }
        }

        @JavascriptInterface
        fun getPlaybackState(): String = TtsPlaybackService.getCurrentStateJson()

        @JavascriptInterface
        fun exportCsv() {
            runOnUiThread {
                val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                exportCsvLauncher.launch("모든단어_백업_${stamp}.csv")
            }
        }

        @JavascriptInterface
        fun importCsv() {
            runOnUiThread {
                importCsvLauncher.launch(arrayOf("text/*", "application/csv", "application/octet-stream", "*/*"))
            }
        }

        @JavascriptInterface
        fun openExternalUrl(url: String) {
            runOnUiThread {
                try {
                    openSafeExternalUri(Uri.parse(url))
                } catch (_: Exception) {
                    toast("브라우저를 열 수 없습니다.")
                }
            }
        }

        @JavascriptInterface
        fun showToast(msg: String) {
            toast(msg)
        }
    }
}
