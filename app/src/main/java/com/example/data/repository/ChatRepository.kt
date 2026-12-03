package com.example.data.repository

import com.example.data.local.ChatDao
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.ChatSessionWithPreview
import kotlinx.coroutines.flow.Flow

class ChatRepository(private val chatDao: ChatDao) {

    fun observeSessions(): Flow<List<ChatSessionWithPreview>> =
        chatDao.observeSessionsWithPreview()

    fun observeMessages(sessionId: Long): Flow<List<ChatMessageEntity>> =
        chatDao.observeMessages(sessionId)

    suspend fun getSessionMessages(sessionId: Long): List<ChatMessageEntity> =
        chatDao.getMessagesOnce(sessionId)

    suspend fun createSession(title: String = "New Conversation"): Long {
        val now = System.currentTimeMillis()
        return chatDao.insertSession(
            ChatSessionEntity(
                title = title.take(60).ifBlank { "New Conversation" },
                createdAt = now,
                updatedAt = now
            )
        )
    }

    suspend fun addMessage(
        sessionId: Long,
        role: String,
        text: String,
        languageCode: String = "en",
        isError: Boolean = false
    ): Long {
        val now = System.currentTimeMillis()
        val messageId = chatDao.insertMessage(
            ChatMessageEntity(
                sessionId = sessionId,
                role = role,
                text = text,
                detectedLanguageCode = languageCode,
                timestamp = now,
                isError = isError
            )
        )
        chatDao.touchSession(sessionId, now)
        return messageId
    }

    suspend fun updateSessionTitleIfNeeded(sessionId: Long, firstPrompt: String) {
        val cleanTitle = firstPrompt.trim().replace("\n", " ").take(48)
        if (cleanTitle.isNotEmpty()) {
            chatDao.updateSessionTitleAndTime(
                sessionId = sessionId,
                title = cleanTitle,
                updatedAt = System.currentTimeMillis()
            )
        }
    }

    suspend fun updateMessage(
        messageId: Long,
        text: String,
        languageCode: String,
        isError: Boolean = false
    ) {
        chatDao.updateMessage(messageId, text, languageCode, isError)
    }

    suspend fun deleteMessage(messageId: Long) {
        chatDao.deleteMessageById(messageId)
    }

    suspend fun deleteSession(sessionId: Long) {
        chatDao.deleteSessionById(sessionId)
    }

    suspend fun clearAllHistory() {
        chatDao.deleteAllSessions()
    }
}
