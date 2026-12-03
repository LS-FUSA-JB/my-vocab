package com.myvocab.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var webView: WebView
    private lateinit var dbHelper: VocabDbHelper
    private var singleTts: TextToSpeech? = null
    private var singleTtsReady = false
    private var lastBackPressedTime = 0L

    private val exportCsvLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.openOutputStream(uri)?.use { out ->
                val count = dbHelper.exportCsvStream(out)
                toast("CSV 백업 완료 (${count}개 단어)")
            }
        } catch (e: Exception) {
            toast("내보내기 실패: ${e.message}")
        }
    }

    private val importCsvLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.openInputStream(uri)?.use { input ->
                val (added, skipped) = dbHelper.importCsvStream(input)
                toast("불러오기 완료: 추가 ${added}개, 중복 제외 ${skipped}개")
                pushWordsRefreshToWeb()
            }
        } catch (e: Exception) {
            toast("불러오기 실패: ${e.message}")
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        dbHelper = VocabDbHelper(applicationContext)
        singleTts = TextToSpeech(this, this)

        webView = WebView(this).apply {
            setBackgroundColor(0xFF121212.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            addJavascriptInterface(AndroidBridge(), "Android")
        }
        setContentView(webView)
        webView.loadUrl("file:///android_asset/index.html")

        TtsPlaybackService.stateListener = { stateJson ->
            runOnUiThread {
                webView.evaluateJavascript(
                    "window.onPlaybackState && window.onPlaybackState($stateJson);",
                    null
                )
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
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

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            singleTtsReady = true
            singleTts?.let { tts ->
                TtsVoiceHelper.applyEnglishVoice(tts, TtsVoiceHelper.getSavedPreset(this))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val stateJson = TtsPlaybackService.getCurrentStateJson()
        webView.evaluateJavascript(
            "window.onPlaybackState && window.onPlaybackState($stateJson);",
            null
        )
    }

    override fun onDestroy() {
        TtsPlaybackService.stateListener = null
        singleTts?.stop()
        singleTts?.shutdown()
        singleTts = null
        super.onDestroy()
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
        runOnUiThread {
            webView.evaluateJavascript(
                "window.reloadFromNative && window.reloadFromNative();",
                null
            )
        }
    }

    private fun toast(msg: String) {
        runOnUiThread {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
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
        fun getVoicePreset(): String = TtsVoiceHelper.getSavedPreset(this@MainActivity)

        @JavascriptInterface
        fun setVoicePreset(preset: String, preview: Boolean, rate: Float) {
            val saved = TtsVoiceHelper.savePreset(this@MainActivity, preset)
            if (!preview) return
            runOnUiThread {
                val stateObj = try {
                    JSONObject(TtsPlaybackService.getCurrentStateJson())
                } catch (_: Exception) {
                    JSONObject()
                }
                if (stateObj.optBoolean("playing", false) && !stateObj.optBoolean("paused", false)) {
                    val pauseIntent = Intent(this@MainActivity, TtsPlaybackService::class.java).apply {
                        action = TtsPlaybackService.ACTION_PAUSE_ONLY
                    }
                    startService(pauseIntent)
                }

                if (singleTtsReady) {
                    singleTts?.let { tts ->
                        tts.stop()
                        val localeOk = TtsVoiceHelper.applyEnglishVoice(tts, saved)
                        tts.setSpeechRate(rate.coerceIn(0.5f, 1.8f))
                        val sample = if (saved.startsWith("uk_")) {
                            "Hello. Let's practice English words together."
                        } else {
                            "Hello. Let's practice English words together."
                        }
                        tts.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "voice_preview")
                        if (!localeOk) {
                            toast("기기에 영국 음성이 없어 기본 영어 음성으로 재생됩니다.")
                        }
                    }
                }
            }
        }

        @JavascriptInterface
        fun speakSingle(text: String, rate: Float) {
            runOnUiThread {
                val stateObj = try {
                    JSONObject(TtsPlaybackService.getCurrentStateJson())
                } catch (_: Exception) {
                    JSONObject()
                }
                if (stateObj.optBoolean("playing", false) && !stateObj.optBoolean("paused", false)) {
                    val pauseIntent = Intent(this@MainActivity, TtsPlaybackService::class.java).apply {
                        action = TtsPlaybackService.ACTION_PAUSE_ONLY
                    }
                    startService(pauseIntent)
                }

                if (singleTtsReady) {
                    singleTts?.let { tts ->
                        tts.stop()
                        TtsVoiceHelper.applyEnglishVoice(tts, TtsVoiceHelper.getSavedPreset(this@MainActivity))
                        tts.setSpeechRate(rate.coerceIn(0.5f, 1.8f))
                        tts.speak(cleanEnglish(text), TextToSpeech.QUEUE_FLUSH, null, "single")
                    }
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
                val intent = Intent(this@MainActivity, TtsPlaybackService::class.java).apply {
                    action = TtsPlaybackService.ACTION_START
                    putExtra(TtsPlaybackService.EXTRA_PLAYLIST_JSON, playlistJson)
                    putExtra(TtsPlaybackService.EXTRA_START_INDEX, startIndex)
                    putExtra(TtsPlaybackService.EXTRA_MODE, mode)
                    putExtra(TtsPlaybackService.EXTRA_RATE, rate)
                    putExtra(TtsPlaybackService.EXTRA_REPEAT, repeatCount)
                    putExtra(TtsPlaybackService.EXTRA_SHADOW_DELAY, shadowDelayMs)
                    putExtra(TtsPlaybackService.EXTRA_LOOP, loopEnabled)
                }
                ContextCompat.startForegroundService(this@MainActivity, intent)
            }
        }

        @JavascriptInterface
        fun togglePausePlay() {
            runOnUiThread {
                val intent = Intent(this@MainActivity, TtsPlaybackService::class.java).apply {
                    action = TtsPlaybackService.ACTION_TOGGLE_PAUSE
                }
                startService(intent)
            }
        }

        @JavascriptInterface
        fun nextWord() {
            runOnUiThread {
                val intent = Intent(this@MainActivity, TtsPlaybackService::class.java).apply {
                    action = TtsPlaybackService.ACTION_NEXT
                }
                startService(intent)
            }
        }

        @JavascriptInterface
        fun prevWord() {
            runOnUiThread {
                val intent = Intent(this@MainActivity, TtsPlaybackService::class.java).apply {
                    action = TtsPlaybackService.ACTION_PREV
                }
                startService(intent)
            }
        }

        @JavascriptInterface
        fun stopContinuousPlay() {
            runOnUiThread {
                val intent = Intent(this@MainActivity, TtsPlaybackService::class.java).apply {
                    action = TtsPlaybackService.ACTION_STOP
                }
                startService(intent)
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
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    startActivity(intent)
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
