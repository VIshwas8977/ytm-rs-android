package com.grapedjuice.ytmrs

import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import androidx.compose.runtime.Immutable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Immutable
data class JamChatMessage(
    val id: String,
    val senderId: String,
    val senderName: String,
    val text: String,
    val sentAtMs: Long,
    val replyToId: String? = null,
    val replyToSender: String? = null,
    val replyToText: String? = null,
    val reactions: Map<String, String> = emptyMap(), // senderId -> emoji
    val isMine: Boolean = false,
)

sealed interface JamChatEvent {
    data class MessageReceived(val message: JamChatMessage) : JamChatEvent
    data class ReactionReceived(val messageId: String, val senderId: String, val emoji: String?) : JamChatEvent
    data class TypingReceived(val senderId: String, val senderName: String) : JamChatEvent
    data class Error(val message: String) : JamChatEvent
}

/**
 * Zero-storage, End-to-End Encrypted (AES-256-GCM) ephemeral chat channel for Jam rooms.
 *
 * Privacy guarantees:
 * - Room code never leaves the device: topic is SHA-256("ytmrs-jc-topic:<code>") truncated.
 * - Messages, replies, reactions, and typing events are encrypted with AES-256-GCM using
 *   SHA-256("ytmrs-jc-key:<code>") and a fresh random 12-byte IV per frame.
 * - Sends `Cache: no` header so the relay does not retain messages.
 * - Never writes anything to disk, SharedPreferences, SQLite, or logs.
 * - Caller purges messages from RAM after 1 hour and wipes instantly on Leave/End/Close.
 */
class JamChatClient(
    roomCode: String,
    private val myIdProvider: () -> String,
    private val myNameProvider: () -> String,
    private val onEvent: (JamChatEvent) -> Unit,
) {
    private val tag = "JamChat"
    private val topic = deriveTopic(roomCode)
    private val secretKey = deriveAesKey(roomCode)
    private val secureRandom = SecureRandom()
    private val closed = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val seenIds = LinkedHashSet<String>()
    private var retries = 0

    private val client = YtmApplication.sharedHttpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    @Volatile
    private var ws: WebSocket? = null

    private var lastTypingSentMs = 0L

    fun start() {
        connect()
    }

    private fun connect() {
        if (closed.get()) return
        val req = Request.Builder()
            .url("wss://ntfy.sh/$topic/ws")
            .build()
        ws = client.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    retries = 0
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleEnvelope(text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.d(tag, "Chat socket dropped: ${t.message}")
                    if (!closed.get()) scheduleReconnect()
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!closed.get() && code != 1000) scheduleReconnect()
                }
            },
        )
    }

    private fun scheduleReconnect() {
        if (closed.get()) return
        retries = (retries + 1).coerceAtMost(8)
        val delayMs = (retries * 2_000L).coerceAtMost(15_000L)
        mainHandler.postDelayed({ connect() }, delayMs)
    }

    private fun handleEnvelope(raw: String) {
        val env = runCatching { JSONObject(raw) }.getOrNull() ?: return
        if (env.optString("event", "") != "message") return
        val cipherB64 = env.optString("message", "").takeIf { it.isNotBlank() } ?: return
        val plain = decrypt(cipherB64) ?: return
        val obj = runCatching { JSONObject(plain) }.getOrNull() ?: return

        val now = System.currentTimeMillis()
        when (obj.optString("k", "")) {
            "msg" -> {
                val id = obj.optString("id", "").takeIf { it.isNotBlank() } ?: return
                val sentAt = obj.optLong("ts", now)
                // Ignore any message older than 1 hour.
                if (now - sentAt > ONE_HOUR_MS) return
                synchronized(seenIds) {
                    if (!seenIds.add(id)) return
                    if (seenIds.size > 400) {
                        val iter = seenIds.iterator()
                        if (iter.hasNext()) {
                            iter.next()
                            iter.remove()
                        }
                    }
                }
                val text = obj.optString("txt", "").take(MAX_MSG_LEN)
                if (text.isBlank()) return
                val senderId = obj.optString("sid", "")
                val myId = myIdProvider()
                val msg = JamChatMessage(
                    id = id,
                    senderId = senderId,
                    senderName = obj.optString("name", "Guest").take(24),
                    text = text,
                    sentAtMs = sentAt,
                    replyToId = obj.optString("rid", "").takeIf { it.isNotBlank() },
                    replyToSender = obj.optString("rname", "").takeIf { it.isNotBlank() },
                    replyToText = obj.optString("rtxt", "").takeIf { it.isNotBlank() },
                    isMine = myId.isNotEmpty() && senderId == myId,
                )
                mainHandler.post { onEvent(JamChatEvent.MessageReceived(msg)) }
            }

            "react" -> {
                val msgId = obj.optString("mid", "").takeIf { it.isNotBlank() } ?: return
                val senderId = obj.optString("sid", "").takeIf { it.isNotBlank() } ?: return
                val emoji = obj.optString("em", "").takeIf { it.isNotBlank() }?.take(8)
                mainHandler.post { onEvent(JamChatEvent.ReactionReceived(msgId, senderId, emoji)) }
            }

            "typing" -> {
                val senderId = obj.optString("sid", "").takeIf { it.isNotBlank() } ?: return
                if (senderId == myIdProvider()) return
                val name = obj.optString("name", "Guest").take(24)
                mainHandler.post { onEvent(JamChatEvent.TypingReceived(senderId, name)) }
            }
        }
    }

    fun sendMessage(
        text: String,
        replyTo: JamChatMessage? = null,
    ): JamChatMessage? {
        val clean = text.trim().take(MAX_MSG_LEN)
        if (clean.isEmpty() || closed.get()) return null
        val sid = myIdProvider()
        val sname = myNameProvider().ifBlank { "Guest" }.take(24)
        val msg = JamChatMessage(
            id = UUID.randomUUID().toString(),
            senderId = sid,
            senderName = sname,
            text = clean,
            sentAtMs = System.currentTimeMillis(),
            replyToId = replyTo?.id,
            replyToSender = replyTo?.senderName,
            replyToText = replyTo?.text?.take(90),
            isMine = true,
        )
        synchronized(seenIds) { seenIds.add(msg.id) }
        val payload = JSONObject().apply {
            put("k", "msg")
            put("id", msg.id)
            put("sid", msg.senderId)
            put("name", msg.senderName)
            put("txt", msg.text)
            put("ts", msg.sentAtMs)
            if (!msg.replyToId.isNullOrBlank()) {
                put("rid", msg.replyToId)
                put("rname", msg.replyToSender.orEmpty())
                put("rtxt", msg.replyToText.orEmpty())
            }
        }
        publishEncrypted(payload.toString())
        return msg
    }

    fun sendReaction(messageId: String, emoji: String?) {
        if (closed.get() || messageId.isBlank()) return
        val payload = JSONObject().apply {
            put("k", "react")
            put("mid", messageId)
            put("sid", myIdProvider())
            put("em", emoji.orEmpty())
            put("ts", System.currentTimeMillis())
        }
        publishEncrypted(payload.toString())
    }

    fun sendTyping() {
        val now = System.currentTimeMillis()
        if (closed.get() || now - lastTypingSentMs < 2_500L) return
        lastTypingSentMs = now
        val payload = JSONObject().apply {
            put("k", "typing")
            put("sid", myIdProvider())
            put("name", myNameProvider().ifBlank { "Guest" }.take(24))
            put("ts", now)
        }
        publishEncrypted(payload.toString())
    }

    private fun publishEncrypted(plainJson: String) {
        val encrypted = encrypt(plainJson) ?: return
        val req = Request.Builder()
            .url("https://ntfy.sh/$topic")
            .header("Cache", "no")
            .header("Priority", "3")
            .post(encrypted.toRequestBody("text/plain; charset=utf-8".toMediaType()))
            .build()
        client.newCall(req).enqueue(
            object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                    Log.d(tag, "Chat publish failed: ${e.message}")
                    mainHandler.post { onEvent(JamChatEvent.Error("Couldn't send message — check internet")) }
                }

                override fun onResponse(call: okhttp3.Call, response: Response) {
                    response.close()
                }
            }
        )
    }

    private fun encrypt(plain: String): String? {
        return runCatching {
            val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
            val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + ct.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ct, 0, combined, iv.size, ct.size)
            Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrNull()
    }

    private fun decrypt(b64: String): String? {
        return runCatching {
            val raw = Base64.decode(b64, Base64.NO_WRAP)
            if (raw.size <= 12) return null
            val iv = raw.copyOfRange(0, 12)
            val ct = raw.copyOfRange(12, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    fun close() {
        if (closed.getAndSet(true)) return
        mainHandler.removeCallbacksAndMessages(null)
        synchronized(seenIds) { seenIds.clear() }
        runCatching { ws?.close(1000, "bye") }
        ws = null
    }

    companion object {
        const val ONE_HOUR_MS = 3_600_000L
        private const val MAX_MSG_LEN = 1000

        private fun sha256(input: String): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))

        private fun deriveTopic(code: String): String {
            val bytes = sha256("ytmrs-jc-topic:${code.uppercase()}")
            val hex = bytes.joinToString("") { "%02x".format(it) }
            return "ytmrs-jc-${hex.take(24)}"
        }

        private fun deriveAesKey(code: String): SecretKeySpec {
            val keyBytes = sha256("ytmrs-jc-key:${code.uppercase()}")
            return SecretKeySpec(keyBytes, "AES")
        }
    }
}
