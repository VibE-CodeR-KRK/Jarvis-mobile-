package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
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
    val isSimulatedRuntime: Boolean = true,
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

@Entity(tableName = "preferences")
data class PreferenceEntity(
    @PrimaryKey val key: String,
    val value: String,
)
