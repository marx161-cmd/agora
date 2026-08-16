package com.termux.plenum.embedding

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.termux.plenum.embedding.npu.NpuEmbeddingEngine
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DocRagStore(context: Context) {

    private val appContext = context.applicationContext
    private val lock = Any()

    private val dbPath: File
        get() = File(appContext.filesDir, "doc-rag.db")

    private var database: SQLiteDatabase? = null
    var isReady: Boolean = false
        private set

    fun ensureInitialized() {
        synchronized(lock) {
            if (isReady) return
            if (!NpuEmbeddingEngine.isAvailable())
                throw IllegalStateException("NPU embedding engine not available")
            database = SQLiteDatabase.openOrCreateDatabase(dbPath, null)
            for (stmt in SCHEMA_STATEMENTS) {
                database!!.execSQL(stmt)
            }
            isReady = true
        }
    }

    fun indexFile(
        text: String,
        source: String,
        title: String,
        chunkSize: Int = 1800,
        overlap: Int = 180
    ): IndexResult {
        ensureInitialized()
        val chunks = chunkText(text, chunkSize, overlap)
        if (chunks.isEmpty()) return IndexResult()

        val embeddings = mutableListOf<FloatArray>()
        for (chunk in chunks) {
            embeddings.add(NpuEmbeddingEngine.embed(chunk)
                ?: throw IllegalStateException("embedding failed for $source"))
        }

        synchronized(lock) {
            database!!.beginTransaction()
            try {
                database!!.delete("doc_chunks", "source = ?", arrayOf(source))
                database!!.execSQL(
                    "INSERT OR REPLACE INTO doc_files(source, full_text, indexed_at) VALUES(?, ?, ?)",
                    arrayOf<Any>(source, text, System.currentTimeMillis())
                )
                for (i in chunks.indices) {
                    val cv = ContentValues().apply {
                        put("source", source)
                        put("title", title)
                        put("chunk_index", i)
                        put("chunk_count", chunks.size)
                        put("text", chunks[i])
                        put("embedding", floatsToBlob(embeddings[i]))
                        put("created_at", System.currentTimeMillis())
                    }
                    database!!.insertOrThrow("doc_chunks", null, cv)
                }
                database!!.setTransactionSuccessful()
            } finally {
                database!!.endTransaction()
            }
        }
        return IndexResult(chunksIndexed = chunks.size)
    }

    fun indexDirectory(
        path: String,
        recursive: Boolean = true
    ): DirectoryIndexResult {
        ensureInitialized()
        val dir = File(path)
        if (!dir.isDirectory) return DirectoryIndexResult(errors = listOf("Not a directory: $path"))

        val extensions = setOf(
            "txt", "md", "markdown", "rst", "org", "json", "jsonl", "yaml", "yml",
            "toml", "ini", "cfg", "conf", "log", "csv", "tsv", "xml", "html", "htm",
            "css", "js", "ts", "tsx", "jsx", "kt", "java", "py", "sh", "bash", "zsh",
            "fish", "c", "cc", "cpp", "h", "hpp", "rs", "go", "sql"
        )
        val skipDirs = setOf(".git", "node_modules", "build", ".gradle", "__pycache__")

        var filesIndexed = 0
        var chunksIndexed = 0
        val errors = mutableListOf<String>()

        val walk = if (recursive) dir.walkTopDown() else dir.walkTopDown().maxDepth(1)
        for (file in walk) {
            if (!file.isFile) continue
            if (file.parentFile != null && skipDirs.any { d ->
                    file.absolutePath.contains("/$d/") || file.absolutePath.startsWith("$d/")
                }) continue
            val ext = file.extension.lowercase()
            if (ext !in extensions) continue

            try {
                val content = file.readText()
                val source = file.absolutePath
                val title = file.name
                val result = indexFile(content, source, title)
                filesIndexed++
                chunksIndexed += result.chunksIndexed
            } catch (e: Exception) {
                errors.add("${file.absolutePath}: ${e.message}")
            }
        }

        return DirectoryIndexResult(
            filesIndexed = filesIndexed,
            chunksIndexed = chunksIndexed,
            errors = errors
        )
    }

    fun search(
        query: String,
        topK: Int = 10,
        minScore: Float = 0.1f
    ): DocSearchResult {
        ensureInitialized()
        val queryVec = NpuEmbeddingEngine.embed(query)
            ?: throw IllegalStateException("embedding query failed")

        val hits = mutableListOf<ScoredChunk>()
        synchronized(lock) {
            database!!.rawQuery("SELECT source, text, embedding FROM doc_chunks", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val score = cosine(queryVec, blobToFloats(cursor.getBlob(2)))
                    if (score >= minScore) {
                        hits.add(ScoredChunk(
                            score = score,
                            source = cursor.getString(0),
                            text = cursor.getString(1)
                        ))
                    }
                }
            }
        }
        hits.sortByDescending { it.score }

        val bestHits = hits.take(topK)
        val bestSource = bestHits.firstOrNull()?.source ?: return DocSearchResult()

        val bestFileText = getFileText(bestSource)
        return DocSearchResult(
            source = bestSource,
            score = bestHits.first().score,
            fullText = bestFileText ?: "",
            chunks = bestHits.filter { it.source == bestSource }
        )
    }

    private fun getFileText(source: String): String? {
        synchronized(lock) {
            database!!.rawQuery("SELECT full_text FROM doc_files WHERE source = ?", arrayOf(source)).use { cursor ->
                if (cursor.moveToFirst()) return cursor.getString(0)
            }
        }
        return null
    }

    fun getIndexedSources(): List<String> {
        synchronized(lock) {
            val db = database ?: return emptyList()
            val sources = mutableListOf<String>()
            db.rawQuery("SELECT DISTINCT source FROM doc_files ORDER BY source", null).use { cursor ->
                while (cursor.moveToNext()) sources.add(cursor.getString(0))
            }
            return sources
        }
    }

    fun removeSource(source: String) {
        synchronized(lock) {
            database!!.delete("doc_chunks", "source = ?", arrayOf(source))
            database!!.delete("doc_files", "source = ?", arrayOf(source))
        }
    }

    fun removeAll() {
        synchronized(lock) {
            database!!.delete("doc_chunks", null, null)
            database!!.delete("doc_files", null, null)
        }
    }

    fun chunkCount(): Int {
        synchronized(lock) {
            val db = database ?: return 0
            db.rawQuery("SELECT COUNT(*) FROM doc_chunks", null).use { cursor ->
                if (cursor.moveToFirst()) return cursor.getInt(0)
            }
            return 0
        }
    }

    data class IndexResult(val chunksIndexed: Int = 0)
    data class DirectoryIndexResult(
        val filesIndexed: Int = 0,
        val chunksIndexed: Int = 0,
        val errors: List<String> = emptyList()
    )
    data class ScoredChunk(val score: Float, val source: String, val text: String)
    data class DocSearchResult(
        val source: String = "",
        val score: Float = 0f,
        val fullText: String = "",
        val chunks: List<ScoredChunk> = emptyList()
    )

    companion object {
        val SCHEMA_STATEMENTS = listOf(
            """CREATE TABLE IF NOT EXISTS doc_chunks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                source TEXT NOT NULL,
                title TEXT,
                chunk_index INTEGER,
                chunk_count INTEGER,
                text TEXT NOT NULL,
                embedding BLOB NOT NULL,
                created_at INTEGER NOT NULL
            )""",
            """CREATE TABLE IF NOT EXISTS doc_files (
                source TEXT PRIMARY KEY,
                full_text TEXT NOT NULL,
                indexed_at INTEGER NOT NULL
            )""",
            """CREATE INDEX IF NOT EXISTS idx_doc_chunks_source ON doc_chunks(source)"""
        )

        fun floatsToBlob(values: FloatArray): ByteArray {
            val buffer = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (v in values) buffer.putFloat(v)
            return buffer.array()
        }

        fun blobToFloats(blob: ByteArray): FloatArray {
            val buffer = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN)
            val values = FloatArray(blob.size / 4)
            for (i in values.indices) values[i] = buffer.float
            return values
        }

        fun cosine(left: FloatArray, right: FloatArray): Float {
            val n = minOf(left.size, right.size)
            var dot = 0.0
            var leftNorm = 0.0
            var rightNorm = 0.0
            for (i in 0 until n) {
                val a = left[i]; val b = right[i]
                dot += a * b; leftNorm += a * a; rightNorm += b * b
            }
            return if (leftNorm == 0.0 || rightNorm == 0.0) 0f
            else (dot / kotlin.math.sqrt(leftNorm) / kotlin.math.sqrt(rightNorm)).toFloat()
        }
    }

    private fun chunkText(text: String, chunkSize: Int, overlap: Int): List<String> {
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            val end = minOf(text.length, start + chunkSize)
            chunks.add(text.substring(start, end).trim())
            if (end >= text.length) break
            start = kotlin.math.max(end - overlap, start + 1)
        }
        return chunks
    }
}
