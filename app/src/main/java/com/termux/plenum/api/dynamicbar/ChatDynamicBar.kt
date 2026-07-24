package com.termux.plenum.api.dynamicbar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pushes Agora's current conversation to crDroid's dynamic bar pill.
 * Receives user input from the pill and routes it to the active chat.
 *
 * Usage:
 *   // In ChatViewModel after each message:
 *   ChatDynamicBar.push(context, messages, isActive)
 *
 *   // Reply callback:
 *   ChatDynamicBar.onInputReceived = { text -> viewModel.handleSend(text) }
 */
object ChatDynamicBar {

    const val ACTION_CHAT = "axdynamicbar.intent.action.CHAT"
    const val ACTION_CHAT_INPUT = "axdynamicbar.intent.action.CHAT_INPUT"
    const val ACTION_CHAT_DISMISS = "axdynamicbar.intent.action.CHAT_DISMISS"
    const val EXTRA_MESSAGES = "messages"
    const val EXTRA_IS_ACTIVE = "isActive"
    const val EXTRA_INPUT_TEXT = "input_text"

    /** The dynamic bar pill lives in crDroid's SystemUI, which registers its receiver
     *  there (ChatIslandManager). Broadcasts must target that package — pinning them to
     *  our own package means SystemUI never sees them. */
    private const val SYSTEMUI_PACKAGE = "com.android.systemui"

    var onInputReceived: ((String) -> Unit)? = null

    data class ChatMsg(
        val content: String,
        val isFromUser: Boolean,
        val timestamp: Long = System.currentTimeMillis(),
    )

    /** Push current conversation to the dynamic bar pill */
    fun push(context: Context, messages: List<ChatMsg>, isActive: Boolean = true) {
        val json = JSONArray()
        messages.forEach { msg ->
            json.put(
                JSONObject().apply {
                    put("text", msg.content)
                    put("isUser", msg.isFromUser)
                    put("timestamp", msg.timestamp)
                }
            )
        }

        Intent(ACTION_CHAT).apply {
            putExtra(EXTRA_MESSAGES, json.toString())
            putExtra(EXTRA_IS_ACTIVE, isActive)
            `package` = SYSTEMUI_PACKAGE
            context.sendBroadcast(this)
        }
    }

    /** Dismiss the chat pill */
    fun dismiss(context: Context) {
        Intent(ACTION_CHAT_DISMISS).apply {
            `package` = SYSTEMUI_PACKAGE
            context.sendBroadcast(this)
        }
    }

    /** Creates a BroadcastReceiver that listens for user input from the pill */
    fun createInputReceiver(): BroadcastReceiver {
        return object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (ACTION_CHAT_INPUT != intent.action) return
                val text = intent.getStringExtra(EXTRA_INPUT_TEXT) ?: return
                onInputReceived?.invoke(text)
            }
        }
    }

    /** Register the input receiver with the given context */
    fun register(context: Context, receiver: BroadcastReceiver) {
        val filter = IntentFilter(ACTION_CHAT_INPUT)
        context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
    }
}
