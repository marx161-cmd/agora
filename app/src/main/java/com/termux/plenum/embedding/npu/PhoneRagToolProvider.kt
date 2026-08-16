package com.termux.plenum.embedding.npu

import com.termux.plenum.api.ToolDefinition
import com.termux.plenum.api.ToolFunction
import com.termux.plenum.api.ToolParameters
import com.termux.plenum.api.ToolProperty
import com.termux.plenum.tool.ToolProvider
import com.termux.plenum.viewmodel.GenerationContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class PhoneRagToolProvider(private val engine: PhoneRagEngine) : ToolProvider {

    override fun definitions(ctx: GenerationContext): List<ToolDefinition> {
        if (!engine.isInitialized() && !ctx.sandboxEnabled) return emptyList()

        return listOf(
            ToolDefinition(function = ToolFunction(
                name = "search_phone_context",
                description = "Search indexed phone files (homelab docs, notes, transcripts, scripts) using semantic search. Returns matching chunks and the full text of the best-matching file.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "query" to ToolProperty(type = "string", description = "Search query — concepts or phrases to find"),
                        "top_k" to ToolProperty(type = "integer", description = "Number of top chunk results to return (default 6)"),
                        "min_score" to ToolProperty(type = "number", description = "Minimum cosine similarity threshold (default 0.1)"),
                        "return_full_files" to ToolProperty(type = "integer", description = "How many full-file texts to return, ordered by most matching chunks (default 1)")
                    ),
                    required = listOf("query")
                )
            )),
            ToolDefinition(function = ToolFunction(
                name = "index_phone_file",
                description = "Index a text file or snippet into the phone search index for later retrieval.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "text" to ToolProperty(type = "string", description = "File contents or text to index"),
                        "title" to ToolProperty(type = "string", description = "Display title for the indexed content"),
                        "source" to ToolProperty(type = "string", description = "Source path or identifier (replaces existing index for same source)")
                    ),
                    required = listOf("text", "title", "source")
                )
            ))
        )
    }

    override suspend fun execute(name: String, arguments: String, ctx: GenerationContext): String {
        return when (name) {
            "search_phone_context" -> executeSearch(arguments)
            "index_phone_file" -> executeIndex(arguments)
            else -> "Unknown tool: $name"
        }
    }

    override fun handles(name: String): Boolean =
        name == "search_phone_context" || name == "index_phone_file"

    private fun executeSearch(arguments: String): String {
        val args = try { Json.parseToJsonElement(arguments).jsonObject } catch (_: Exception) { return "Invalid JSON arguments" }
        val query = args["query"]?.jsonPrimitive?.content ?: return "query is required"
        val topK = args["top_k"]?.jsonPrimitive?.content?.toIntOrNull() ?: 6
        val minScore = args["min_score"]?.jsonPrimitive?.content?.toFloatOrNull() ?: 0.1f
        val fullFiles = args["return_full_files"]?.jsonPrimitive?.content?.toIntOrNull() ?: 1

        return try {
            val result = engine.search(query, topK.coerceIn(1, 20), minScore.coerceIn(0f, 1f), fullFiles.coerceIn(0, 3))
            buildJsonObject {
                if (result.chunkHits.isNotEmpty()) {
                    val arr = kotlinx.serialization.json.buildJsonArray {
                        for (hit in result.chunkHits.take(5)) {
                            add(buildJsonObject {
                                put("score", JsonPrimitive("${"%.3f".format(hit.score)}"))
                                put("source", JsonPrimitive(hit.source))
                                put("text", JsonPrimitive(hit.text.take(300)))
                            })
                        }
                    }
                    put("chunks", arr)
                }
                if (result.fileResults.isNotEmpty()) {
                    val file = result.fileResults.first()
                    put("best_file_source", JsonPrimitive(file.source))
                    put("best_file_score", JsonPrimitive("${"%.3f".format(file.score)}"))
                    put("best_file_text", JsonPrimitive(file.fullText.take(8000)))
                }
                if (result.chunkHits.isEmpty()) put("message", JsonPrimitive("No matching content found"))
            }.toString()
        } catch (e: Exception) {
            buildJsonObject {
                put("error", JsonPrimitive("search_phone_context failed: ${e.message}"))
            }.toString()
        }
    }

    private fun executeIndex(arguments: String): String {
        val args = try { Json.parseToJsonElement(arguments).jsonObject } catch (_: Exception) { return "Invalid JSON arguments" }
        val text = args["text"]?.jsonPrimitive?.content ?: return "text is required"
        val title = args["title"]?.jsonPrimitive?.content ?: ""
        val source = args["source"]?.jsonPrimitive?.content ?: ""

        return try {
            val result = engine.indexText(text, title, source)
            buildJsonObject {
                put("ok", JsonPrimitive(true))
                put("chunks_indexed", JsonPrimitive(result.chunksIndexed))
                put("source", JsonPrimitive(source))
            }.toString()
        } catch (e: Exception) {
            buildJsonObject {
                put("error", JsonPrimitive("index_phone_file failed: ${e.message}"))
            }.toString()
        }
    }
}
