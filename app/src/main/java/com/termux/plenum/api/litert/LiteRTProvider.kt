package com.termux.plenum.api.litert

import android.content.Context
import com.termux.plenum.api.GenerationError
import com.termux.plenum.api.LlmProvider
import com.termux.plenum.api.ProviderConfig
import com.termux.plenum.api.StreamEvent
import com.termux.plenum.api.npud.NpudClient
import com.termux.plenum.model.ChatMessage
import com.termux.plenum.model.Participant
import com.termux.plenum.util.Constants
import com.termux.plenum.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * Local NPU inference, served by the npud daemon.
 *
 * This used to run the model in-process through `LiteRTEngine`'s JNI bindings,
 * which SIGABRTed the entire app inside `nativeCreateEngine` — reliably enough
 * that starting a new chat (which triggers NPU title generation) would take
 * Agora down with it. The same models have always worked out-of-process, which
 * is why SubAgent and the embedder never hit this. npud makes that the only
 * path, and keeps workers warm so repeat calls skip model load entirely.
 *
 * [LiteRTEngine] is retained for model download/catalog management, which npud
 * does not do; it is no longer used for inference.
 */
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
        val modelId = stripProviderPrefix(config.modelId)

        // npud owns model discovery: it rescans its directory per request, so a
        // dropped-in model is usable immediately and this can't go stale.
        val available = try {
            NpudClient.list().filter { it.kind == NpudClient.KIND_LLM }
        } catch (e: NpudClient.NpudException) {
            emit(StreamEvent.Error(GenerationError.LocalModel(e.message ?: "npud unavailable")))
            return@flow
        }
        val model = available.firstOrNull { it.name == modelId }
        if (model == null) {
            val known = available.joinToString(", ") { it.name }.ifBlank { "none" }
            emit(
                StreamEvent.Error(
                    GenerationError.LocalModel(
                        "npud has no model '$modelId'. Available: $known"
                    )
                )
            )
            return@flow
        }

        // The worker takes a single prompt line, so flatten the conversation
        // rather than pretending we have a chat-turn API here.
        val prompt = buildPrompt(messages, config.systemPrompt)
        if (prompt.isBlank()) {
            emit(StreamEvent.Error(GenerationError.LocalModel("nothing to send")))
            return@flow
        }

        try {
            val result = NpudClient.generate(NpudClient.KIND_LLM, model.name, prompt)
            if (result.isNotBlank()) {
                emit(StreamEvent.TextChunk(result))
            }
            emit(StreamEvent.UsageUpdate(tokenCount = result.length))
        } catch (e: NpudClient.NpudException) {
            // Deliberately surfaced rather than falling back to in-process
            // inference: a silent fallback would hide a broken npud path.
            DebugLog.e("LiteRTProvider", "npud request failed", e)
            emit(StreamEvent.Error(GenerationError.LocalModel(e.message ?: "npud request failed")))
        } catch (e: Exception) {
            DebugLog.e("LiteRTProvider", "Inference failed", e)
            emit(StreamEvent.Error(GenerationError.LocalModel("LiteRT inference error: ${e.message}")))
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Strip the provider prefix, however many times it appears.
     *
     * Stored selections can carry it twice — `LiteRT:LiteRT:<model>` was found
     * in the live DataStore — because the id is written with a provider prefix
     * onto a value that already had one. A single removePrefix leaves the
     * second copy attached and the model lookup then silently misses.
     */
    private fun stripProviderPrefix(raw: String): String {
        var id = raw
        val prefix = "$name:"
        while (id.startsWith(prefix)) id = id.removePrefix(prefix)
        return id
    }

    private fun buildPrompt(messages: List<ChatMessage>, systemPrompt: String?): String {
        val sb = StringBuilder()
        systemPrompt?.takeIf { it.isNotBlank() }?.let { sb.append(it).append("\n\n") }
        for (msg in messages) {
            val text = msg.text.takeIf { it.isNotBlank() } ?: continue
            when (msg.participant) {
                Participant.USER -> sb.append("User: ").append(text).append('\n')
                Participant.MODEL -> sb.append("Assistant: ").append(text).append('\n')
                else -> sb.append(text).append('\n')
            }
        }
        sb.append("Assistant:")
        return sb.toString().trim()
    }

    override suspend fun fetchModels(apiKey: String, baseUrl: String?): List<String> =
        try {
            NpudClient.list()
                .filter { it.kind == NpudClient.KIND_LLM }
                .map { "$name:${it.name}" }
        } catch (e: NpudClient.NpudException) {
            DebugLog.e("LiteRTProvider", "npud model list failed", e)
            emptyList()
        }
}
