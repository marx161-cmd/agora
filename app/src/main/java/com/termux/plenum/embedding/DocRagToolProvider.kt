package com.termux.plenum.embedding

import com.termux.plenum.api.ToolDefinition
import com.termux.plenum.api.ToolFunction
import com.termux.plenum.api.ToolParameters
import com.termux.plenum.api.ToolProperty
import com.termux.plenum.tool.ToolProvider
import com.termux.plenum.viewmodel.GenerationContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class DocRagToolProvider(private val store: DocRagStore) : ToolProvider {

    override fun definitions(ctx: GenerationContext): List<ToolDefinition> {
        if (!store.isReady && !ctx.sandboxEnabled) return emptyList()

        return listOf(
            ToolDefinition(function = ToolFunction(
                name = "search_documents",
                description = "Semantic search across indexed documents (files/directories) using NPU embeddings. Returns the single best-matching complete document text plus supporting chunks.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "query" to ToolProperty(type = "string", description = "Search query — concepts or phrases to find in indexed files"),
                        "top_k" to ToolProperty(type = "integer", description = "Number of top chunk results to evaluate (default 10)"),
                        "min_score" to ToolProperty(type = "number", description = "Minimum cosine similarity threshold (default 0.1)")
                    ),
                    required = listOf("query")
                )
            )),
            ToolDefinition(function = ToolFunction(
                name = "index_document_directory",
                description = "Index all text files in a directory into the document search index so they become searchable via search_documents. Files are chunked and embedded with the NPU. Re-indexing the same directory updates existing entries.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "path" to ToolProperty(type = "string", description = "Absolute path to the directory to index"),
                        "recursive" to ToolProperty(type = "boolean", description = "Whether to recurse into subdirectories (default true)")
                    ),
                    required = listOf("path")
                )
            ))
        )
    }

    override suspend fun execute(name: String, arguments: String, ctx: GenerationContext): String {
        return when (name) {
            "search_documents" -> executeSearch(arguments)
            "index_document_directory" -> executeIndexDirectory(arguments)
            else -> "Unknown tool: $name"
        }
    }

    override fun handles(name: String): Boolean =
        name == "search_documents" || name == "index_document_directory"

    private fun executeSearch(arguments: String): String {
        val args = try { Json.parseToJsonElement(arguments).jsonObject }
            catch (_: Exception) { return "Invalid JSON arguments" }
        val query = args["query"]?.jsonPrimitive?.content ?: return "query is required"
        val topK = args["top_k"]?.jsonPrimitive?.content?.toIntOrNull() ?: 10
        val minScore = args["min_score"]?.jsonPrimitive?.content?.toFloatOrNull() ?: 0.1f

        return try {
            val result = store.search(query, topK.coerceIn(1, 20), minScore.coerceIn(0f, 1f))
            if (result.source.isEmpty()) {
                buildJsonObject {
                    put("message", JsonPrimitive("No matching content found"))
                }.toString()
            } else {
                buildJsonObject {
                    put("source", JsonPrimitive(result.source))
                    put("score", JsonPrimitive("%.3f".format(result.score)))
                    put("full_text", JsonPrimitive(result.fullText))
                    if (result.chunks.isNotEmpty()) {
                        put("chunks", buildJsonArray {
                            for (chunk in result.chunks.take(5)) {
                                add(buildJsonObject {
                                    put("score", JsonPrimitive("%.3f".format(chunk.score)))
                                    put("text", JsonPrimitive(chunk.text))
                                })
                            }
                        })
                    }
                }.toString()
            }
        } catch (e: Exception) {
            buildJsonObject {
                put("error", JsonPrimitive("search_documents failed: ${e.message}"))
            }.toString()
        }
    }

    private fun executeIndexDirectory(arguments: String): String {
        val args = try { Json.parseToJsonElement(arguments).jsonObject }
            catch (_: Exception) { return "Invalid JSON arguments" }
        val path = args["path"]?.jsonPrimitive?.content ?: return "path is required"
        val recursive = args["recursive"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: true

        return try {
            val result = store.indexDirectory(path, recursive)
            buildJsonObject {
                put("ok", JsonPrimitive(true))
                put("path", JsonPrimitive(path))
                put("files_indexed", JsonPrimitive(result.filesIndexed))
                put("chunks_indexed", JsonPrimitive(result.chunksIndexed))
                if (result.errors.isNotEmpty()) {
                    put("errors", buildJsonArray {
                        for (e in result.errors.take(10)) {
                            add(JsonPrimitive(e))
                        }
                    })
                }
            }.toString()
        } catch (e: Exception) {
            buildJsonObject {
                put("error", JsonPrimitive("index_document_directory failed: ${e.message}"))
            }.toString()
        }
    }
}
