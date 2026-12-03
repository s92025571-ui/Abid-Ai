package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.ai.LanguageDetector
import com.example.model.AssistantLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

private const val TAG = "VoiceAssistantManager"

sealed interface SpeechRecognitionState {
    data object Idle : SpeechRecognitionState
    data class Listening(
        val rmsDb: Float = 0f,
        val partialText: String = ""
    ) : SpeechRecognitionState
    data class Error(val message: String) : SpeechRecognitionState
}

data class TtsState(
    val isReady: Boolean = false,
    val isSpeaking: Boolean = false,
    val activeMessageId: Long? = null,
    val availableLanguagesSummary: String = "Checking device voices...",
    val statusNotice: String? = null
)

class VoiceAssistantManager(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var currentSpeechRate: Float = 1.0f
    private var pendingOnUtteranceDone: (() -> Unit)? = null

    private val _speechState = MutableStateFlow<SpeechRecognitionState>(SpeechRecognitionState.Idle)
    val speechState: StateFlow<SpeechRecognitionState> = _speechState.asStateFlow()

    private val _ttsState = MutableStateFlow(TtsState())
    val ttsState: StateFlow<TtsState> = _ttsState.asStateFlow()

    private var onFinalRecognized: ((String) -> Unit)? = null
    private var onRecognitionErrorCallback: ((String) -> Unit)? = null

    init {
        initTextToSpeech()
    }

    private fun initTextToSpeech() {
        mainHandler.post {
            try {
                tts = TextToSpeech(appContext) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        configureTtsListener()
                        val summary = buildVoiceAvailabilitySummary()
                        _ttsState.value = _ttsState.value.copy(
                            isReady = true,
                            availableLanguagesSummary = summary
                        )
                    } else {
                        Log.e(TAG, "TextToSpeech initialization failed with status: $status")
                        _ttsState.value = _ttsState.value.copy(
                            isReady = false,
                            availableLanguagesSummary = "Text-to-Speech engine unavailable on this device.",
                            statusNotice = "Text-to-Speech engine could not be initialized on this device."
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error creating TextToSpeech", e)
                _ttsState.value = _ttsState.value.copy(
                    isReady = false,
                    statusNotice = "Text-to-Speech is unavailable on this device."
                )
            }
        }
    }

    private fun configureTtsListener() {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _ttsState.value = _ttsState.value.copy(isSpeaking = true)
            }

            override fun onDone(utteranceId: String?) {
                _ttsState.value = _ttsState.value.copy(
                    isSpeaking = false,
                    activeMessageId = null
                )
                val callback = pendingOnUtteranceDone
                pendingOnUtteranceDone = null
                if (callback != null) {
                    mainHandler.post { callback() }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                _ttsState.value = _ttsState.value.copy(
                    isSpeaking = false,
                    activeMessageId = null
                )
                pendingOnUtteranceDone = null
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                Log.e(TAG, "TTS utterance error code=$errorCode")
                _ttsState.value = _ttsState.value.copy(
                    isSpeaking = false,
                    activeMessageId = null,
                    statusNotice = "Voice playback interrupted (error $errorCode)."
                )
                pendingOnUtteranceDone = null
            }
        })
    }

    private fun isLocaleAvailable(locale: Locale): Boolean {
        val engine = tts ?: return false
        val result = engine.isLanguageAvailable(locale)
        return result >= TextToSpeech.LANG_AVAILABLE
    }

    private fun buildVoiceAvailabilitySummary(): String {
        val supported = mutableListOf<String>()
        if (isLocaleAvailable(Locale.US) || isLocaleAvailable(Locale.ENGLISH)) supported.add("English")
        if (isLocaleAvailable(Locale("ur", "PK")) || isLocaleAvailable(Locale("ur"))) supported.add("Urdu")
        if (isLocaleAvailable(Locale("pa", "IN")) || isLocaleAvailable(Locale("pa"))) supported.add("Punjabi")
        return if (supported.isEmpty()) {
            "No offline voice packs detected"
        } else {
            "Device TTS voices: ${supported.joinToString(", ")}"
        }
    }

    fun setSpeechRate(rate: Float) {
        currentSpeechRate = rate.coerceIn(0.6f, 1.8f)
        mainHandler.post {
            tts?.setSpeechRate(currentSpeechRate)
        }
    }

    fun clearTtsNotice() {
        _ttsState.value = _ttsState.value.copy(statusNotice = null)
    }

    fun clearSpeechError() {
        if (_speechState.value is SpeechRecognitionState.Error) {
            _speechState.value = SpeechRecognitionState.Idle
        }
    }

    fun startListening(
        languagePreference: AssistantLanguage,
        onResult: (String) -> Unit,
        onError: (String) -> Unit = {}
    ) {
        mainHandler.post {
            // Interrupt active TTS immediately when user initiates speech input
            stopSpeakingInternal(clearCallback = true)

            if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                val msg = "Speech recognition is unavailable on this device. Check Google speech services in Android Settings."
                _speechState.value = SpeechRecognitionState.Error(msg)
                onError(msg)
                return@post
            }

            onFinalRecognized = onResult
            onRecognitionErrorCallback = onError

            try {
                speechRecognizer?.destroy()
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(appContext).apply {
                    setRecognitionListener(createRecognitionListener())
                }

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)

                    when (languagePreference) {
                        AssistantLanguage.ENGLISH -> {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "en-US")
                        }
                        AssistantLanguage.URDU -> {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ur-PK")
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ur-PK")
                        }
                        AssistantLanguage.ROMAN_URDU -> {
                            // Spoken Urdu/Hindi recognition feeds into Roman Urdu prompt pipeline
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ur-PK")
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ur-PK")
                        }
                        AssistantLanguage.PUNJABI -> {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pa-IN")
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "pa-IN")
                        }
                        AssistantLanguage.AUTO_DETECT -> {
                            // Let the system recognizer use default/multilingual capabilities
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                        }
                    }
                }

                _speechState.value = SpeechRecognitionState.Listening(rmsDb = 0f, partialText = "")
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start SpeechRecognizer", e)
                val msg = "Could not start microphone recognition: ${e.localizedMessage ?: "unknown error"}"
                _speechState.value = SpeechRecognitionState.Error(msg)
                onError(msg)
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            try {
                speechRecognizer?.stopListening()
                speechRecognizer?.cancel()
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping SpeechRecognizer", e)
            }
            _speechState.value = SpeechRecognitionState.Idle
        }
    }

    private fun createRecognitionListener(): RecognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            _speechState.value = SpeechRecognitionState.Listening(rmsDb = 0f, partialText = "")
        }

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) {
            val current = _speechState.value
            if (current is SpeechRecognitionState.Listening) {
                _speechState.value = current.copy(rmsDb = rmsdB.coerceIn(0f, 12f))
            }
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
            val message = when (error) {
                SpeechRecognizer.ERROR_AUDIO -> "Audio recording error. Please check your microphone."
                SpeechRecognizer.ERROR_CLIENT -> {
                    _speechState.value = SpeechRecognitionState.Idle
                    return
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    "Microphone permission is required for voice input."
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                    "Network error during speech recognition. Please check your internet connection."
                SpeechRecognizer.ERROR_NO_MATCH ->
                    "Didn't catch that. Please speak clearly and try again."
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                    "Speech recognizer is busy. Please wait a moment."
                SpeechRecognizer.ERROR_SERVER ->
                    "Speech service unavailable. Try again shortly."
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                    "No speech detected. Tap the microphone to try again."
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                    "Selected speech recognition language pack is unavailable on this device."
                else -> "Speech recognition error ($error). Please try again."
            }
            _speechState.value = SpeechRecognitionState.Error(message)
            onRecognitionErrorCallback?.invoke(message)
        }

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val recognized = matches?.firstOrNull()?.trim().orEmpty()
            _speechState.value = SpeechRecognitionState.Idle
            if (recognized.isNotEmpty()) {
                onFinalRecognized?.invoke(recognized)
            } else {
                val msg = "No speech recognized. Please try again."
                _speechState.value = SpeechRecognitionState.Error(msg)
                onRecognitionErrorCallback?.invoke(msg)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            val current = _speechState.value
            if (current is SpeechRecognitionState.Listening && partial.isNotEmpty()) {
                _speechState.value = current.copy(partialText = partial)
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    fun speak(
        text: String,
        language: AssistantLanguage,
        messageId: Long? = null,
        onFinished: (() -> Unit)? = null
    ) {
        val cleanText = LanguageDetector.cleanTextForSpeech(text)
        if (cleanText.isBlank()) {
            onFinished?.invoke()
            return
        }

        mainHandler.post {
            val engine = tts
            if (engine == null || !_ttsState.value.isReady) {
                _ttsState.value = _ttsState.value.copy(
                    statusNotice = "Text-to-Speech is not ready on this device."
                )
                onFinished?.invoke()
                return@post
            }

            val (selectedLocale, notice) = selectBestLocaleForLanguage(engine, language)
            engine.language = selectedLocale
            selectBestVoiceForLocale(engine, selectedLocale)?.let { bestVoice ->
                engine.voice = bestVoice
            }
            engine.setSpeechRate(currentSpeechRate)

            pendingOnUtteranceDone = onFinished
            _ttsState.value = _ttsState.value.copy(
                isSpeaking = true,
                activeMessageId = messageId,
                statusNotice = notice
            )

            val utteranceId = UUID.randomUUID().toString()
            engine.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }
    }

    private fun selectBestLocaleForLanguage(
        engine: TextToSpeech,
        language: AssistantLanguage
    ): Pair<Locale, String?> {
        val candidates: List<Locale> = when (language) {
            AssistantLanguage.URDU -> listOf(
                Locale("ur", "PK"),
                Locale("ur", "IN"),
                Locale("ur")
            )
            AssistantLanguage.PUNJABI -> listOf(
                Locale("pa", "IN"),
                Locale("pa", "PK"),
                Locale("pa"),
                Locale("ur", "PK")
            )
            AssistantLanguage.ROMAN_URDU -> listOf(
                Locale("en", "IN"),
                Locale("en", "GB"),
                Locale.US
            )
            AssistantLanguage.ENGLISH, AssistantLanguage.AUTO_DETECT -> listOf(
                Locale.US,
                Locale("en", "GB"),
                Locale.ENGLISH
            )
        }

        for (candidate in candidates) {
            val status = engine.isLanguageAvailable(candidate)
            if (status >= TextToSpeech.LANG_AVAILABLE) {
                return candidate to null
            }
        }

        val fallbackNotice = when (language) {
            AssistantLanguage.URDU ->
                "Urdu voice pack is unavailable on this device. Install Urdu TTS in Android Speech Settings for native Urdu playback."
            AssistantLanguage.PUNJABI ->
                "Punjabi voice pack is unavailable on this device. Install Punjabi TTS in Android Speech Settings for native Punjabi playback."
            else -> null
        }

        val fallback = if (engine.isLanguageAvailable(Locale.US) >= TextToSpeech.LANG_AVAILABLE) {
            Locale.US
        } else {
            Locale.getDefault()
        }
        return fallback to fallbackNotice
    }

    private fun selectBestVoiceForLocale(engine: TextToSpeech, locale: Locale): Voice? {
        return try {
            val voices = engine.voices ?: return null
            voices
                .filter { voice ->
                    voice.locale.language.equals(locale.language, ignoreCase = true) &&
                        !voice.isNetworkConnectionRequired
                }
                .maxByOrNull { voice ->
                    var score = voice.quality
                    if (voice.locale.country.equals(locale.country, ignoreCase = true)) {
                        score += 100
                    }
                    score
                } ?: voices.firstOrNull {
                it.locale.language.equals(locale.language, ignoreCase = true)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to query TTS voices", e)
            null
        }
    }

    fun stopSpeaking() {
        mainHandler.post {
            stopSpeakingInternal(clearCallback = true)
        }
    }

    private fun stopSpeakingInternal(clearCallback: Boolean) {
        if (clearCallback) {
            pendingOnUtteranceDone = null
        }
        try {
            tts?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping TTS", e)
        }
        _ttsState.value = _ttsState.value.copy(
            isSpeaking = false,
            activeMessageId = null
        )
    }

    fun release() {
        mainHandler.post {
            pendingOnUtteranceDone = null
            try {
                speechRecognizer?.destroy()
                speechRecognizer = null
            } catch (e: Exception) {
                Log.w(TAG, "Error destroying SpeechRecognizer", e)
            }
            try {
                tts?.stop()
                tts?.shutdown()
                tts = null
            } catch (e: Exception) {
                Log.w(TAG, "Error shutting down TTS", e)
            }
        }
    }
}
