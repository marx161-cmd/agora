package com.termux.plenum.embedding.npu

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.PrintWriter
import java.util.concurrent.TimeUnit

object NpuEmbeddingEngine {

    private val lock = Any()
    @Volatile private var initialized = false
    private var context: Context? = null

    private var workerProcess: Process? = null
    private var workerWriter: PrintWriter? = null
    private var workerReader: BufferedReader? = null

    val MODEL_PATH: String
        get() = firstExisting(
            "$TERMUX_MODELS_DIR/embeddinggemma/model.tflite",
            "/data/local/tmp/embeddinggemma/model.tflite",
        )
    val TOKENIZER_PATH: String
        get() = firstExisting(
            "$TERMUX_MODELS_DIR/embeddinggemma/sentencepiece.model",
            "/data/local/tmp/embeddinggemma/sentencepiece.model",
        )
    const val EXTERNAL_WORKER_PATH = "/data/local/tmp/embeddinggemma/embeddinggemma_npu_probe"
    private const val SYSTEM_WORKER_PATH = "/system/bin/agora/libembeddinggemma_npu_worker.so"
    const val WORKER_NAME = "libembeddinggemma_npu_worker.so"
    const val DISPATCH_LIB = "libLiteRtDispatch_GoogleTensor.so"
    private const val SYSTEM_DISPATCH_DIR = "/system/lib64/agora"
    const val SIGNATURE = "embed_512"
    const val DIMENSIONS = 768
    private const val TERMUX_HOME = "/data/data/com.termux/files/home"
    private const val TERMUX_MODELS_DIR = "$TERMUX_HOME/litert_models"

    fun init(ctx: Context) {
        context = ctx.applicationContext
    }

    fun isAvailable(): Boolean {
        val ctx = context ?: return false
        return File(MODEL_PATH).exists() &&
            File(TOKENIZER_PATH).exists() &&
            File(workerPath(ctx)).canExecute()
    }

    fun embedBatch(texts: List<String>): List<FloatArray?> = texts.map { embed(it) }

    fun embed(text: String): FloatArray? {
        val ctx = context ?: return null
        val input = File.createTempFile("agora-embed-", ".txt", ctx.cacheDir)
        val outputFile = File.createTempFile("agora-embed-", ".json", ctx.cacheDir)
        try {
            input.writeText(text)
            return try {
                embedResident(input)
            } catch (_: Exception) {
                stopWorker()
                embedSubprocess(input, outputFile)
            }
        } finally {
            input.delete()
            outputFile.delete()
        }
    }

    private fun embedResident(input: File): FloatArray? {
        val ctx = context!!
        synchronized(lock) {
            ensureWorker()
            workerWriter!!.println(input.absolutePath)
            workerWriter!!.flush()

            val deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(5)
            var line = workerReader!!.readLine()
            while (line != null && System.currentTimeMillis() < deadline) {
                when {
                    line.startsWith("EMBEDDING_JSON:") ->
                        return parseEmbedding(line.removePrefix("EMBEDDING_JSON:"))
                    line.startsWith("EMBEDDING_ERROR:") ->
                        throw IllegalStateException(line)
                }
                line = workerReader!!.readLine()
            }
            throw IllegalStateException("embedding worker timed out")
        }
    }

    private fun embedSubprocess(input: File, outputFile: File): FloatArray? {
        val ctx = context!!
        val path = workerPath(ctx)
        val dipatchDir = dispatchDir(ctx)

        val builder = ProcessBuilder(
            path,
            "--model_path=$MODEL_PATH",
            "--dispatch_dir=$dipatchDir",
            "--signature=$SIGNATURE",
            "--tokenizer_path=$TOKENIZER_PATH",
            "--text_file=${input.absolutePath}",
            "--output_file=${outputFile.absolutePath}"
        )
        builder.environment()["LD_LIBRARY_PATH"] = dipatchDir
        builder.redirectErrorStream(true)

        val process = builder.start()
        val output = process.inputStream.bufferedReader().use { it.readText().trim() }
        val finished = process.waitFor(5, TimeUnit.MINUTES)
        if (!finished) {
            process.destroyForcibly()
            throw IllegalStateException("embedding worker timed out")
        }
        if (process.exitValue() != 0 || !outputFile.isFile || outputFile.length() == 0L) {
            throw IllegalStateException(
                "embedding worker failed exit=${process.exitValue()} output=${output.takeLast(4096)}"
            )
        }
        return parseEmbedding(outputFile.readText().trim())
    }

    private fun parseEmbedding(jsonLine: String): FloatArray {
        val json = JSONObject(jsonLine)
        val values = json.getJSONArray("embedding")
        val floats = FloatArray(values.length())
        for (i in 0 until values.length()) {
            floats[i] = values.getDouble(i).toFloat()
        }
        return floats
    }

    private fun ensureWorker() {
        val ctx = context!!
        if (workerProcess?.isAlive == true && workerWriter != null && workerReader != null) return
        stopWorker()

        val path = workerPath(ctx)
        val dipatchDir = dispatchDir(ctx)

        val builder = ProcessBuilder(
            path,
            "--model_path=$MODEL_PATH",
            "--dispatch_dir=$dipatchDir",
            "--signature=$SIGNATURE",
            "--tokenizer_path=$TOKENIZER_PATH",
            "--worker"
        )
        builder.environment()["LD_LIBRARY_PATH"] = dipatchDir
        builder.redirectErrorStream(true)

        workerProcess = builder.start()
        workerWriter = PrintWriter(workerProcess!!.outputStream.bufferedWriter())
        workerReader = BufferedReader(InputStreamReader(workerProcess!!.inputStream))

        val deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(5)
        var line = workerReader!!.readLine()
        while (line != null && System.currentTimeMillis() < deadline) {
            if (line.contains("EMBEDDING_READY")) return
            line = workerReader!!.readLine()
        }
        throw IllegalStateException("embedding worker failed to start")
    }

    fun stopWorker() {
        synchronized(lock) {
            runCatching { workerWriter?.close() }
            runCatching { workerReader?.close() }
            workerProcess?.destroyForcibly()
            workerProcess = null
            workerWriter = null
            workerReader = null
        }
    }

    private fun workerPath(ctx: Context): String {
        val libDir = ctx.applicationInfo.nativeLibraryDir
        return File(libDir, WORKER_NAME).takeIf { it.canExecute() }?.absolutePath
            ?: File(SYSTEM_WORKER_PATH).takeIf { it.canExecute() }?.absolutePath
            ?: EXTERNAL_WORKER_PATH
    }

    // This worker runs as a separate spawned process (ProcessBuilder), so it needs the
    // *complete* tachyon toolchain reachable via LD_LIBRARY_PATH — /data/local/tmp/agora has
    // that full set. The APK's own nativeLibraryDir intentionally does NOT bundle
    // libedgetpu_tachyon.google.so and friends (see LiteRTEngine.kt): a JNI-loaded copy from
    // there gets a restricted Android linker namespace that can't resolve their own transitive
    // deps, breaking the in-process Gemma NPU path. Keep this worker off nativeLibraryDir so
    // that fix stays intact.
    private fun dispatchDir(ctx: Context): String =
        firstExistingDir(
            SYSTEM_DISPATCH_DIR,
            "/data/local/tmp/agora",
            "$TERMUX_HOME/dispatch_libs",
            "/data/local/tmp",
            ctx.applicationInfo.nativeLibraryDir,
        )

    private fun firstExisting(vararg paths: String): String =
        paths.firstOrNull { File(it).exists() } ?: paths.first()

    private fun firstExistingDir(vararg paths: String): String =
        paths.firstOrNull { File(it, DISPATCH_LIB).exists() } ?: paths.first()
}
