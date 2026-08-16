package com.termux.plenum.data.repository

import com.termux.plenum.data.EmbeddingIndexer
import com.termux.plenum.data.local.ChatDao
import com.termux.plenum.data.local.ChatEntity
import com.termux.plenum.data.local.EmbeddingEntity
import com.termux.plenum.data.local.MessageEntity
import com.termux.plenum.model.AttachmentMeta
import com.termux.plenum.model.ChatMessage
import com.termux.plenum.model.ChatConversation
import com.termux.plenum.model.MessageStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ConversationRepository(
    private val chatDao: ChatDao
) {
    // ── Embeddings cache ──────────────────────────────────────
    // getEmbeddingsByModel is hit on every search_conversations tool call (an LLM tool the model
    // can invoke repeatedly within one turn) — without caching, that's a full BLOB fetch +
    // FloatArray parse of the entire embeddings table on every call. EmbeddingCacheWorker writes
    // through its own separate ChatDao/ChatDatabase instance, so a live-count check (rather than
    // hooking every write site) is what catches staleness from that path too.
    private val embeddingCacheLock = Any()
    private var cachedEmbeddingModelId: String? = null
    private var cachedEmbeddingCount: Int = -1
    private var cachedEmbeddingParsed: List<Pair<EmbeddingEntity, FloatArray>>? = null

    private fun invalidateEmbeddingCache() {
        synchronized(embeddingCacheLock) {
            cachedEmbeddingCount = -1
            cachedEmbeddingParsed = null
        }
    }

    // ── Conversations ─────────────────────────────────────────

    fun getAllConversations(): Flow<List<ChatConversation>> =
        chatDao.getAllConversations().map { entities ->
            entities.map { ChatConversation(id = it.id, title = it.title, systemPromptId = it.systemPromptId, modelId = it.modelId) }
        }

    suspend fun getConversation(id: String): ChatEntity? =
        chatDao.getConversation(id)

    suspend fun createConversation(title: String, systemPromptId: String? = null, modelId: String? = null): String {
        val id = java.util.UUID.randomUUID().toString()
        chatDao.upsertConversation(ChatEntity(id = id, title = title, systemPromptId = systemPromptId, modelId = modelId))
        return id
    }

    suspend fun upsertConversation(entity: ChatEntity) = chatDao.upsertConversation(entity)

    suspend fun deleteConversation(id: String) {
        val messages = chatDao.getMessagesForConversation(id).first()
        deleteAttachmentFilesFromEntities(messages)
        chatDao.deleteEmbeddingsByConversation(id)
        chatDao.deleteMessagesByConversation(id)
        chatDao.deleteConversation(id)
    }

    // ── Messages ──────────────────────────────────────────────

    fun getMessagesForConversation(conversationId: String): Flow<List<MessageEntity>> =
        chatDao.getMessagesForConversation(conversationId)

    suspend fun getMessagesForConversationSnapshot(conversationId: String): List<MessageEntity> =
        chatDao.getMessagesForConversation(conversationId).first()

    suspend fun upsertMessage(entity: MessageEntity) = chatDao.upsertMessage(entity)

    suspend fun deleteMessagesByIds(ids: List<String>) = chatDao.deleteMessagesByIds(ids)

    suspend fun getMessagesByIds(ids: List<String>): List<MessageEntity> =
        chatDao.getMessagesByIds(ids)

    // ── Branch Selection ──────────────────────────────────────

    suspend fun saveBranchSelections(conversationId: String, selections: Map<String?, String>) {
        val conversation = chatDao.getConversation(conversationId) ?: return
        val stringKeyMap = selections.mapKeys { it.key ?: "null" }
        val json = Json.encodeToString(stringKeyMap)
        if (conversation.selectedBranchesJson != json) {
            chatDao.upsertConversation(conversation.copy(selectedBranchesJson = json, lastUpdated = System.currentTimeMillis()))
        }
    }

    suspend fun restoreBranchSelections(conversationId: String): Map<String?, String> {
        val conversation = chatDao.getConversation(conversationId) ?: return emptyMap()
        val raw = conversation.selectedBranchesJson ?: return emptyMap()
        return try {
            val map = Json.decodeFromString<Map<String, String>>(raw)
            map.mapKeys { if (it.key == "null") null else it.key }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    // ── Stuck Message Fixer ───────────────────────────────────

    suspend fun fixStuckMessages(conversationId: String) {
        val stuckMessages = chatDao.getMessagesForConversation(conversationId).first()
            .filter {
                it.status == MessageStatus.SENDING ||
                it.status == MessageStatus.THINKING ||
                it.status == MessageStatus.TOOL_CALLING ||
                it.status == MessageStatus.TRANSCRIBING
            }
        stuckMessages.forEach { msg ->
            chatDao.upsertMessage(msg.copy(status = MessageStatus.STOPPED))
        }
    }

    // ── Embeddings ────────────────────────────────────────────

    suspend fun deleteEmbeddingsByConversation(conversationId: String) {
        chatDao.deleteEmbeddingsByConversation(conversationId)
        invalidateEmbeddingCache()
    }

    suspend fun deleteOrphanedEmbeddings() {
        chatDao.deleteOrphanedEmbeddings()
        invalidateEmbeddingCache()
    }

    suspend fun deleteEmbeddingsByModel(modelId: String) {
        chatDao.deleteEmbeddingsByModel(modelId)
        invalidateEmbeddingCache()
    }

    suspend fun getEmbeddedMessageIdsByModel(modelId: String): List<String> =
        chatDao.getEmbeddedMessageIdsByModel(modelId)

    suspend fun upsertEmbedding(entity: EmbeddingEntity) {
        chatDao.upsertEmbedding(entity)
        invalidateEmbeddingCache()
    }

    suspend fun deleteAllConversations() {
        chatDao.deleteAllConversations()
        invalidateEmbeddingCache()
    }

    suspend fun findExistingMessageIds(ids: List<String>): List<String> =
        chatDao.findExistingMessageIds(ids)

    suspend fun getEmbeddingsByModel(modelId: String): List<EmbeddingEntity> =
        chatDao.getEmbeddingsByModel(modelId)

    /**
     * Like [getEmbeddingsByModel], but with the BLOB->FloatArray parse cached in memory and
     * reused across calls as long as the live row count for [modelId] hasn't changed. Meant for
     * hot paths like semantic search that can be invoked repeatedly (e.g. an LLM tool call)
     * within a short span — avoids re-deserializing the whole embeddings table every time.
     */
    suspend fun getEmbeddingsByModelParsed(modelId: String): List<Pair<EmbeddingEntity, FloatArray>> {
        val liveCount = chatDao.getEmbeddingCountByModel(modelId)
        synchronized(embeddingCacheLock) {
            val cached = cachedEmbeddingParsed
            if (cached != null && cachedEmbeddingModelId == modelId && cachedEmbeddingCount == liveCount) {
                return cached
            }
        }
        val fresh = chatDao.getEmbeddingsByModel(modelId)
        val parsed = fresh.map { it to EmbeddingIndexer.bytesToFloats(it.embedding) }
        synchronized(embeddingCacheLock) {
            cachedEmbeddingModelId = modelId
            cachedEmbeddingCount = liveCount
            cachedEmbeddingParsed = parsed
        }
        return parsed
    }

    suspend fun deleteEmbedding(messageId: String) {
        chatDao.deleteEmbedding(messageId)
        invalidateEmbeddingCache()
    }

    suspend fun getEmbeddingCountByModel(modelId: String): Int =
        chatDao.getEmbeddingCountByModel(modelId)

    suspend fun getIndexableMessageCount(): Int =
        chatDao.getIndexableMessageCount()

    // ── Search ────────────────────────────────────────────────

    suspend fun searchMessages(query: String, limit: Int = 10): List<MessageEntity> =
        chatDao.searchMessages(query, limit)

    suspend fun getAllConversationsList(): List<ChatEntity> =
        chatDao.getAllConversationsList()

    suspend fun getAllMessagesList(): List<MessageEntity> =
        chatDao.getAllMessagesList()

    suspend fun getAllMessagesForIndexing(): List<MessageEntity> =
        chatDao.getAllMessagesForIndexing()

    /** Deletes all on-disk attachment files referenced by [messages]. Safe to call with
     *  an empty list. Errors per-file are swallowed so one bad path never aborts a delete. */
    suspend fun deleteMessageFiles(messages: List<MessageEntity>) = deleteAttachmentFilesFromEntities(messages)

    /** Overload for the in-memory [ChatMessage] form used by the VM's cascade-delete path. */
    fun deleteMessageFiles(messages: List<ChatMessage>) {
        for (msg in messages) {
            for (imagePath in msg.images) {
                runCatching { java.io.File(imagePath).delete() }
            }
            msg.attachmentMeta?.items?.forEach { item ->
                val uri = item.originalUri ?: return@forEach
                if ((item.type == "video" || item.type == "image" || item.type == "file") &&
                    uri.startsWith("file://")
                ) {
                    runCatching { java.io.File(uri.removePrefix("file://")).delete() }
                }
            }
        }
    }

    private fun deleteAttachmentFilesFromEntities(messages: List<MessageEntity>) {
        for (msg in messages) {
            for (imagePath in msg.images) {
                runCatching { java.io.File(imagePath).delete() }
            }
            if (msg.attachmentMeta != null) {
                runCatching {
                    val meta = Json.decodeFromString<AttachmentMeta>(msg.attachmentMeta)
                    for (item in meta.items) {
                        val uri = item.originalUri ?: continue
                        if ((item.type == "video" || item.type == "image" || item.type == "file") &&
                            uri.startsWith("file://")
                        ) {
                            runCatching { java.io.File(uri.removePrefix("file://")).delete() }
                        }
                    }
                }
            }
        }
    }
}
