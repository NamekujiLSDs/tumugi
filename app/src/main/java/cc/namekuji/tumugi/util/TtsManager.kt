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
 * - 読み上げ中の文（currentSentenceIndex）をリーダー画面上のハイライトや自動スクロールと同期。
 * - 速度（speechRate）やピッチ（pitch）の動的変更に対応。
 */
class TtsManager(private val context: Context) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    private var isInitialized = false

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentSentenceIndex = MutableStateFlow(0)
    val currentSentenceIndex: StateFlow<Int> = _currentSentenceIndex.asStateFlow()

    private var sentences: List<String> = emptyList()
    private var currentIndex = 0
    private var currentSpeed = 1.0f
    private var currentPitch = 1.0f

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts?.setLanguage(Locale.JAPANESE)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.setLanguage(Locale.getDefault())
            }
            isInitialized = true
            tts?.setSpeechRate(currentSpeed)
            tts?.setPitch(currentPitch)

            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    _isPlaying.value = true
                }

                override fun onDone(utteranceId: String?) {
                    currentIndex++
                    _currentSentenceIndex.value = currentIndex
                    if (currentIndex < sentences.size && _isPlaying.value) {
                        speakNextSentence()
                    } else {
                        _isPlaying.value = false
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    _isPlaying.value = false
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    _isPlaying.value = false
                }
            })
        } else {
            Log.e("TtsManager", "TTS initialization failed: $status")
        }
    }

    fun startReading(htmlOrPlainText: String, startIndex: Int = 0, speed: Float = 1.0f, pitch: Float = 1.0f) {
        currentSpeed = speed
        currentPitch = pitch
        tts?.setSpeechRate(speed)
        tts?.setPitch(pitch)

        val cleanText = htmlOrPlainText
            .replace(Regex("<rt>[^<]*</rt>"), "") // ルビを除去
            .replace(Regex("<rp>[^<]*</rp>"), "")
            .replace(Regex("<[^>]*>"), "")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .trim()

        // 句点・改行等で文を分割
        sentences = cleanText.split(Regex("(?<=[。！？\n\r])")).filter { it.isNotBlank() }
        currentIndex = startIndex.coerceIn(0, (sentences.size - 1).coerceAtLeast(0))
        _currentSentenceIndex.value = currentIndex
        _isPlaying.value = true

        speakNextSentence()
    }

    private fun speakNextSentence() {
        if (!isInitialized || currentIndex >= sentences.size) {
            _isPlaying.value = false
            return
        }
        val text = sentences[currentIndex].trim()
        if (text.isEmpty()) {
            currentIndex++
            speakNextSentence()
            return
        }

        val params = Bundle()
        params.putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "sentence_$currentIndex")
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, "sentence_$currentIndex")
    }

    fun setSpeed(speed: Float) {
        currentSpeed = speed
        tts?.setSpeechRate(speed)
    }

    fun setPitch(pitch: Float) {
        currentPitch = pitch
        tts?.setPitch(pitch)
    }

    fun pause() {
        _isPlaying.value = false
        tts?.stop()
    }

    fun resume() {
        if (sentences.isNotEmpty() && currentIndex < sentences.size) {
            _isPlaying.value = true
            speakNextSentence()
        }
    }

    fun stop() {
        _isPlaying.value = false
        currentIndex = 0
        _currentSentenceIndex.value = 0
        sentences = emptyList()
        tts?.stop()
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
    }
}
