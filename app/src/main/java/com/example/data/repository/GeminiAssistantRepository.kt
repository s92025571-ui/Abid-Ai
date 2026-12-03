package com.example.data.repository

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.ai.LanguageDetector
import com.example.data.local.ChatMessageEntity
import com.example.model.AssistantLanguage
import com.example.model.GeminiModelOption
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout

private const val TAG = "GeminiAssistantRepo"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

sealed interface StreamChunkEvent {
    data class Delta(val accumulatedText: String, val modelUsed: String) : StreamChunkEvent
    data class Completed(
        val fullText: String,
        val detectedLanguage: AssistantLanguage,
        val modelUsed: String
    ) : StreamChunkEvent
}

sealed interface ConnectionCheckResult {
    data class Connected(val modelId: String, val latencyMs: Long) : ConnectionCheckResult
    data class Disconnected(val reason: String) : ConnectionCheckResult
}

class GeminiAssistantRepository(private val appContext: Context) {

    // Default lazy models evaluated only upon inference
    private val defaultPrimaryModel by lazy {
        buildModel(
            modelId = GeminiModelOption.HYDROGEN.modelId,
            systemInstructionText = buildSystemInstruction(AssistantLanguage.AUTO_DETECT)
        )
    }

    private val defaultFallbackModel by lazy {
        buildModel(
            modelId = GeminiModelOption.FLASH_LITE.modelId,
            systemInstructionText = buildSystemInstruction(AssistantLanguage.AUTO_DETECT)
        )
    }

    private fun thinkingLevelFor(modelId: String): ThinkingLevel = when (modelId) {
        GeminiModelOption.FLASH_LITE.modelId -> ThinkingLevel.MINIMAL
        // gemini-4-hydrogen, gemini-3.8-flash, gemini-4-argon reject MINIMAL with HTTP 400
        else -> ThinkingLevel.LOW
    }

    private fun buildModel(
        modelId: String,
        systemInstructionText: String
    ): GenerativeModel {
        val level = thinkingLevelFor(modelId)
        return Firebase.ai.generativeModel(
            modelName = modelId,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = content {
                text(systemInstructionText)
            }
        )
    }

    private fun buildSystemInstruction(languagePreference: AssistantLanguage): String {
        val languageDirective = when (languagePreference) {
            AssistantLanguage.AUTO_DETECT ->
                "LANGUAGE RULE (CRITICAL): Automatically detect the user's language and script from their latest message and reply in the EXACT SAME language and script:\n" +
                    "- If the user writes/speaks in English, reply in natural English.\n" +
                    "- If the user writes/speaks in Urdu script (اردو), reply in natural Urdu script (اردو).\n" +
                    "- If the user writes in Roman Urdu (Urdu words written with English/Latin letters like 'kya haal hai', 'mujhe madad chahiye'), reply strictly in natural Roman Urdu using Latin letters (do NOT switch to Urdu script).\n" +
                    "- If the user writes/speaks in Punjabi (Gurmukhi, Shahmukhi, or Roman Punjabi), reply in natural Punjabi matching their script."
            AssistantLanguage.ENGLISH ->
                "LANGUAGE RULE: The user prefers English. Understand inputs in English, Urdu, Roman Urdu, or Punjabi, and respond clearly in English unless they explicitly ask for another language."
            AssistantLanguage.URDU ->
                "LANGUAGE RULE: The user prefers Urdu script (اردو). Understand inputs in any supported language and respond in natural, polite Urdu script (اردو)."
            AssistantLanguage.ROMAN_URDU ->
                "LANGUAGE RULE: The user prefers Roman Urdu. Understand inputs in any supported language and respond strictly in natural Roman Urdu using the Latin alphabet (e.g., 'Main aap ki kya madad kar sakta hoon?'). Do not use Urdu Arabic script."
            AssistantLanguage.PUNJABI ->
                "LANGUAGE RULE: The user prefers Punjabi. Understand inputs in any supported language and respond in natural, warm Punjabi (matching the user's script if they wrote in Gurmukhi or Shahmukhi, or natural Punjabi/Shahmukhi)."
        }

        return """
            You are ABID AI, a calm, intelligent, helpful personal AI assistant on Android inspired by Google Assistant.
            Keep answers clear, well-structured, conversational, and directly helpful without unnecessary filler.
            Format responses cleanly for mobile reading and natural voice readback when concise.
            $languageDirective
        """.trimIndent()
    }

    fun isNetworkAvailable(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun isFirebaseInitialized(): Boolean = FirebaseApp.getApps(appContext).isNotEmpty()

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    fun streamChatResponse(
        historyMessages: List<ChatMessageEntity>,
        userMessage: String,
        selectedModelId: String,
        languagePreference: AssistantLanguage
    ): Flow<StreamChunkEvent> = flow {
        if (!isNetworkAvailable()) {
            throw IllegalStateException("No internet connection. Please check Wi-Fi or mobile data and try again.")
        }

        val systemText = buildSystemInstruction(languagePreference)
        val useDefaults = selectedModelId == GeminiModelOption.HYDROGEN.modelId &&
            languagePreference == AssistantLanguage.AUTO_DETECT

        val primaryModel = if (useDefaults) {
            defaultPrimaryModel
        } else {
            buildModel(selectedModelId, systemText)
        }

        val fallbackModel = if (useDefaults) {
            defaultFallbackModel
        } else {
            buildModel(GeminiModelOption.FLASH_LITE.modelId, systemText)
        }

        val chatHistory: List<Content> = historyMessages
            .filter { !it.isError && it.text.isNotBlank() }
            .takeLast(24)
            .map { msg ->
                val role = if (msg.role == "user") "user" else "model"
                content(role) { text(msg.text) }
            }

        suspend fun streamFromModel(model: GenerativeModel, modelId: String): String {
            val chat = model.startChat(history = chatHistory)
            val accumulated = StringBuilder()
            chat.sendMessageStream(userMessage).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    emit(StreamChunkEvent.Delta(accumulated.toString(), modelId))
                }
            }
            return accumulated.toString()
        }

        var usedModelId = selectedModelId
        val finalText: String = try {
            withTimeout(PRIMARY_TIMEOUT_MS) {
                streamFromModel(primaryModel, selectedModelId)
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model $selectedModelId timed out; falling back to flash-lite", e)
            usedModelId = GeminiModelOption.FLASH_LITE.modelId
            withTimeout(FALLBACK_TIMEOUT_MS) {
                streamFromModel(fallbackModel, usedModelId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e) || selectedModelId == GeminiModelOption.FLASH_LITE.modelId) {
                throw e
            }
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model $selectedModelId hit transient failure; falling back to flash-lite", e)
            usedModelId = GeminiModelOption.FLASH_LITE.modelId
            withTimeout(FALLBACK_TIMEOUT_MS) {
                streamFromModel(fallbackModel, usedModelId)
            }
        }

        if (finalText.isBlank()) {
            throw IllegalStateException("Gemini returned an empty response. Please try again.")
        }

        val detected = LanguageDetector.detectLanguage(finalText, languagePreference)
        emit(StreamChunkEvent.Completed(finalText, detected, usedModelId))
    }

    suspend fun testConnection(selectedModelId: String): ConnectionCheckResult {
        if (!isNetworkAvailable()) {
            return ConnectionCheckResult.Disconnected("No internet connection detected.")
        }
        if (!isFirebaseInitialized()) {
            return ConnectionCheckResult.Disconnected("FirebaseApp is not initialized.")
        }
        val startTime = System.currentTimeMillis()
        return try {
            val model = buildModel(
                modelId = selectedModelId,
                systemInstructionText = "Reply briefly with 'Connected'."
            )
            val responseText = withTimeout(PRIMARY_TIMEOUT_MS) {
                val buffer = StringBuilder()
                model.generateContentStream("Ping").collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            if (responseText.isNotBlank()) {
                ConnectionCheckResult.Connected(
                    modelId = selectedModelId,
                    latencyMs = System.currentTimeMillis() - startTime
                )
            } else {
                ConnectionCheckResult.Disconnected("Received an empty response from Gemini.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Connection test failed", e)
            ConnectionCheckResult.Disconnected(mapUserFriendlyError(e))
        }
    }

    fun mapUserFriendlyError(throwable: Throwable): String {
        val raw = throwable.message.orEmpty()
        val lower = raw.lowercase()
        return when {
            throwable is TimeoutCancellationException || throwable is RequestTimeoutException ->
                "Request timed out while waiting for Gemini. Please check your connection and try again."
            throwable is QuotaExceededException || "429" in lower || "quota" in lower || "resource_exhausted" in lower ->
                "Gemini API quota or rate limit reached. Wait a moment or switch to Gemini 3.5 Flash-Lite in Settings."
            "app check" in lower || "403" in lower ->
                "Firebase App Check attestation failed (HTTP 403). Ensure Firebase AI Logic & App Check are provisioned for this app."
            "billing" in lower || "blaze" in lower ->
                "This model requires a Firebase Blaze billing plan. Switch to Gemini 4 Hydrogen or Gemini 3.5 Flash-Lite in Settings."
            "network" in lower || "internet" in lower || "unable to resolve host" in lower || "unknownhost" in lower ->
                "Network unavailable. Please verify your internet connection."
            else -> throwable.localizedMessage ?: "Failed to get a response from Gemini."
        }
    }
}
