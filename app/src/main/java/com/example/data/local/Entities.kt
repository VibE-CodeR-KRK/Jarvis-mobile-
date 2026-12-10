package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val modelId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val isPinned: Boolean = false,
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversationId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("conversationId")],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val role: String, // "USER", "ASSISTANT", "SYSTEM"
    val content: String,
    val modelName: String,
    val backendName: String,
    val tokensPerSec: Float,
    val ttftMs: Int,
    val tokenCount: Int,
    val createdAt: Long,
    val isSimulatedRuntime: Boolean = false,
)

@Fts4(contentEntity = MessageEntity::class)
@Entity(tableName = "messages_fts")
data class MessageFtsEntity(
    val content: String,
)

@Entity(tableName = "memory_facts")
data class MemoryFactEntity(
    @PrimaryKey val id: String,
    val category: String, // "PREFERENCE", "CONTEXT", "FACT", "WORKFLOW"
    val keyLabel: String,
    val content: String,
    val sourceConversationId: String?,
    val createdAt: Long,
    val isPinned: Boolean = false,
)

@Fts4(contentEntity = MemoryFactEntity::class)
@Entity(tableName = "memory_facts_fts")
data class MemoryFactFtsEntity(
    val keyLabel: String,
    val content: String,
)

@Entity(tableName = "preferences")
data class PreferenceEntity(
    @PrimaryKey val key: String,
    val value: String,
)

@Entity(tableName = "installed_models")
data class InstalledModelEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val family: String,
    val parameterCount: String,
    val quantization: String,
    val format: String,
    val compatibleBackend: String,
    val fileSizeGb: Float,
    val estimatedRamGb: Float,
    val contextWindow: Int,
    val downloadUrl: String,
    val localFilePath: String?,
    val partialFilePath: String?,
    val expectedSha256: String,
    val verifiedSha256: String?,
    val expectedBytes: Long,
    val downloadedBytes: Long,
    val downloadState: String,
    val errorMessage: String?,
    val notes: String,
    val updatedAt: Long,
)

@Entity(tableName = "agent_audits")
data class AgentAuditEntity(
    @PrimaryKey val id: String,
    val title: String,
    val targetApp: String,
    val description: String,
    val stepsSummary: String,
    val status: String,
    val sensitivity: String,
    val confirmationPrompt: String?,
    val durationMs: Int?,
    val createdAt: Long,
)
