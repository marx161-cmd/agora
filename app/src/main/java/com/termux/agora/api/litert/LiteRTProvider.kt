package com.termux.agora.api.litert

import android.content.Context
import com.termux.agora.api.GenerationError
import com.termux.agora.api.LlmProvider
import com.termux.agora.api.ProviderConfig
import com.termux.agora.api.StreamEvent
import com.termux.agora.model.ChatMessage
import com.termux.agora.model.Participant
import com.termux.agora.util.Constants
import com.termux.agora.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

class LiteRTProvider(
    private val context: Context
) : LlmProvider {

    override val name: String = Constants.PROVIDER_LITERT
    override val defaultBaseUrl: String = ""

    val engine = LiteRTEngine(context)

    override fun generateResponse(
        messages: List<ChatMessage>,
        config: ProviderConfig
    ): Flow<StreamEvent> = flow {
        val modelId = config.modelId.removePrefix("$name:")
        val downloaded = engine.getDownloadedModels().find { it.id == modelId }
        if (downloaded == null) {
            emit(StreamEvent.Error(GenerationError.LocalModel("LiteRT model not found: $modelId. Download it first.")))
            return@flow
        }

        // config.maxContextWindow is the "retain last N messages" setting (5..100), not a token
        // count — don't pass it as the model's token context window. Let the engine use each
        // model's own default context size instead.
        val initialized = engine.initialize(downloaded)
        if (!initialized) {
            val detail = engine.lastInitError?.let { ": $it" } ?: ""
            emit(StreamEvent.Error(GenerationError.LocalModel("Failed to initialize LiteRT model: $modelId$detail")))
            return@flow
        }

        val inferenceMessages = messages.map { msg ->
            val role = when (msg.participant) {
                Participant.USER -> "user"
                Participant.MODEL -> "model"
                else -> "user"
            }
            InferenceMessage(role = role, content = msg.text)
        }

        try {
            val systemPrompt = config.systemPrompt
            val result = engine.chat(inferenceMessages, systemPrompt)
            if (result.isNotBlank()) {
                emit(StreamEvent.TextChunk(result))
            }
            emit(StreamEvent.UsageUpdate(tokenCount = result.length))
        } catch (e: Exception) {
            DebugLog.e("LiteRTProvider", "Inference failed", e)
            emit(StreamEvent.Error(GenerationError.LocalModel("LiteRT inference error: ${e.message}")))
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun fetchModels(apiKey: String, baseUrl: String?): List<String> {
        return engine.getDownloadedModels().map { "$name:${it.id}" }
    }
}
