package com.termux.plenum.agent

import com.termux.plenum.data.local.ChatDao
import com.termux.plenum.data.local.ChatEntity
import com.termux.plenum.data.local.MessageEntity
import com.termux.plenum.model.MessageStatus
import com.termux.plenum.model.Participant
import java.util.UUID

class SubAgentOrchestrator(
    private val chatDao: ChatDao,
    private val subAgent: SubAgent,
) {
    suspend fun execute(framework: String, prompt: String): String {
        val convId = UUID.randomUUID().toString()
        val userMsgId = UUID.randomUUID().toString()
        val modelMsgId = UUID.randomUUID().toString()
        val runId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()

        chatDao.upsertConversation(ChatEntity(
            id = convId, title = "sub-$framework", lastUpdated = now,
            systemPromptId = null, modelId = "gemma3-1b-npu",
        ))
        chatDao.upsertMessage(MessageEntity(
            id = userMsgId, conversationId = convId, parentId = null,
            text = prompt, thoughts = null, status = MessageStatus.SUCCESS,
            participant = Participant.USER, timestamp = now, runId = runId,
        ))
        chatDao.upsertMessage(MessageEntity(
            id = modelMsgId, conversationId = convId, parentId = userMsgId,
            text = "", thoughts = null, status = MessageStatus.SENDING,
            participant = Participant.MODEL, timestamp = now, runId = runId,
        ))

        val result = try {
            subAgent.run(framework, prompt)
        } catch (e: Exception) {
            "Sub-agent error: ${e.message}"
        }

        chatDao.upsertMessage(MessageEntity(
            id = modelMsgId, conversationId = convId, parentId = userMsgId,
            text = result, thoughts = null, status = MessageStatus.SUCCESS,
            participant = Participant.MODEL, timestamp = System.currentTimeMillis(),
            runId = runId,
        ))

        return result
    }
}
