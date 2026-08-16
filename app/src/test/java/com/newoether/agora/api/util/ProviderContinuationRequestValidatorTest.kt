package com.termux.plenum.api.util

import com.termux.plenum.api.OpenAiChatRequest
import com.termux.plenum.api.OpenAiFunctionCall
import com.termux.plenum.api.OpenAiMessage
import com.termux.plenum.api.OpenAiRequestFunction
import com.termux.plenum.api.OpenAiRequestToolCall
import com.termux.plenum.api.OpenAiToolCall
import com.termux.plenum.api.anthropic.AnthropicContentPart
import com.termux.plenum.api.anthropic.AnthropicMessage
import com.termux.plenum.api.anthropic.AnthropicRequest
import com.termux.plenum.api.anthropic.requireValidWireFormat
import com.termux.plenum.api.gemini.ApiGenerateContentRequest
import com.termux.plenum.api.gemini.ApiRequestContent
import com.termux.plenum.api.gemini.ApiRequestPart
import com.termux.plenum.api.gemini.GeminiFunctionCall
import com.termux.plenum.api.gemini.GeminiFunctionResponse
import com.termux.plenum.api.gemini.requireValidWireFormat
import com.termux.plenum.api.ollama.OllamaChatRequest
import com.termux.plenum.api.ollama.OllamaMessage
import com.termux.plenum.api.ollama.requireValidWireFormat
import com.termux.plenum.api.openai.requireValidWireFormat
import kotlinx.serialization.json.JsonObject
import org.junit.Test

/** Regression coverage for a live tool continuation: every wire history ends in durable input. */
class ProviderContinuationRequestValidatorTest {
    private val emptyObject = JsonObject(emptyMap())

    @Test
    fun openAiAcceptsCompleteToolResultAsTerminalInput() {
        OpenAiChatRequest(
            model = "deepseek-chat",
            messages = listOf(
                OpenAiMessage("user", content = listOf(text("start"))),
                OpenAiMessage(
                    "assistant",
                    toolCalls = listOf(
                        OpenAiRequestToolCall(
                            id = "call_1",
                            function = OpenAiRequestFunction("file_read", "{}"),
                        )
                    ),
                ),
                OpenAiMessage("tool", content = listOf(text("result")), toolCallId = "call_1"),
            ),
        ).requireValidWireFormat("DeepSeek")
    }

    @Test
    fun anthropicAcceptsCompleteToolResultAsTerminalInput() {
        AnthropicRequest(
            model = "claude-sonnet-5",
            messages = listOf(
                AnthropicMessage("user", listOf(AnthropicContentPart("text", text = "start"))),
                AnthropicMessage(
                    "assistant",
                    listOf(
                        AnthropicContentPart(
                            type = "tool_use",
                            id = "call_1",
                            name = "file_read",
                            input = emptyObject,
                        )
                    ),
                ),
                AnthropicMessage(
                    "user",
                    listOf(
                        AnthropicContentPart(
                            type = "tool_result",
                            toolUseId = "call_1",
                            content = "result",
                        )
                    ),
                ),
            ),
        ).requireValidWireFormat()
    }

    @Test
    fun geminiAcceptsCompleteFunctionResponseAsTerminalInput() {
        ApiGenerateContentRequest(
            contents = listOf(
                ApiRequestContent("user", listOf(ApiRequestPart(text = "start"))),
                ApiRequestContent(
                    "model",
                    listOf(
                        ApiRequestPart(
                            functionCall = GeminiFunctionCall(
                                id = "call_1",
                                name = "file_read",
                                args = emptyObject,
                            )
                        )
                    ),
                ),
                ApiRequestContent(
                    "user",
                    listOf(
                        ApiRequestPart(
                            functionResponse = GeminiFunctionResponse(
                                id = "call_1",
                                name = "file_read",
                                response = emptyObject,
                            )
                        )
                    ),
                ),
            ),
        ).requireValidWireFormat("gemini-2.5-pro")
    }

    @Test
    fun ollamaAcceptsCompleteToolResultAsTerminalInput() {
        OllamaChatRequest(
            model = "qwen3",
            messages = listOf(
                OllamaMessage("user", content = "start"),
                OllamaMessage(
                    "assistant",
                    toolCalls = listOf(
                        OpenAiToolCall(
                            index = 0,
                            id = "call_1",
                            type = "function",
                            function = OpenAiFunctionCall("file_read", emptyObject),
                        )
                    ),
                ),
                OllamaMessage("tool", content = "result", toolName = "file_read"),
            ),
        ).requireValidWireFormat()
    }

    private fun text(value: String) = com.termux.plenum.api.OpenAiContentPart(
        type = "text",
        text = value,
    )
}
