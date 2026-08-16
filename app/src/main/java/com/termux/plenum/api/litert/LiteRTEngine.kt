package com.termux.plenum.api.litert

import android.content.Context
import android.os.Build
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.OpenApiTool
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.tool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.time.Duration.Companion.milliseconds

data class ModelEntry(
    val id: String,
    val displayName: String,
    val fileName: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    val gpuMemoryMb: Int,
    val defaultContextTokens: Int,
    val maxContextTokens: Int,
    val kvPerTokenBytes: Int,
    val isRecommended: Boolean = false,
)

val MODEL_CATALOG = listOf(
    ModelEntry(
        id = "gemma-4-e2b-it",
        displayName = "Gemma 4 E2B IT",
        fileName = "gemma-4-E2B-it.litertlm",
        sizeBytes = 2_580_000_000L,
        downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
        gpuMemoryMb = 676,
        defaultContextTokens = 4_096,
        maxContextTokens = 32_768,
        kvPerTokenBytes = 50_000,
        isRecommended = true,
    ),
    ModelEntry(
        id = "gemma-4-e4b-it",
        displayName = "Gemma 4 E4B IT",
        fileName = "gemma-4-E4B-it.litertlm",
        sizeBytes = 3_650_000_000L,
        downloadUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
        gpuMemoryMb = 710,
        defaultContextTokens = 4_096,
        maxContextTokens = 32_768,
        kvPerTokenBytes = 75_000,
    ),
    ModelEntry(
        id = "qwen3-0.6b",
        displayName = "Qwen3 0.6B",
        fileName = "Qwen3-0.6B.litertlm",
        sizeBytes = 614_236_160L,
        downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
        gpuMemoryMb = 300,
        defaultContextTokens = 4_096,
        maxContextTokens = 32_768,
        kvPerTokenBytes = 35_000,
    ),
    ModelEntry(
        id = "gemma-3-270m-it-q8",
        displayName = "Gemma 3 270M IT Q8",
        fileName = "gemma3-270m-it-q8.litertlm",
        sizeBytes = 304_005_120L,
        downloadUrl = "https://huggingface.co/litert-community/gemma-3-270m-it/resolve/main/gemma3-270m-it-q8.litertlm",
        gpuMemoryMb = 160,
        defaultContextTokens = 4_096,
        maxContextTokens = 4_096,
        kvPerTokenBytes = 20_000,
    ),
    ModelEntry(
        id = "gemma-3-1b-it-int4",
        displayName = "Gemma 3 1B IT Int4",
        fileName = "gemma3-1b-it-int4.litertlm",
        sizeBytes = 584_417_280L,
        downloadUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/gemma3-1b-it-int4.litertlm",
        gpuMemoryMb = 260,
        defaultContextTokens = 4_096,
        maxContextTokens = 4_096,
        kvPerTokenBytes = 35_000,
    ),
    ModelEntry(
        id = "qwen2.5-1.5b-instruct-q8",
        displayName = "Qwen2.5 1.5B Instruct Q8",
        fileName = "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
        sizeBytes = 1_597_931_520L,
        downloadUrl = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm",
        gpuMemoryMb = 430,
        defaultContextTokens = 4_096,
        maxContextTokens = 4_096,
        kvPerTokenBytes = 45_000,
    ),
    ModelEntry(
        id = "deepseek-r1-distill-qwen-1.5b-q8",
        displayName = "DeepSeek R1 Distill Qwen 1.5B Q8",
        fileName = "DeepSeek-R1-Distill-Qwen-1.5B_multi-prefill-seq_q8_ekv4096.litertlm",
        sizeBytes = 1_833_451_520L,
        downloadUrl = "https://huggingface.co/litert-community/DeepSeek-R1-Distill-Qwen-1.5B/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B_multi-prefill-seq_q8_ekv4096.litertlm",
        gpuMemoryMb = 460,
        defaultContextTokens = 4_096,
        maxContextTokens = 4_096,
        kvPerTokenBytes = 45_000,
    ),
    ModelEntry(
        id = "phi-4-mini-instruct-q8",
        displayName = "Phi 4 Mini Instruct Q8",
        fileName = "Phi-4-mini-instruct_multi-prefill-seq_q8_ekv4096.litertlm",
        sizeBytes = 3_910_090_752L,
        downloadUrl = "https://huggingface.co/litert-community/Phi-4-mini-instruct/resolve/main/Phi-4-mini-instruct_multi-prefill-seq_q8_ekv4096.litertlm",
        gpuMemoryMb = 760,
        defaultContextTokens = 4_096,
        maxContextTokens = 4_096,
        kvPerTokenBytes = 70_000,
    ),
)

data class DownloadedModelEntry(
    val id: String,
    val displayName: String,
    val filePath: String,
    val sizeBytes: Long,
)

class LiteRTEngine(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null
    private var idleReleaseJob: Job? = null

    // Serializes initialize/chat/release. liblitertlm_jni has no internal locking and
    // hard-aborts the process (not an exception — SIGABRT in nativeCreateEngine) when a
    // create overlaps a close/inference on another thread, which is exactly what an
    // interjection-restart can do while the cancelled generation is still unwinding.
    private val engineMutex = Mutex()

    private var engine: Engine? = null
    private var conversation: com.google.ai.edge.litertlm.Conversation? = null
    var currentModelId: String? = null
        private set
    private var currentBackendMode: String? = null

    @Volatile var isReady = false
        private set
    @Volatile var isDownloading = false
        private set
    @Volatile var lastInitError: String? = null
        private set

    private val modelStorageDir: File
        get() = File(context.filesDir, "litert_models").also { it.mkdirs() }

    private val modelCacheDir: File
        get() = File(context.cacheDir, "litert_cache").also { it.mkdirs() }

    private val npuModelsDir = File("/data/local/tmp")

    private val termuxModelsDir = File("$TERMUX_HOME/litert_models")

    private val npuDispatchLibDir: String?
        get() {
            val candidates = listOf(
                "/system/lib64/agora",
                "$TERMUX_HOME/dispatch_libs",
                "/data/local/tmp/agora",
                "/data/local/tmp",
                context.applicationInfo.nativeLibraryDir,
            )
            return candidates.firstOrNull { dir ->
                File(dir).let { it.isDirectory && it.listFiles()?.any { f -> f.name.startsWith("libLiteRtDispatch") } == true }
            }
        }

    suspend fun initialize(model: DownloadedModelEntry, contextTokens: Int = 0): Boolean {
        return withContext(Dispatchers.IO) {
            idleReleaseJob?.cancel()
            engineMutex.withLock {
            if (currentModelId == model.id && isReady) return@withLock true
            try {
                val modelFile = File(model.filePath)
                if (!modelFile.exists() || modelFile.length() < 1_000_000) {
                    lastInitError = "Model file missing or too small: ${model.filePath}"
                    return@withLock false
                }

                releaseLocked()

                System.gc()
                delay(750.milliseconds)

                val availMem = getAvailableMemoryBytes()
                if (availMem < 512L * 1024 * 1024) {
                    lastInitError = "Not enough available memory (${availMem / (1024 * 1024)}MB free, need 512MB)"
                    return@withLock false
                }

                fun initWithBackend(backend: Backend, maxTokens: Int?): Engine {
                    val config = EngineConfig(
                        modelPath = model.filePath,
                        backend = backend,
                        cacheDir = modelCacheDir.absolutePath,
                        maxNumTokens = maxTokens,
                    )
                    return Engine(config).also { it.initialize() }
                }

                val requestedTokens = if (contextTokens > 0) contextTokens else null
                val isNpuModel = model.filePath.lowercase().let { path ->
                    "g5" in path || "tensor" in path || "npu" in path ||
                    path.startsWith("/data/local/tmp/")
                }
                val dispatchDir = if (isNpuModel) npuDispatchLibDir else null

                // NPU models are NPU-or-nothing by design: no silent GPU/CPU degrade.
                // A real hard failure here is correct behavior, not a bug to paper over.
                fun createEngine(): Engine {
                    if (isNpuModel) {
                        val dir = dispatchDir
                            ?: throw IllegalStateException("No NPU dispatch dir found for NPU model ${model.id} (path=${model.filePath})")
                        return try {
                            initWithBackend(Backend.NPU(dir), requestedTokens).also { currentBackendMode = "NPU" }
                        } catch (e: Exception) {
                            android.util.Log.e("LiteRTEngine", "NPU backend init failed for ${model.id} (dispatchDir=$dir) — no fallback, aborting", e)
                            throw e
                        }
                    }
                    return try {
                        initWithBackend(Backend.GPU(), requestedTokens).also { currentBackendMode = "GPU" }
                    } catch (e: Exception) {
                        android.util.Log.e("LiteRTEngine", "GPU backend init failed, falling back to CPU", e)
                        try {
                            initWithBackend(Backend.CPU(), requestedTokens).also { currentBackendMode = "CPU" }
                        } catch (e2: Exception) {
                            android.util.Log.e("LiteRTEngine", "CPU backend init failed (requestedTokens=$requestedTokens)", e2)
                            if (requestedTokens != null && isContextTokenFailure(e2)) {
                                initWithBackend(Backend.CPU(), null).also { currentBackendMode = "CPU" }
                            } else throw e2
                        }
                    }
                }
                val newEngine = createEngine()

                engine = newEngine
                conversation = newEngine.createConversation(ConversationConfig())
                currentModelId = model.id
                isReady = true
                lastInitError = null
                true
            } catch (e: Exception) {
                val msg = "${e::class.simpleName}: ${e.message ?: "(no message)"}"
                android.util.Log.e("LiteRTEngine", "initialize() failed for model=${model.id} path=${model.filePath} isNpuModel=${model.filePath.lowercase().let { "g5" in it || "tensor" in it || "npu" in it || it.startsWith("/data/local/tmp/") }} dispatchDir=$npuDispatchLibDir", e)
                lastInitError = msg
                isReady = false
                false
            }
            }
        }
    }

    suspend fun chat(
        messages: List<InferenceMessage>,
        systemPrompt: String?,
    ): String = withContext(Dispatchers.IO) {
        idleReleaseJob?.cancel()
        engineMutex.withLock {
        val currentEngine = engine ?: throw IllegalStateException("Engine not initialized")

        val lastUserIndex = messages.indexOfLast { it.role == "user" }
        if (lastUserIndex < 0) throw IllegalStateException("No user message found")

        val sanitizedSystemPrompt = sanitizeForLiteRt(systemPrompt)
        val initialMessages = messages.subList(0, lastUserIndex).map { msg ->
            val sanitized = sanitizeForLiteRt(msg.content) ?: ""
            when (msg.role) {
                "user" -> Message.user(sanitized)
                else -> Message.model(sanitized)
            }
        }
        val config = ConversationConfig(
            systemInstruction = sanitizedSystemPrompt?.let { Contents.of(it) },
            initialMessages = initialMessages,
            samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.8),
        )
        val prev = conversation
        conversation = null
        runCatching { prev?.close() }
        val conv = currentEngine.createConversation(config)
        conversation = conv

        val lastMessage = sanitizeForLiteRt(messages[lastUserIndex].content) ?: ""
        val response = conv.sendMessage(lastMessage)
        stripThinkBlocks(response.toString())
        }
    }

    suspend fun release() {
        withContext(Dispatchers.IO) {
            engineMutex.withLock { releaseLocked() }
        }
    }

    // Must only be called while holding [engineMutex].
    private fun releaseLocked() {
        val convToClose = conversation
        val engineToClose = engine
        conversation = null
        engine = null
        currentModelId = null
        isReady = false
        runCatching { convToClose?.close() }
        runCatching { engineToClose?.close() }
    }

    fun releaseInBackground() {
        idleReleaseJob?.cancel()
        idleReleaseJob = scope.launch { release() }
    }

    fun getDownloadedModels(): List<DownloadedModelEntry> {
        val all = mutableListOf<DownloadedModelEntry>()
        val seenPaths = mutableSetOf<String>()

        fun addModel(id: String, displayName: String, path: String, size: Long) {
            if (path in seenPaths) return
            seenPaths.add(path)
            all.add(DownloadedModelEntry(id = id, displayName = displayName, filePath = path, sizeBytes = size))
        }

        if (modelStorageDir.exists()) {
            for (catalogModel in MODEL_CATALOG) {
                val modelFile = File(File(modelStorageDir, catalogModel.id), catalogModel.fileName)
                if (modelFile.exists()) {
                    addModel(catalogModel.id, catalogModel.displayName, modelFile.absolutePath, modelFile.length())
                }
            }
        }

        for (modelsDir in listOf(termuxModelsDir, modelStorageDir)) {
            if (!modelsDir.exists() || !modelsDir.isDirectory) continue
            modelsDir.walkTopDown()
                .filter { it.isFile && (it.extension == "litertlm" || it.extension == "tflite") && it.absolutePath !in seenPaths }
                .forEach { file ->
                    val parentOk = file.parentFile?.name?.takeIf { it.isNotBlank() && it != modelsDir.name }
                    val id = parentOk ?: file.nameWithoutExtension
                    val tags = mutableListOf<String>()
                    if ("g5" in file.name.lowercase() || "tensor" in file.name.lowercase()) tags.add("npu")
                    val suffix = if (tags.isNotEmpty()) " [${tags.joinToString(", ")}]" else ""
                    addModel(id, id.replace('-', ' ').replace('_', ' ') + suffix, file.absolutePath, file.length())
                }
        }

        if (npuModelsDir.isDirectory) {
            npuModelsDir.listFiles()
                ?.filter { it.isFile && (it.extension == "litertlm" || it.extension == "tflite") && it.absolutePath !in seenPaths }
                ?.sortedByDescending { it.length() }
                ?.forEach { file ->
                    val tags = mutableListOf<String>()
                    if ("g5" in file.name.lowercase() || "tensor" in file.name.lowercase()) tags.add("npu")
                    if ("raw" in file.name.lowercase() || "generic" in file.name.lowercase()) tags.add("cpu")
                    val suffix = if (tags.isNotEmpty()) " [${tags.joinToString(", ")}]" else ""
                    addModel(
                        "npu_${file.nameWithoutExtension}",
                        file.name.removeSuffix(".litertlm").removeSuffix(".tflite") + suffix,
                        file.absolutePath,
                        file.length()
                    )
                }
        }

        return all
    }

    fun getAvailableModels(): List<ModelEntry> = MODEL_CATALOG

    fun startDownload(model: ModelEntry) {
        cancelDownload()
        isDownloading = true
        downloadJob = scope.launch {
            var tempFile: File? = null
            var notificationStarted = false
            try {
                val modelDir = File(modelStorageDir, model.id)
                modelDir.mkdirs()
                val targetFile = File(modelDir, model.fileName)
                tempFile = File(modelDir, "${model.fileName}.tmp")

                val freeSpace = targetFile.parentFile?.usableSpace ?: 0L
                if (freeSpace < model.sizeBytes + 500L * 1024 * 1024) {
                    throw IOException("Not enough disk space")
                }

                val connection = URL(model.downloadUrl).openConnection() as HttpURLConnection
                connection.instanceFollowRedirects = true
                connection.connectTimeout = 30_000
                connection.readTimeout = 60_000
                connection.connect()

                val responseCode = connection.responseCode
                if (responseCode !in 200..299) {
                    connection.disconnect()
                    throw IOException("Download failed: HTTP $responseCode")
                }

                startDownloadNotification()
                notificationStarted = true

                val contentLength = connection.contentLengthLong.takeIf { it > 0 } ?: model.sizeBytes
                val buffer = ByteArray(65536)
                var totalBytesRead = 0L

                connection.inputStream.use { input ->
                    tempFile.outputStream().use { output ->
                        while (true) {
                            ensureActive()
                            val bytesRead = input.read(buffer)
                            if (bytesRead <= 0) break
                            output.write(buffer, 0, bytesRead)
                            totalBytesRead += bytesRead
                            val percent = (totalBytesRead * 100 / contentLength).toInt().coerceIn(1, 100)
                            updateDownloadNotification(percent)
                        }
                    }
                }
                connection.disconnect()

                val downloadedSize = tempFile.length()
                if (downloadedSize < contentLength * 0.95) {
                    tempFile.delete()
                    throw IOException("Download incomplete")
                }

                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
            } catch (_: CancellationException) {
                tempFile?.delete()
            } finally {
                isDownloading = false
                if (notificationStarted) stopDownloadNotification()
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        isDownloading = false
    }

    suspend fun deleteModel(modelId: String) {
        withContext(Dispatchers.IO) {
            idleReleaseJob?.cancelAndJoin()
            idleReleaseJob = null
            if (currentModelId == modelId) release()
            val modelDir = File(modelStorageDir, modelId)
            if (modelDir.exists()) modelDir.deleteRecursively()
        }
    }

    private fun sanitizeForLiteRt(s: String?): String? {
        if (s == null) return null
        if (s.none { it.isSurrogate() }) return s
        return s.filter { !it.isSurrogate() }
    }

    private fun stripThinkBlocks(s: String): String =
        THINK_BLOCK_REGEX.replace(s, "").trim()

    private fun isContextTokenFailure(t: Throwable): Boolean {
        val text = generateSequence(t as Throwable?) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
            .lowercase()
        return listOf("maxnumtokens", "max num tokens", "context", "token", "kv cache").any { it in text }
    }

    private fun getAvailableMemoryBytes(): Long {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val memInfo = android.app.ActivityManager.MemoryInfo()
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            am?.getMemoryInfo(memInfo)
            return memInfo.availMem
        }
        return Runtime.getRuntime().freeMemory()
    }

    private fun startDownloadNotification() {
        context.startService(android.content.Intent(context, ModelDownloadService::class.java))
    }

    private fun updateDownloadNotification(percent: Int) {
        val intent = android.content.Intent(context, ModelDownloadService::class.java).apply {
            action = ModelDownloadService.ACTION_PROGRESS
            putExtra(ModelDownloadService.EXTRA_PROGRESS, percent)
        }
        context.startService(intent)
    }

    private fun stopDownloadNotification() {
        context.stopService(android.content.Intent(context, ModelDownloadService::class.java))
    }

    companion object {
        private const val TERMUX_HOME = "/data/data/com.termux/files/home"
        private val THINK_BLOCK_REGEX = Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL)
    }
}

data class InferenceMessage(
    val role: String,
    val content: String,
)
