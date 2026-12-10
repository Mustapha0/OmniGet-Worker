package com.localmind.data

import java.util.UUID

data class LocalModel(
    val name: String,
    val path: String,
    val sizeBytes: Long,
)

enum class Role(val key: String) {
    SYSTEM("system"), USER("user"), ASSISTANT("assistant");

    companion object {
        fun fromKey(key: String): Role = entries.firstOrNull { it.key == key } ?: USER
    }
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: Role,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
)

data class Conversation(
    val id: String,
    val title: String,
    val messages: List<ChatMessage>,
    val createdAt: Long,
    val updatedAt: Long,
    val modelName: String?,
)

data class InferenceSettings(
    val contextSize: Int,
    val threads: Int,
    val temperature: Float,
    val topP: Float,
    val minP: Float,
    val repeatPenalty: Float,
    val maxTokens: Int,
    val systemPrompt: String,
)
