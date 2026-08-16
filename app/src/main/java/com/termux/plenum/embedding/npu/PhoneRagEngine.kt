package com.termux.plenum.embedding.npu

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PhoneRagEngine(context: Context) {

    private val appContext = context.applicationContext
    private val lock = Any()

    private val dbPath: File
        get() = File(appContext.filesDir, "pocket-rag.db")

    private var database: SQLiteDatabase? = null
    var isReady: Boolean = false
        private set

    fun isAvailable(): Boolean = NpuEmbeddingEngine.isAvailable()

    fun ensureInitialized() {
        synchronized(lock) {
            if (isReady) return
        if (!NpuEmbeddingEngine.isAvailable())
            throw IllegalStateException("NPU embedding engine not available")
            database = SQLiteDatabase.openOrCreateDatabase(dbPath, null)
            database!!.execSQL(SCHEMA)
            isReady = true
        }
    }

    fun isInitialized(): Boolean = isReady

    fun indexText(text: String, title: String, source: String, chunkSize: Int = 1800, overlap: Int = 180): IndexResult {
        ensureInitialized()
        val chunks = chunkText(text, chunkSize, overlap)
        if (chunks.isEmpty()) return IndexResult()

        val embeddings = mutableListOf<FloatArray>()
        for (chunk in chunks) {
            embeddings.add(NpuEmbeddingEngine.embed(chunk) ?: throw IllegalStateException("embedding failed"))
        }

        synchronized(lock) {
            database!!.beginTransaction()
            try {
                if (source.isNotEmpty()) {
                    database!!.delete("chunks", "source = ?", arrayOf(source))
                    database!!.execSQL("INSERT OR REPLACE INTO files(source, full_text, indexed_at) VALUES(?, ?, ?)",
                        arrayOf<Any>(source, text, System.currentTimeMillis()))
                }
                for (i in chunks.indices) {
                    val cv = ContentValues().apply {
                        put("title", title)
                        put("source", source)
                        put("chunk_index", i)
                        put("chunk_count", chunks.size)
                        put("text", chunks[i])
                        put("embedding", floatsToBlob(embeddings[i]))
                        put("created_at", System.currentTimeMillis())
                    }
                    database!!.insertOrThrow("chunks", null, cv)
                }
                database!!.setTransactionSuccessful()
            } finally {
                database!!.endTransaction()
            }
        }
        return IndexResult(chunksIndexed = chunks.size)
    }

    fun search(query: String, topK: Int = 6, minScore: Float = 0.1f, returnFullFiles: Int = 1): SearchResult {
        ensureInitialized()
        val queryVec = NpuEmbeddingEngine.embed(query) ?: throw IllegalStateException("embedding failed")

        val hits = mutableListOf<Triple<Float, String, String>>()
        synchronized(lock) {
            database!!.rawQuery("SELECT source, text, embedding FROM chunks", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val score = cosine(queryVec, blobToFloats(cursor.getBlob(2)))
                    if (score >= minScore) {
                        hits.add(Triple(score, cursor.getString(0), cursor.getString(1)))
                    }
                }
            }
        }
        hits.sortByDescending { it.first }

        val bestHits = hits.take(topK).map { (score, source, chunkText) ->
            ChunkHit(score, source, chunkText)
        }

        val fileResults = if (returnFullFiles > 0) {
            val sourceCounts = bestHits.groupBy { it.source }.mapValues { it.value.size }
            val topSources = sourceCounts.entries.sortedByDescending { it.value }.take(returnFullFiles).map { it.key }
            topSources.mapNotNull { source ->
                val fullText = getFileText(source) ?: return@mapNotNull null
                val sourceScore = bestHits.filter { it.source == source }.maxOf { it.score }
                FileResult(source = source, score = sourceScore, fullText = fullText)
            }
        } else emptyList()

        return SearchResult(chunkHits = bestHits, fileResults = fileResults)
    }

    private fun getFileText(source: String): String? {
        synchronized(lock) {
            database!!.rawQuery("SELECT full_text FROM files WHERE source = ?", arrayOf(source)).use { cursor ->
                if (cursor.moveToFirst()) return cursor.getString(0)
            }
        }
        return null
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

    companion object {
        val SCHEMA = """
            CREATE TABLE IF NOT EXISTS chunks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT,
                source TEXT,
                chunk_index INTEGER,
                chunk_count INTEGER,
                text TEXT NOT NULL,
                embedding BLOB NOT NULL,
                created_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS files (
                source TEXT PRIMARY KEY,
                full_text TEXT NOT NULL,
                indexed_at INTEGER NOT NULL
            );
        """.trimIndent()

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

    data class IndexResult(val chunksIndexed: Int = 0)
    data class ChunkHit(val score: Float, val source: String, val text: String)
    data class FileResult(val source: String, val score: Float, val fullText: String)
    data class SearchResult(val chunkHits: List<ChunkHit>, val fileResults: List<FileResult>)
}
