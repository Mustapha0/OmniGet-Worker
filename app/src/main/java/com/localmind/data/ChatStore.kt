package com.localmind.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Conversations are stored as one JSON file each in app-private storage. */
class ChatStore(context: Context) {
    private val dir = File(context.filesDir, "conversations").apply { mkdirs() }

    suspend fun loadAll(): List<Conversation> = withContext(Dispatchers.IO) {
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.mapNotNull { file -> runCatching { parse(JSONObject(file.readText())) }.getOrNull() }
            ?.sortedByDescending { it.updatedAt }
            ?: emptyList()
    }

    suspend fun save(conversation: Conversation) = withContext(Dispatchers.IO) {
        val tmp = File(dir, "${conversation.id}.json.tmp")
        tmp.writeText(conversation.toJson().toString())
        tmp.renameTo(File(dir, "${conversation.id}.json"))
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        File(dir, "$id.json").delete()
    }

    private fun Conversation.toJson() = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("modelName", modelName ?: JSONObject.NULL)
        put("messages", JSONArray().apply {
            messages.forEach { m ->
                put(JSONObject().apply {
                    put("id", m.id)
                    put("role", m.role.key)
                    put("content", m.content)
                    put("timestamp", m.timestamp)
                })
            }
        })
    }

    private fun parse(json: JSONObject): Conversation {
        val arr = json.getJSONArray("messages")
        val messages = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            ChatMessage(
                id = o.getString("id"),
                role = Role.fromKey(o.getString("role")),
                content = o.getString("content"),
                timestamp = o.getLong("timestamp"),
            )
        }
        return Conversation(
            id = json.getString("id"),
            title = json.getString("title"),
            messages = messages,
            createdAt = json.getLong("createdAt"),
            updatedAt = json.getLong("updatedAt"),
            modelName = if (json.isNull("modelName")) null else json.getString("modelName"),
        )
    }
}
