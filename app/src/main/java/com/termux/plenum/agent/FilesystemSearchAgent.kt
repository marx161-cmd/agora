package com.termux.plenum.agent

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.termux.plenum.embedding.npu.NpuEmbeddingEngine
import com.termux.plenum.sandbox.SandboxManagerFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File

private val SHELL_UNSAFE_REGEX = Regex("[;&|`\$()><\n#\"']")
private val SHELL_SPECIAL = setOf('\\', '*', '?', '[', ']', '{', '}', '~', '!', ' ')
private val ANSWER_REGEX = Regex("""(?i)^\s*ANSWER\s*:\s*(.+)""", setOf(RegexOption.DOT_MATCHES_ALL))
private val ALLOWED_BINARIES = setOf("ls", "cat", "rg", "find")

private val SYSTEM_PROMPT =
    "You are a search agent running on a rooted Pixel 10 Pro (Android 16, Tensor G5).\n" +
    "Your job: answer the user's query by running allowlisted shell commands in a\n" +
    "multi-round loop, then synthesizing a final answer from what you find.\n" +
    "\n" +
    "## Device environment\n" +
    "- Termux prefix: /data/data/com.termux/files/usr\n" +
    "- Termux home: /data/data/com.termux/files/home\n" +
    "- Homelab docs: /sdcard/Documents/homelab/ or ~/storage/shared/Documents/homelab/\n" +
    "- Internal storage: /sdcard/ (symlink), /storage/emulated/0/\n" +
    "- Root available via su\n" +
    "- Obsidian vault: /sdcard/Documents/Obsidian/\n" +
    "- Scripts: ~/bin/ on Termux side\n" +
    "- Phone RAG: semantic search over indexed homelab docs\n" +
    "\n" +
    "## Available commands (ONE per round):\n" +
    "  ls [path]        List directory contents\n" +
    "  cat [path]       Print file contents (up to 2000 chars)\n" +
    "  rg [pattern] [path]  ripgrep — search file contents with regex\n" +
    "  find [path] [args]  Find files by name (-name for globs)\n" +
    "  semantic_search [query]  Meaning-based search over indexed docs\n" +
    "\n" +
    "## Search strategy\n" +
    "- Looking for a specific filename? → find\n" +
    "- Looking for text inside files? → rg (exact string) or semantic_search (concept)\n" +
    "- Exploring what's there? → ls\n" +
    "- Reading a known file? → cat\n" +
    "- If rg returns nothing, try semantic_search with a rephrased query\n" +
    "- Don't repeat the same failing command — try a different approach\n" +
    "\n" +
    "## Multi-round protocol (up to 10 rounds)\n" +
    "Each round you receive the query + full history of commands and output.\n" +
    "Reply with ONE command, or: ANSWER: {your synthesis}\n" +
    "- Use ANSWER: only when you have enough info or are forced on round 10\n" +
    "- Be concise but complete — include file paths, values, specifics\n" +
    "- If you couldn't find the answer, say so honestly\n" +
    "\n" +
    "## Rules\n" +
    "- One command per round — no pipes, no chaining\n" +
    "- Always specify a path for rg and find\n" +
    "- The device is a phone, not a server — paths look like /sdcard/ and /data/"

class FilesystemSearchAgent(
    private val context: Context,
    private val sandboxFactory: SandboxManagerFactory,
) {
    private val modelPath: String
        get() {
            val candidates = listOf(
                "/data/data/com.termux/files/home/litert_models/gemma3-1b-it-tensor-g5-ekv4096.litertlm",
                "/data/data/com.termux/files/home/litert_models/gemma3-1b-it-tensor-g5.litertlm",
                "/data/local/tmp/gemma3-1b-it-tensor-g5.litertlm",
            )
            return candidates.firstOrNull { File(it).exists() } ?: candidates[0]
        }

    fun isAvailable(): Boolean = File(modelPath).exists()

    suspend fun search(query: String): String = withContext(Dispatchers.IO) {
        if (!isAvailable()) return@withContext "Search agent model not found at $modelPath"
        val sandbox = sandboxFactory.create()

        val dispatchDir = findDispatchDir()
        val engine = try {
            val config = EngineConfig(
                modelPath = modelPath,
                backend = if (dispatchDir != null) Backend.NPU(dispatchDir) else Backend.GPU(),
                cacheDir = File(context.cacheDir, "agent_cache").also { it.mkdirs() }.absolutePath,
            )
            Engine(config).also { it.initialize() }
        } catch (e: Exception) {
            return@withContext "Search agent failed to initialize: ${e.message}"
        }

        try {
            val convConfig = ConversationConfig(
                systemInstruction = Contents.of(SYSTEM_PROMPT),
                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.8),
            )
            val conv = engine.createConversation(convConfig)

            val history = StringBuilder()
            var finalAnswer: String? = null

            for (round in 1..10) {
                val forceAnswer = round == 10
                val prompt = buildPrompt(query, history.toString(), round, forceAnswer)

                val response = withTimeout(60_000L) {
                    sanitizeForLiteRt(prompt)?.let { conv.sendMessage(it) }?.toString() ?: ""
                }

                val answer = extractAnswer(response)
                if (answer != null) {
                    finalAnswer = answer
                    break
                }
                if (forceAnswer) {
                    finalAnswer = response.trim().takeIf { it.isNotBlank() } ?: "Unable to determine the answer."
                    break
                }

                history.append("\n$ ${response.trim()}")
                val output = runCommand(response.trim(), sandbox)
                if (output != null) {
                    history.append("\n").append(output.take(2000))
                }
            }

            runCatching { conv.close() }
            finalAnswer ?: "Search completed but no answer was produced."
        } finally {
            runCatching { engine.close() }
        }
    }

    private suspend fun runCommand(command: String, sandbox: com.termux.plenum.sandbox.SandboxManager): String? {
        val binary = command.trim().split(Regex("\\s+")).firstOrNull() ?: return null
        if (binary == "semantic_search") return semanticSearch(command)
        if (binary !in ALLOWED_BINARIES) return "[Rejected — not in allowlist: $command]\nRun a valid command or reply: ANSWER: {your answer}"

        val sanitized = command.replace(SHELL_UNSAFE_REGEX, "")
        val safeCommand = shellQuoteCommand(sanitized)

        return try {
            val result = withTimeout(10_000L) {
                sandbox.executeCommand(safeCommand, "", 10_000)
            }
            if (result.exitCode != 0 && result.stderr.isNotBlank()) result.stderr.take(2000)
            else if (result.stdout.isNotBlank()) result.stdout.take(2000)
            else "(no output)"
        } catch (e: Exception) {
            "Error: ${e.message}".take(500)
        }
    }

    private suspend fun semanticSearch(command: String): String {
        val query = command.removePrefix("semantic_search").trim()
        if (query.isBlank()) return "semantic_search requires a query"

        val embedding = NpuEmbeddingEngine.embed(query) ?: return "semantic_search: embedding failed"
        // Use PhoneRagEngine for the actual search — it has the DB
        // For now, do a simple filesystem search fallback
        return "[semantic_search not yet connected to PhoneRAG index]"
    }

    private fun extractAnswer(response: String): String? {
        val match = ANSWER_REGEX.find(response.trim()) ?: return null
        return match.groupValues[1].trim().takeIf { it.isNotBlank() }
    }

    private fun buildPrompt(query: String, history: String, round: Int, forceAnswer: Boolean): String {
        val histBlock = if (history.isNotBlank()) "\n\nHistory:$history" else ""
        val instruction = if (forceAnswer)
            "Round $round/10 (FINAL). You must answer now. Reply: ANSWER: {your best synthesis}"
        else
            "Round $round/10. Reply with ONE command, or: ANSWER: {your answer}"
        return "---\nUser query: $query$histBlock\n---\n\n$instruction"
    }

    private fun shellQuoteCommand(sanitized: String): String {
        val parts = sanitized.split(Regex("\\s+"))
        return parts.joinToString(" ") { arg ->
            if (arg.isNotEmpty() && arg.any { it in SHELL_SPECIAL }) "'$arg'" else arg
        }
    }

    private fun findDispatchDir(): String? {
        val candidates = listOf(
            "/system/lib64/agora",
            "/data/data/com.termux/files/home/dispatch_libs",
            "/data/local/tmp/agora",
            "/data/local/tmp",
            context.applicationInfo.nativeLibraryDir,
        )
        return candidates.firstOrNull { dir ->
            File(dir).let { it.isDirectory && it.listFiles()?.any { f -> f.name.startsWith("libLiteRtDispatch") } == true }
        }
    }

    private fun sanitizeForLiteRt(s: String?): String? {
        if (s == null) return null
        if (s.none { it.isSurrogate() }) return s
        return s.filter { !it.isSurrogate() }
    }
}
