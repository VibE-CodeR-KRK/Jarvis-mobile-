package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations ORDER BY isPinned DESC, updatedAt DESC")
    fun observeConversations(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    fun observeMessagesForConversation(conversationId: String): Flow<List<MessageEntity>>

    @Query(
        """
        SELECT messages.* FROM messages
        JOIN messages_fts ON messages.rowid = messages_fts.rowid
        WHERE messages_fts MATCH :ftsQuery
        ORDER BY messages.createdAt DESC LIMIT 50
        """
    )
    fun searchMessagesFts(ftsQuery: String): Flow<List<MessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(conversation: ConversationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity)

    @Query("UPDATE conversations SET updatedAt = :updatedAt WHERE id = :conversationId")
    suspend fun touchConversation(conversationId: String, updatedAt: Long)

    @Query("DELETE FROM conversations WHERE id = :conversationId")
    suspend fun deleteConversationById(conversationId: String)

    @Query("DELETE FROM conversations")
    suspend fun deleteAllConversations()

    @Query("SELECT COUNT(*) FROM conversations")
    suspend fun countConversations(): Int
}

@Dao
interface MemoryFactDao {
    @Query("SELECT * FROM memory_facts ORDER BY isPinned DESC, createdAt DESC")
    fun observeAllMemories(): Flow<List<MemoryFactEntity>>

    @Query(
        """
        SELECT memory_facts.* FROM memory_facts
        JOIN memory_facts_fts ON memory_facts.rowid = memory_facts_fts.rowid
        WHERE memory_facts_fts MATCH :ftsQuery
        ORDER BY memory_facts.isPinned DESC, memory_facts.createdAt DESC
        LIMIT :limit
        """
    )
    fun searchMemoriesFts(ftsQuery: String, limit: Int = 50): Flow<List<MemoryFactEntity>>

    @Query(
        """
        SELECT memory_facts.* FROM memory_facts
        JOIN memory_facts_fts ON memory_facts.rowid = memory_facts_fts.rowid
        WHERE memory_facts_fts MATCH :ftsQuery
        ORDER BY memory_facts.isPinned DESC, memory_facts.createdAt DESC
        LIMIT :limit
        """
    )
    suspend fun queryRelevantMemoriesFts(ftsQuery: String, limit: Int = 5): List<MemoryFactEntity>

    @Query("SELECT * FROM memory_facts WHERE isPinned = 1 ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getPinnedMemories(limit: Int = 5): List<MemoryFactEntity>

    @Query("SELECT * FROM memory_facts ORDER BY isPinned DESC, createdAt DESC LIMIT :limit")
    suspend fun getRecentMemories(limit: Int = 20): List<MemoryFactEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemory(memory: MemoryFactEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(memories: List<MemoryFactEntity>)

    @Query("UPDATE memory_facts SET isPinned = :isPinned WHERE id = :id")
    suspend fun setPinned(id: String, isPinned: Boolean)

    @Query("DELETE FROM memory_facts WHERE id = :id")
    suspend fun deleteMemoryById(id: String)

    @Query("DELETE FROM memory_facts")
    suspend fun deleteAllMemories()

    @Query("SELECT COUNT(*) FROM memory_facts")
    suspend fun countMemories(): Int
}

@Dao
interface PreferenceDao {
    @Query("SELECT * FROM preferences")
    fun observePreferences(): Flow<List<PreferenceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPreference(preference: PreferenceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(preferences: List<PreferenceEntity>)

    @Query("SELECT COUNT(*) FROM preferences")
    suspend fun countPreferences(): Int
}

@Dao
interface InstalledModelDao {
    @Query("SELECT * FROM installed_models ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<InstalledModelEntity>>

    @Query("SELECT * FROM installed_models WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): InstalledModelEntity?

    @Query("SELECT * FROM installed_models")
    suspend fun getAllSnapshot(): List<InstalledModelEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(model: InstalledModelEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(models: List<InstalledModelEntity>)

    @Query(
        """
        UPDATE installed_models
        SET downloadedBytes = :downloadedBytes,
            expectedBytes = :expectedBytes,
            downloadState = :state,
            partialFilePath = :partialPath,
            errorMessage = :errorMessage,
            updatedAt = :updatedAt
        WHERE id = :id
        """
    )
    suspend fun updateDownloadProgress(
        id: String,
        downloadedBytes: Long,
        expectedBytes: Long,
        state: String,
        partialPath: String?,
        errorMessage: String?,
        updatedAt: Long,
    )

    @Query(
        """
        UPDATE installed_models
        SET localFilePath = :localFilePath,
            partialFilePath = NULL,
            verifiedSha256 = :verifiedSha256,
            downloadedBytes = :totalBytes,
            expectedBytes = :totalBytes,
            downloadState = :state,
            errorMessage = NULL,
            updatedAt = :updatedAt
        WHERE id = :id
        """
    )
    suspend fun markInstalled(
        id: String,
        localFilePath: String,
        verifiedSha256: String,
        totalBytes: Long,
        state: String,
        updatedAt: Long,
    )

    @Query("DELETE FROM installed_models WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT COUNT(*) FROM installed_models")
    suspend fun count(): Int
}

@Dao
interface AgentAuditDao {
    @Query("SELECT * FROM agent_audits ORDER BY createdAt DESC LIMIT 100")
    fun observeAll(): Flow<List<AgentAuditEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(audit: AgentAuditEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(audits: List<AgentAuditEntity>)

    @Query("UPDATE agent_audits SET status = :status, durationMs = :durationMs, confirmationPrompt = NULL WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, durationMs: Int?)

    @Query("DELETE FROM agent_audits")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM agent_audits")
    suspend fun count(): Int
}

@Dao
interface AttachmentDao {
    @Query("SELECT * FROM attachments WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    fun observeAttachmentsForConversation(conversationId: String): Flow<List<AttachmentEntity>>

    @Query("SELECT * FROM attachments WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    suspend fun getAttachmentsForConversation(conversationId: String): List<AttachmentEntity>

    @Query("SELECT * FROM attachments WHERE id = :id LIMIT 1")
    suspend fun getAttachmentById(id: String): AttachmentEntity?

    @Query("SELECT localFilePath FROM attachments")
    suspend fun getAllAttachmentFilePaths(): List<String>

    @Query("SELECT localFilePath FROM attachments WHERE conversationId = :conversationId")
    suspend fun getAttachmentFilePathsForConversation(conversationId: String): List<String>

    @Query(
        """
        SELECT document_chunks.* FROM document_chunks
        JOIN document_chunks_fts ON document_chunks.rowid = document_chunks_fts.rowid
        WHERE document_chunks.conversationId = :conversationId
          AND document_chunks_fts MATCH :ftsQuery
        ORDER BY document_chunks.chunkIndex ASC
        LIMIT :limit
        """
    )
    suspend fun searchChunksFts(
        conversationId: String,
        ftsQuery: String,
        limit: Int = 6,
    ): List<DocumentChunkEntity>

    @Query(
        """
        SELECT * FROM document_chunks
        WHERE conversationId = :conversationId
        ORDER BY attachmentId ASC, chunkIndex ASC
        LIMIT :limit
        """
    )
    suspend fun getChunksForConversation(conversationId: String, limit: Int = 60): List<DocumentChunkEntity>

    @Query("SELECT * FROM document_chunks WHERE attachmentId = :attachmentId ORDER BY chunkIndex ASC LIMIT :limit")
    suspend fun getChunksForAttachment(attachmentId: String, limit: Int = 60): List<DocumentChunkEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAttachment(attachment: AttachmentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChunks(chunks: List<DocumentChunkEntity>)

    @Query("DELETE FROM attachments WHERE id = :id")
    suspend fun deleteAttachmentById(id: String)

    @Query("DELETE FROM attachments WHERE conversationId = :conversationId")
    suspend fun deleteAttachmentsForConversation(conversationId: String)

    @Query("DELETE FROM attachments")
    suspend fun deleteAllAttachments()
}
