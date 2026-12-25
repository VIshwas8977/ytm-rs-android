package com.grapedjuice.ytmrs

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_android_bindings.TrackItem

object ListenBrainzTokenStore {
    private const val PREFS = "ytm_listenbrainz"
    private const val KEY_TOKEN = "lb_user_token"

    fun loadToken(context: Context): String {
        return context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TOKEN, "")
            .orEmpty()
    }

    fun saveToken(context: Context, token: String) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TOKEN, token.trim())
            .apply()
    }
}

object ListenBrainzClient {
    private const val SUBMIT_URL = "https://api.listenbrainz.org/1/submit-listens"
    private const val VALIDATE_URL = "https://api.listenbrainz.org/1/validate-token"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    fun buildSubmitListensPayload(
        listenType: String, // "playing_now" | "single"
        track: TrackItem,
        listenedAtEpochSec: Long? = null,
    ): String {
        val meta = JSONObject().apply {
            put("artist_name", track.artists.ifBlank { "Unknown Artist" })
            put("track_name", track.title)
            track.album?.takeIf { it.isNotBlank() }?.let { put("release_name", it) }
            val info = JSONObject().apply {
                put("media_player", "ytm-rs-android")
                put("submission_client", "ytm-rs-android")
                track.durationSecs?.let { put("duration", it.toInt()) }
            }
            put("additional_info", info)
        }
        val entry = JSONObject().apply {
            if (listenType == "single" && listenedAtEpochSec != null) {
                put("listened_at", listenedAtEpochSec)
            }
            put("track_metadata", meta)
        }
        return JSONObject().apply {
            put("listen_type", listenType)
            put("payload", JSONArray().put(entry))
        }.toString()
    }

    suspend fun submitPlayingNow(token: String, track: TrackItem): Result<Unit> =
        submit("playing_now", token, track, null)

    suspend fun submitListen(token: String, track: TrackItem, listenedAtEpochSec: Long): Result<Unit> =
        submit("single", token, track, listenedAtEpochSec)

    suspend fun validateToken(token: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = token.trim()
            require(trimmed.isNotEmpty()) { "Enter a ListenBrainz user token first" }
            val req = Request.Builder()
                .url(VALIDATE_URL)
                .header("Authorization", "Token $trimmed")
                .get()
                .build()
            YtmApplication.sharedHttpClient.newCall(req).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("ListenBrainz returned HTTP ${resp.code}")
                }
                val json = JSONObject(bodyStr)
                if (!json.optBoolean("valid", false)) {
                    throw IllegalStateException("Invalid ListenBrainz token")
                }
                json.optString("user_name").ifBlank { "Valid token" }
            }
        }
    }

    private suspend fun submit(
        listenType: String,
        token: String,
        track: TrackItem,
        listenedAtEpochSec: Long?,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = token.trim()
            if (trimmed.isEmpty()) return@runCatching
            if (track.title.isBlank()) return@runCatching
            val body = buildSubmitListensPayload(listenType, track, listenedAtEpochSec)
                .toRequestBody(JSON_MEDIA)
            val req = Request.Builder()
                .url(SUBMIT_URL)
                .header("Authorization", "Token $trimmed")
                .post(body)
                .build()
            YtmApplication.sharedHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("ListenBrainz HTTP ${resp.code}")
                }
            }
        }
    }
}
