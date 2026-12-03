package com.example.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.LanguageDetector
import com.example.data.local.AbidDatabase
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionWithPreview
import com.example.data.preferences.SettingsRepository
import com.example.data.repository.ChatRepository
import com.example.data.repository.ConnectionCheckResult
import com.example.data.repository.GeminiAssistantRepository
import com.example.data.repository.StreamChunkEvent
import com.example.model.AppThemeMode
import com.example.model.AssistantLanguage
import com.example.model.UserSettings
import com.example.voice.SpeechRecognitionState
import com.example.voice.TtsState
import com.example.voice.VoiceAssistantManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val TAG = "AbidAssistantVM"

sealed interface GenerationUiState {
    data object Idle : GenerationUiState
    data class Loading(val placeholderMessageId: Long) : GenerationUiState
    data class Streaming(val messageId: Long, val liveText: String) : GenerationUiState
    data class Error(val message: String) : GenerationUiState
}

sealed interface ConnectionStatusUi {
    data object Ready : ConnectionStatusUi
    data object Checking : ConnectionStatusUi
    data class Connected(val modelId: String, val latencyMs: Long?) : ConnectionStatusUi
    data class Disconnected(val reason: String) : ConnectionStatusUi
}

class AbidAssistantViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AbidDatabase.getInstance(application)
    private val chatRepository = ChatRepository(database.chatDao())
    private val settingsRepository = SettingsRepository(application)
    private val geminiRepository = GeminiAssistantRepository(application)
    private val voiceManager = VoiceAssistantManager(application)

    val settings: StateFlow<UserSettings> = settingsRepository.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = UserSettings()
        )

    val sessions: StateFlow<List<ChatSessionWithPreview>> = chatRepository.observeSessions()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _currentSessionId = MutableStateFlow<Long?>(null)
    val currentSessionId: StateFlow<Long?> = _currentSessionId.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<ChatMessageEntity>> = _currentSessionId
        .flatMapLatest { sessionId ->
            if (sessionId == null) flowOf(emptyList())
            else chatRepository.observeMessages(sessionId)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _inputText = MutableStateFlow("")
    val inputText: StateFlow<String> = _inputText.asStateFlow()

    private val _generationState = MutableStateFlow<GenerationUiState>(GenerationUiState.Idle)
    val generationState: StateFlow<GenerationUiState> = _generationState.asStateFlow()

    val speechState: StateFlow<SpeechRecognitionState> = voiceManager.speechState
    val ttsState: StateFlow<TtsState> = voiceManager.ttsState

    private val _handsFreeActive = MutableStateFlow(false)
    val handsFreeActive: StateFlow<Boolean> = _handsFreeActive.asStateFlow()

    private val _connectionStatus = MutableStateFlow<ConnectionStatusUi>(
        if (geminiRepository.isFirebaseInitialized()) {
            ConnectionStatusUi.Ready
        } else {
            ConnectionStatusUi.Disconnected("Firebase not initialized")
        }
    )
    val connectionStatus: StateFlow<ConnectionStatusUi> = _connectionStatus.asStateFlow()

    private var generationJob: Job? = null
    private var lastUserPrompt: String? = null

    init {
        settings
            .onEach { current ->
                voiceManager.setSpeechRate(current.speechSpeed)
            }
            .launchIn(viewModelScope)
    }

    fun updateInputText(text: String) {
        _inputText.value = text
    }

    fun startNewChat() {
        generationJob?.cancel()
        voiceManager.stopSpeaking()
        voiceManager.stopListening()
        _handsFreeActive.value = false
        _generationState.value = GenerationUiState.Idle
        _currentSessionId.value = null
        _inputText.value = ""
    }

    fun selectSession(sessionId: Long) {
        generationJob?.cancel()
        voiceManager.stopSpeaking()
        voiceManager.stopListening()
        _handsFreeActive.value = false
        _generationState.value = GenerationUiState.Idle
        _currentSessionId.value = sessionId
    }

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch {
            if (_currentSessionId.value == sessionId) {
                startNewChat()
            }
            chatRepository.deleteSession(sessionId)
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            startNewChat()
            chatRepository.clearAllHistory()
        }
    }

    fun sendMessage(rawText: String = _inputText.value) {
        val prompt = rawText.trim()
        if (prompt.isEmpty()) return

        lastUserPrompt = prompt
        _inputText.value = ""
        voiceManager.stopSpeaking()
        voiceManager.stopListening()
        generationJob?.cancel()

        generationJob = viewModelScope.launch {
            val currentSettings = settings.value
            val sessionId = _currentSessionId.value ?: run {
                val created = chatRepository.createSession(title = prompt)
                _currentSessionId.value = created
                created
            }

            val existingMessages = chatRepository.getSessionMessages(sessionId)
            if (existingMessages.isEmpty()) {
                chatRepository.updateSessionTitleIfNeeded(sessionId, prompt)
            }

            val detectedInputLanguage = LanguageDetector.detectLanguage(
                text = prompt,
                preferredLanguage = currentSettings.languagePreference
            )

            chatRepository.addMessage(
                sessionId = sessionId,
                role = "user",
                text = prompt,
                languageCode = detectedInputLanguage.code,
                isError = false
            )

            val placeholderId = chatRepository.addMessage(
                sessionId = sessionId,
                role = "model",
                text = "",
                languageCode = detectedInputLanguage.code,
                isError = false
            )

            _generationState.value = GenerationUiState.Loading(placeholderId)

            try {
                var finalReply = ""
                var replyLanguage = detectedInputLanguage
                var usedModel = currentSettings.selectedModelId

                geminiRepository.streamChatResponse(
                    historyMessages = existingMessages,
                    userMessage = prompt,
                    selectedModelId = currentSettings.selectedModelId,
                    languagePreference = currentSettings.languagePreference
                ).collect { event ->
                    when (event) {
                        is StreamChunkEvent.Delta -> {
                            _generationState.value = GenerationUiState.Streaming(
                                messageId = placeholderId,
                                liveText = event.accumulatedText
                            )
                        }
                        is StreamChunkEvent.Completed -> {
                            finalReply = event.fullText
                            replyLanguage = event.detectedLanguage
                            usedModel = event.modelUsed
                        }
                    }
                }

                chatRepository.updateMessage(
                    messageId = placeholderId,
                    text = finalReply,
                    languageCode = replyLanguage.code,
                    isError = false
                )
                _generationState.value = GenerationUiState.Idle
                _connectionStatus.value = ConnectionStatusUi.Connected(usedModel, null)

                val shouldSpeak = settings.value.voiceResponsesEnabled && !settings.value.isMuted
                if (shouldSpeak) {
                    voiceManager.speak(
                        text = finalReply,
                        language = replyLanguage,
                        messageId = placeholderId,
                        onFinished = {
                            if (_handsFreeActive.value) {
                                startVoiceInputInternal()
                            }
                        }
                    )
                } else if (_handsFreeActive.value) {
                    // Wait briefly or keep hands-free paused until user taps mic if voice output is muted
                    _handsFreeActive.value = false
                }
            } catch (e: CancellationException) {
                // If user cancelled or started a new message, remove empty placeholder if still blank
                val latest = chatRepository.getSessionMessages(sessionId)
                    .firstOrNull { it.id == placeholderId }
                if (latest != null && latest.text.isBlank()) {
                    chatRepository.deleteMessage(placeholderId)
                }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Gemini chat error", e)
                val friendlyError = geminiRepository.mapUserFriendlyError(e)
                chatRepository.updateMessage(
                    messageId = placeholderId,
                    text = friendlyError,
                    languageCode = AssistantLanguage.ENGLISH.code,
                    isError = true
                )
                _generationState.value = GenerationUiState.Error(friendlyError)
                _connectionStatus.value = ConnectionStatusUi.Disconnected(friendlyError)
                _handsFreeActive.value = false
            }
        }
    }

    fun retryLastPrompt(errorMessageId: Long) {
        val prompt = lastUserPrompt ?: return
        viewModelScope.launch {
            chatRepository.deleteMessage(errorMessageId)
            sendMessage(prompt)
        }
    }

    fun startVoiceInput() {
        startVoiceInputInternal()
    }

    private fun startVoiceInputInternal() {
        voiceManager.stopSpeaking()
        voiceManager.startListening(
            languagePreference = settings.value.languagePreference,
            onResult = { recognizedText ->
                sendMessage(recognizedText)
            },
            onError = { _ ->
                if (_handsFreeActive.value) {
                    _handsFreeActive.value = false
                }
            }
        )
    }

    fun stopVoiceInput() {
        voiceManager.stopListening()
        _handsFreeActive.value = false
    }

    fun toggleHandsFreeMode() {
        if (_handsFreeActive.value) {
            stopHandsFreeMode()
        } else {
            _handsFreeActive.value = true
            startVoiceInputInternal()
        }
    }

    fun stopHandsFreeMode() {
        _handsFreeActive.value = false
        voiceManager.stopListening()
        voiceManager.stopSpeaking()
    }

    fun onAppBackgrounded() {
        // Never keep microphone or hands-free mode active when app is closed/backgrounded
        if (_handsFreeActive.value || speechState.value is SpeechRecognitionState.Listening) {
            _handsFreeActive.value = false
            voiceManager.stopListening()
        }
        voiceManager.stopSpeaking()
    }

    fun replayMessage(message: ChatMessageEntity) {
        val lang = LanguageDetector.detectLanguage(
            text = message.text,
            preferredLanguage = AssistantLanguage.fromCode(message.detectedLanguageCode)
        )
        voiceManager.speak(
            text = message.text,
            language = lang,
            messageId = message.id
        )
    }

    fun stopSpeaking() {
        voiceManager.stopSpeaking()
    }

    fun toggleMute() {
        val newMuted = !settings.value.isMuted
        if (newMuted) {
            voiceManager.stopSpeaking()
        }
        viewModelScope.launch {
            settingsRepository.setMuted(newMuted)
        }
    }

    fun clearVoiceNotices() {
        voiceManager.clearTtsNotice()
        voiceManager.clearSpeechError()
    }

    fun testGeminiConnection() {
        viewModelScope.launch {
            _connectionStatus.value = ConnectionStatusUi.Checking
            when (val result = geminiRepository.testConnection(settings.value.selectedModelId)) {
                is ConnectionCheckResult.Connected -> {
                    _connectionStatus.value = ConnectionStatusUi.Connected(
                        modelId = result.modelId,
                        latencyMs = result.latencyMs
                    )
                }
                is ConnectionCheckResult.Disconnected -> {
                    _connectionStatus.value = ConnectionStatusUi.Disconnected(result.reason)
                }
            }
        }
    }

    fun updateSelectedModel(modelId: String) {
        viewModelScope.launch { settingsRepository.setSelectedModelId(modelId) }
    }

    fun updateVoiceResponsesEnabled(enabled: Boolean) {
        if (!enabled) voiceManager.stopSpeaking()
        viewModelScope.launch { settingsRepository.setVoiceResponsesEnabled(enabled) }
    }

    fun updateSpeechSpeed(speed: Float) {
        viewModelScope.launch { settingsRepository.setSpeechSpeed(speed) }
    }

    fun updateLanguagePreference(language: AssistantLanguage) {
        viewModelScope.launch { settingsRepository.setLanguagePreference(language) }
    }

    fun updateThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    }

    override fun onCleared() {
        super.onCleared()
        voiceManager.release()
    }
}
