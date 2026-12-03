package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
    @Query(
        """
        SELECT 
            s.id AS id,
            s.title AS title,
            s.createdAt AS createdAt,
            s.updatedAt AS updatedAt,
            (SELECT COUNT(*) FROM chat_messages m WHERE m.sessionId = s.id) AS messageCount,
            (SELECT m.text FROM chat_messages m WHERE m.sessionId = s.id ORDER BY m.timestamp DESC, m.id DESC LIMIT 1) AS lastMessage
        FROM chat_sessions s
        ORDER BY s.updatedAt DESC
        """
    )
    fun observeSessionsWithPreview(): Flow<List<ChatSessionWithPreview>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC, id ASC")
    fun observeMessages(sessionId: Long): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC, id ASC")
    suspend fun getMessagesOnce(sessionId: Long): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: ChatSessionEntity): Long

    @Query("UPDATE chat_sessions SET title = :title, updatedAt = :updatedAt WHERE id = :sessionId")
    suspend fun updateSessionTitleAndTime(sessionId: Long, title: String, updatedAt: Long)

    @Query("UPDATE chat_sessions SET updatedAt = :updatedAt WHERE id = :sessionId")
    suspend fun touchSession(sessionId: Long, updatedAt: Long)

    @Query("DELETE FROM chat_sessions WHERE id = :sessionId")
    suspend fun deleteSessionById(sessionId: Long)

    @Query("DELETE FROM chat_sessions")
    suspend fun deleteAllSessions()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("UPDATE chat_messages SET text = :text, detectedLanguageCode = :languageCode, isError = :isError WHERE id = :messageId")
    suspend fun updateMessage(
        messageId: Long,
        text: String,
        languageCode: String,
        isError: Boolean
    )

    @Query("DELETE FROM chat_messages WHERE id = :messageId")
    suspend fun deleteMessageById(messageId: Long)
}
