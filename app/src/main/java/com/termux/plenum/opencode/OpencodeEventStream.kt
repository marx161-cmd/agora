package com.termux.plenum.opencode

import com.termux.plenum.api.HttpClient
import com.termux.plenum.util.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class OpencodeEventStream(private val client: OpencodeClient) {
    fun events(): Flow<OpencodeEvent> = callbackFlow {
        var activeCall: okhttp3.Call? = null
        val job = launch(Dispatchers.IO) {
            var delayMs = 1000L
            while (isActive) {
                try {
                    val call = HttpClient.client.newCall(client.eventRequest())
                    activeCall = call
                    call.execute().use { response ->
                        if (response.code == 401 || response.code == 403) {
                            trySend(OpencodeEvent("connection.auth_error"))
                            return@launch
                        }
                        if (!response.isSuccessful) throw java.io.IOException("SSE HTTP ${response.code}")
                        delayMs = 1000L
                        val source = response.body?.source() ?: throw java.io.IOException("SSE response had no body")
                        OpencodeSseParser.parse(source) { trySend(it) }
                    }
                } catch (e: Exception) {
                    if (!isActive) break
                    DebugLog.e("OpencodeEventStream", "SSE disconnected; retrying", e)
                    delay(delayMs)
                    delayMs = (delayMs * 2).coerceAtMost(15000L)
                } finally {
                    activeCall = null
                }
            }
        }
        awaitClose {
            job.cancel()
            activeCall?.cancel()
        }
    }
}
