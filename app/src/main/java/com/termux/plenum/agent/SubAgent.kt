package com.termux.plenum.agent

import android.content.Context
import com.termux.plenum.sandbox.SandboxManagerFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.PrintWriter
import java.util.concurrent.TimeUnit

private val SHELL_UNSAFE = Regex("[;&|`\\$()><\\n#\\\"']")
private val ANSWER_RE = Regex("""(?i)^ANSWER:\s*(.+)""", RegexOption.DOT_MATCHES_ALL)
private val ALLOWED = setOf("ls", "cat", "rg", "find")
private val THINK = Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL)

// /data/local/tmp/agora carries the full tachyon NPU toolchain (tachyon_core, tachyon_dsp_core,
// edgetpu_tachyon.google, etc.) that the dispatch lib dlopens as siblings at init — dispatch_libs
// only has 2 files and fails NPU init silently if picked. Prefer the complete dir first.
private val DISPATCH_DIR_CANDIDATES = listOf(
    "/system/lib64/agora",
    "/data/local/tmp/agora",
    "/data/data/com.termux/files/home/dispatch_libs",
)
private val EXTERNAL_WORKER_CANDIDATES = listOf(
    "/system/bin/agora/libpoll_e_worker.so",
    "/data/local/tmp/agora/libpoll_e_worker.so",
    "/data/local/tmp/libpoll_e_worker.so",
)
private val MODEL_PATH_CANDIDATES = listOf(
    "/data/data/com.termux/files/home/litert_models/gemma3-1b-it-tensor-g5-ekv4096.litertlm",
    "/data/data/com.termux/files/home/litert_models/gemma3-1b-it-tensor-g5.litertlm",
    "/data/local/tmp/gemma3-1b-it-tensor-g5.litertlm",
)

private val BASE_PROMPT = """
You are a focused search agent. Run ONE allowlisted shell command per response, or reply ANSWER: {your answer}.

Available commands:
  ls [path]          List directory contents
  cat [path]         Read file contents  
  rg [pattern] [path]  Search file contents with regex (ripgrep)
  find [path] -name [glob]  Find files by name

Rules:
- One command per response — no pipes, no chaining
- Max 8 rounds — be efficient
- Always specify a path for rg and find
- When you have the answer, reply: ANSWER: {your finding}
- If you can't find it, reply: ANSWER: NOT FOUND — try {suggestion}
""".trimIndent()

private val FRAMEWORKS = mapOf(
    "find" to """
You locate where something is defined or implemented in a codebase.

STRATEGY:
1. ls relevant directories to understand structure
2. rg for the function name, class name, or config key
3. cat the most likely file to confirm
4. Reply: ANSWER: Found in {path}: "{quoted content}"

If the item appears in multiple places, list them all. Prefer exact matches over partial.
""",

    "scan" to """
You scan text for a specific pattern and report all occurrences with counts.

STRATEGY:
1. rg for the exact pattern in the specified directory or file
2. Count the matches — report total and list each with line number context
3. Reply: ANSWER: {N} matches found.
   - {path}:{line} — "{context}"
   [repeat for each, up to 10]

If zero matches: ANSWER: No matches found for '{pattern}'.
""",

    "diff" to """
You review code diffs and flag anything risky.

The diff text is already provided in the input. Do not run shell commands — just analyze the provided diff.

STRATEGY:
1. Identify which files changed (look for +++ lines)
2. For each file: what was removed (-), what was added (+)
3. Flag risks: file deletions, permission changes, secrets, large deletions
4. Reply: ANSWER:
   ## Files changed: N
   - {file}: {brief summary}
   ## Risk flags: {list or "None"}
""",
)

class SubAgent(private val context: Context, private val sandboxFactory: SandboxManagerFactory) {

    private val modelPath: String
        get() = MODEL_PATH_CANDIDATES.firstOrNull { File(it).exists() } ?: MODEL_PATH_CANDIDATES.first()
    @Volatile private var residentWorker: WorkerHandle? = null
    @Volatile private var activeReader: Thread? = null
    private val workerLock = Any()

    fun isAvailable(): Boolean = dispatchDir() != null &&
        File(modelPath).exists() &&
        workerBinary().let { File(it).canExecute() }

    suspend fun run(framework: String, prompt: String): String = withContext(Dispatchers.IO) {
        val sandbox = sandboxFactory.create()
        val worker = getOrStartWorker() ?: return@withContext "Sub-agent: failed to start NPU worker"
        try {
            searchLoop(worker, sandbox, framework, prompt)
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            "Sub-agent timed out."
        } catch (e: Exception) {
            "Sub-agent error: ${e.message}"
        }
    }

    fun release() {
        synchronized(workerLock) {
            activeReader?.interrupt()
            activeReader = null
            residentWorker?.close()
            residentWorker = null
        }
    }

    private fun getOrStartWorker(): WorkerHandle? {
        synchronized(workerLock) {
            if (residentWorker?.process?.isAlive == true) return residentWorker
            activeReader?.interrupt()
            activeReader = null
            residentWorker?.close()
            residentWorker = startWorker()
            return residentWorker
        }
    }

    private fun startWorker(): WorkerHandle? {
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        val binary = "$nativeLibDir/libpoll_e_worker.so"
        if (!File(binary).exists()) return null

        return try {
            val dispatchDir = dispatchDir() ?: return null
            val pb = ProcessBuilder(
                binary,
                "--backend=npu",
                "--litert_dispatch_lib_dir=$dispatchDir",
                "--model_path=$modelPath",
                "--poll_e_worker",
                "--poll_e_max_output_tokens=50",
            )
            val workerLibDir = File(binary).parent ?: nativeLibDir
            // dispatchDir first so its complete tachyon toolchain resolves before any
            // APK-bundled duplicate/partial copies of the same lib names.
            pb.environment()["LD_LIBRARY_PATH"] = "$dispatchDir:$workerLibDir:$nativeLibDir"
            pb.redirectErrorStream(true)

            val process = pb.start()
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            val writer = PrintWriter(process.outputStream.bufferedWriter())

            // Must drain output even during startup or pipe buffer fills and deadlocks
            val ready = java.util.concurrent.CompletableFuture<Boolean>()

            Thread {
                try {
                    var line = reader.readLine()
                    while (line != null && !ready.isDone) {
                        if (line.contains("POLL_E_READY")) {
                            ready.complete(true)
                            break
                        }
                        line = reader.readLine()
                    }
                    if (!ready.isDone) ready.complete(false)
                } catch (_: Exception) {
                    ready.complete(false)
                }
            }.also { it.isDaemon = true }.start()

            val started = ready.get(30, java.util.concurrent.TimeUnit.SECONDS) ?: false
            if (!started) {
                process.destroyForcibly()
                return null
            }
            WorkerHandle(process, writer, reader)
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun searchLoop(
        worker: WorkerHandle,
        sandbox: com.termux.plenum.sandbox.SandboxManager,
        framework: String,
        query: String,
    ): String = withTimeout(120_000L) {
        val systemPrompt = "$BASE_PROMPT\n\n${FRAMEWORKS[framework] ?: FRAMEWORKS["find"]!!}"
        val history = StringBuilder()
        var response = askWorker(worker, "$systemPrompt\n\n---\n$query", 60_000L)

        for (round in 1..8) {
            val clean = THINK.replace(response.trim(), "").trim()
            val ans = ANSWER_RE.find(clean)?.groupValues?.get(1)?.trim()
            if (ans != null) return@withTimeout ans
            if (round == 8) return@withTimeout clean.take(500).ifBlank { "No result." }

            val output = executeCommand(clean, sandbox)
            history.append("\n$ $clean")
            if (output != null) history.append("\n").append(output.take(2000))

            val nextPrompt = buildString {
                append("History:\n").append(history.toString().take(4000))
                append("\n\nNext command, or ANSWER: {your finding}")
            }
            response = askWorker(worker, nextPrompt, 30_000L)
        }
        "Search exhausted without result."
    }

    private fun askWorker(worker: WorkerHandle, prompt: String, timeoutMs: Long): String {
        // Kill any stale reader from a previous timed-out call so threads don't race
        synchronized(workerLock) {
            activeReader?.interrupt()
            activeReader = null
        }

        val encoded = prompt.take(10000).replace("\n", "\\n")
        worker.writer.println(encoded)
        worker.writer.flush()

        val future = java.util.concurrent.CompletableFuture<String>()
        val readerThread = Thread {
            try {
                val sb = StringBuilder()
                var inBlock = false
                var line = worker.reader.readLine()
                while (line != null && !future.isDone) {
                    // Check if we've been superseded by a newer askWorker call
                    if (Thread.currentThread().isInterrupted) {
                        future.complete("Sub-agent interrupted")
                        return@Thread
                    }
                    when {
                        line.contains("POLL_E_BEGIN") -> { inBlock = true; sb.clear() }
                        line.contains("POLL_E_END") && inBlock -> { future.complete(sb.toString()); return@Thread }
                        inBlock -> { if (sb.isNotEmpty()) sb.append('\n'); sb.append(line) }
                    }
                    line = worker.reader.readLine()
                }
                if (!future.isDone) future.complete(sb.toString().ifBlank { "Worker closed unexpectedly" })
            } catch (e: Exception) {
                if (!future.isDone) future.complete("Worker error: ${e.message}")
            }
        }.also {
            it.isDaemon = true
            it.name = "subagent-reader"
        }

        synchronized(workerLock) {
            activeReader = readerThread
        }
        readerThread.start()

        return try {
            future.get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) ?: "No response"
        } catch (e: java.util.concurrent.TimeoutException) {
            // Interrupt the stale reader so it doesn't race with the next call
            readerThread.interrupt()
            "Sub-agent timed out after ${timeoutMs / 1000}s"
        } catch (e: Exception) {
            "Sub-agent error: ${e.message}"
        }
    }

    private suspend fun executeCommand(
        cmd: String,
        sandbox: com.termux.plenum.sandbox.SandboxManager,
    ): String? {
        val parts = cmd.split(Regex("\\s+"))
        val binary = parts.firstOrNull() ?: return null
        if (binary !in ALLOWED) return "[Rejected: $binary not allowed]"

        val safe = parts.joinToString(" ") { p ->
            if (p.any { it in "\\*?[]{}~!" }) "'$p'" else p
        }.replace(SHELL_UNSAFE, "")

        return try {
            val r = withTimeout(10_000L) { sandbox.executeCommand(safe, "", 10_000) }
            if (r.exitCode != 0 && r.stderr.isNotBlank()) r.stderr.take(2000)
            else if (r.stdout.isNotBlank()) r.stdout.take(2000)
            else "(no output)"
        } catch (e: Exception) { "Error: ${e.message}".take(500) }
    }

    private fun workerBinary(): String {
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        return File(nativeLibDir, "libpoll_e_worker.so")
            .takeIf { it.canExecute() }
            ?.absolutePath
            ?: EXTERNAL_WORKER_CANDIDATES.firstOrNull { File(it).canExecute() }
            ?: File(nativeLibDir, "libpoll_e_worker.so").absolutePath
    }

    private fun dispatchDir(): String? = DISPATCH_DIR_CANDIDATES.firstOrNull { dir ->
        File(dir, "libLiteRtDispatch_GoogleTensor.so").exists()
    }

    private data class WorkerHandle(
        val process: Process,
        val writer: PrintWriter,
        val reader: BufferedReader,
    ) {
        fun close() {
            runCatching { writer.close() }
            runCatching { reader.close() }
            process.destroyForcibly()
        }
    }
}
