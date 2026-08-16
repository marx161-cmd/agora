package com.termux.plenum.agent

import com.termux.plenum.api.ToolDefinition
import com.termux.plenum.api.ToolFunction
import com.termux.plenum.api.ToolParameters
import com.termux.plenum.api.ToolProperty
import com.termux.plenum.tool.ToolProvider
import com.termux.plenum.viewmodel.GenerationContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class SubAgentToolProvider(
    private val orchestrator: SubAgentOrchestrator,
    private val isAvailable: () -> Boolean,
) : ToolProvider {

    override fun definitions(ctx: GenerationContext): List<ToolDefinition> {
        if (!isAvailable()) return emptyList()

        return listOf(
            ToolDefinition(function = ToolFunction(
                name = "subagent_find",
                description = "Offload a file-location task to the fast on-device NPU sub-agent. " +
                    "Give it a FILESYSTEM PATH to search, and the name of what to find (function, class, config key). " +
                    "The sub-agent runs ls/cat/rg/find on the actual device filesystem — do NOT feed it directory listings as text. " +
                    "Returns: exact file path + quoted content. " +
                    "Use when: you need to locate where something is defined without reading files yourself. " +
                    "Example: path=\"/sdcard/Documents/homelab/agora/Agora/app/src/main/java/com/termux/agora/sandbox/\", target=\"TermuxSandboxManager class\". " +
                    "Example: path=\"~/homelab/android-media-stack/Kai/\", target=\"TermuxSandboxController\".",
                parameters = ToolParameters(
                    properties = mapOf(
                        "path" to ToolProperty(type = "string", description = "Filesystem path to search. Must point to an actual directory on the device, e.g. /sdcard/Documents/homelab/ or ~/homelab/. The sub-agent will ls/cat/rg/find INSIDE this directory."),
                        "target" to ToolProperty(type = "string", description = "What to locate: a function name, class name, variable, config key, or file. Be specific.")
                    ),
                    required = listOf("path", "target")
                )
            )),
            ToolDefinition(function = ToolFunction(
                name = "subagent_scan",
                description = "Offload a pattern-counting task to the fast on-device NPU sub-agent. " +
                    "Give it TEXT content (log output, file contents, config dump) and a PATTERN to count. " +
                    "The sub-agent scans the provided text — it does NOT access the filesystem. " +
                    "Returns: total match count + each match with surrounding context. " +
                    "Use when: you need to count occurrences of something in text you already have. " +
                    "Example: text=<contents of error.log>, pattern=\"NullPointerException\". " +
                    "Example: text=<git diff output>, pattern=\"deprecated\".",
                parameters = ToolParameters(
                    properties = mapOf(
                        "text" to ToolProperty(type = "string", description = "The text to scan — paste file contents, log output, or command output here. The sub-agent counts occurrences of 'pattern' in this text."),
                        "pattern" to ToolProperty(type = "string", description = "What to count/find — an error message, symbol name, keyword, or regex-like string.")
                    ),
                    required = listOf("text", "pattern")
                )
            )),
            ToolDefinition(function = ToolFunction(
                name = "subagent_diff",
                description = "Offload a diff review to the fast on-device NPU sub-agent. " +
                    "Give it a unified diff (from git diff or similar). " +
                    "The sub-agent identifies changed files, summarizes additions/removals, and flags anything risky. " +
                    "Does NOT execute shell commands — pure text analysis. " +
                    "Returns: file list + per-file summary + risk flags. " +
                    "Use when: you need to quickly assess what a diff does before acting on it. " +
                    "Example: diff=<output of 'git diff HEAD~1'>.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "diff" to ToolProperty(type = "string", description = "The unified diff text to review — paste the full output of a git diff or similar unified diff.")
                    ),
                    required = listOf("diff")
                )
            ))
        )
    }

    override suspend fun execute(name: String, arguments: String, ctx: GenerationContext): String {
        val args = try { Json.parseToJsonElement(arguments).jsonObject } catch (_: Exception) { return "Invalid JSON" }

        return when (name) {
            "subagent_find" -> {
                val path = args["path"]?.jsonPrimitive?.content ?: return "path required"
                val target = args["target"]?.jsonPrimitive?.content ?: return "target required"
                orchestrator.execute("find", "TARGET: $target\n\nSEARCH IN: $path")
            }
            "subagent_scan" -> {
                val text = args["text"]?.jsonPrimitive?.content ?: return "text required"
                val pattern = args["pattern"]?.jsonPrimitive?.content ?: return "pattern required"
                orchestrator.execute("scan", "PATTERN TO FIND: $pattern\n\nTEXT TO SCAN:\n$text")
            }
            "subagent_diff" -> {
                val diffText = args["diff"]?.jsonPrimitive?.content ?: return "diff required"
                orchestrator.execute("diff", diffText)
            }
            else -> "Unknown sub-agent tool: $name"
        }
    }

    override fun handles(name: String): Boolean =
        name == "subagent_find" || name == "subagent_scan" || name == "subagent_diff"
}
