package cc.namekuji.tumugi.util

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Android TextToSpeech (TTS) 音声読み上げエンジンを管理するマネージャー。
 *
 * 【設計意図】
 * - 文章を行・文単位で分割し、発話進捗（UtteranceProgressListener）とStateFlowを連動。
 * - Binderスレッドとメインスレッドの競合を防ぐため状態アクセスを同期化し、
 *   セッションIDにより停止・再開時の古いコールバック誤発火を無視します。
 */
class TtsManager(context: Context) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private var isInitialized = false
    private val stateLock = Any()
    private var sessionId = 0L

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentSentenceIndex = MutableStateFlow(0)
    val currentSentenceIndex: StateFlow<Int> = _currentSentenceIndex.asStateFlow()

    private var sentences: List<String> = emptyList()
    private var currentIndex = 0
    private var currentSpeed = 1.0f
    private var currentPitch = 1.0f
    private var pendingStart = false

    companion object {
        private val SCRIPT_STYLE_REGEX = Regex("(?is)<(script|style)[^>]*>.*?</\\1>")
        private val RT_REGEX = Regex("(?is)<rt[^>]*>.*?</rt>")
        private val RP_REGEX = Regex("(?is)<rp[^>]*>.*?</rp>")
        private val TAG_REGEX = Regex("<[^>]*>")
        private val SENTENCE_SPLIT_REGEX = Regex("(?<=[。！？.?!\\n\\r])")
    }

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts?.setLanguage(Locale.JAPANESE)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.setLanguage(Locale.getDefault())
            }
            tts?.setSpeechRate(currentSpeed)
            tts?.setPitch(currentPitch)

            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    synchronized(stateLock) {
                        if (isCurrentSessionUtterance(utteranceId)) {
                            _isPlaying.value = true
                        }
                    }
                }

                override fun onDone(utteranceId: String?) {
                    synchronized(stateLock) {
                        if (!isCurrentSessionUtterance(utteranceId) || !_isPlaying.value) return
                        currentIndex++
                        _currentSentenceIndex.value = currentIndex
                        if (currentIndex < sentences.size) {
                            speakNextSentenceLocked()
                        } else {
                            _isPlaying.value = false
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    synchronized(stateLock) {
                        if (isCurrentSessionUtterance(utteranceId)) {
                            _isPlaying.value = false
                        }
                    }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    synchronized(stateLock) {
                        if (isCurrentSessionUtterance(utteranceId)) {
                            _isPlaying.value = false
                        }
                    }
                }
            })

            synchronized(stateLock) {
                isInitialized = true
                if (pendingStart && sentences.isNotEmpty()) {
                    pendingStart = false
                    speakNextSentenceLocked()
                }
            }
        } else {
            Log.e("TtsManager", "TTS initialization failed: $status")
            synchronized(stateLock) {
                pendingStart = false
                _isPlaying.value = false
            }
        }
    }

    private fun isCurrentSessionUtterance(utteranceId: String?): Boolean {
        val id = utteranceId ?: return false
        return id.startsWith("${sessionId}_")
    }

    fun startReading(htmlOrPlainText: String, startIndex: Int = 0, speed: Float = 1.0f, pitch: Float = 1.0f) {
        val cleanText = htmlOrPlainText
            .replace(SCRIPT_STYLE_REGEX, "")
            .replace(RT_REGEX, "")
            .replace(RP_REGEX, "")
            .replace(TAG_REGEX, "")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .trim()

        val maxLen = TextToSpeech.getMaxSpeechInputLength().coerceAtLeast(1000)
        val split = cleanText
            .split(SENTENCE_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .flatMap { sentence ->
                if (sentence.length <= maxLen) listOf(sentence) else sentence.chunked(maxLen)
            }

        synchronized(stateLock) {
            sessionId++
            currentSpeed = speed
            currentPitch = pitch
            tts?.setSpeechRate(speed)
            tts?.setPitch(pitch)
            sentences = split
            currentIndex = startIndex.coerceIn(0, (sentences.size - 1).coerceAtLeast(0))
            _currentSentenceIndex.value = currentIndex

            if (sentences.isEmpty()) {
                pendingStart = false
                _isPlaying.value = false
                tts?.stop()
                return
            }

            _isPlaying.value = true
            if (isInitialized) {
                pendingStart = false
                speakNextSentenceLocked()
            } else {
                pendingStart = true
            }
        }
    }

    private fun speakNextSentenceLocked() {
        while (currentIndex < sentences.size) {
            val text = sentences[currentIndex].trim()
            if (text.isEmpty()) {
                currentIndex++
                continue
            }
            if (!isInitialized) {
                pendingStart = true
                return
            }
            val utteranceId = "${sessionId}_$currentIndex"
            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
            }
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
            return
        }
        _isPlaying.value = false
    }

    fun setSpeed(speed: Float) {
        synchronized(stateLock) {
            currentSpeed = speed
            tts?.setSpeechRate(speed)
        }
    }

    fun setPitch(pitch: Float) {
        synchronized(stateLock) {
            currentPitch = pitch
            tts?.setPitch(pitch)
        }
    }

    fun pause() {
        synchronized(stateLock) {
            sessionId++
            pendingStart = false
            _isPlaying.value = false
            tts?.stop()
        }
    }

    fun resume() {
        synchronized(stateLock) {
            if (sentences.isNotEmpty() && currentIndex < sentences.size) {
                sessionId++
                _isPlaying.value = true
                if (isInitialized) {
                    speakNextSentenceLocked()
                } else {
                    pendingStart = true
                }
            }
        }
    }

    fun stop() {
        synchronized(stateLock) {
            sessionId++
            pendingStart = false
            _isPlaying.value = false
            currentIndex = 0
            _currentSentenceIndex.value = 0
            sentences = emptyList()
            tts?.stop()
        }
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
    }
}
