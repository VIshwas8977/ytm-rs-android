package com.grapedjuice.ytmrs

import android.content.Context
import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import uniffi.ytm_android_bindings.CardItem

@Immutable
data class HomeCdPlaylist(
    val id: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val isAlbum: Boolean = false,
) {
    fun toCardItem(): CardItem = CardItem(
        id = id,
        kind = if (isAlbum) {
            uniffi.ytm_android_bindings.CardKind.ALBUM
        } else {
            uniffi.ytm_android_bindings.CardKind.PLAYLIST
        },
        title = title,
        subtitle = subtitle,
        thumbnailUrl = thumbnailUrl,
        isRound = false,
        song = null,
    )
}

internal class HomeCollectionsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadCdDeck(): List<HomeCdPlaylist> {
        val raw = prefs.getString(KEY_CD_DECK, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val seen = HashSet<String>(arr.length())
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                    if (!seen.add(id)) continue
                    add(
                        HomeCdPlaylist(
                            id = id,
                            title = obj.optString("title", "Playlist"),
                            subtitle = obj.optString("subtitle", ""),
                            thumbnailUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                            isAlbum = obj.optBoolean("isAlbum", false) ||
                                id.startsWith("MPREb_") ||
                                id.startsWith("OLAK"),
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveCdDeck(items: List<HomeCdPlaylist>) {
        val arr = JSONArray()
        items
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id }
            .forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("title", item.title)
                        put("subtitle", item.subtitle)
                        put("thumbnailUrl", item.thumbnailUrl ?: "")
                        put("isAlbum", item.isAlbum)
                    }
                )
            }
        prefs.edit().putString(KEY_CD_DECK, arr.toString()).apply()
    }

    fun loadPinnedIds(): Set<String> {
        return prefs.getStringSet(KEY_PINNED_IDS, emptySet())?.toSet() ?: emptySet()
    }

    fun savePinnedIds(ids: Set<String>) {
        prefs.edit().putStringSet(KEY_PINNED_IDS, ids.toSet()).apply()
    }

    companion object {
        private const val PREFS_NAME = "ytm_home_collections"
        private const val KEY_CD_DECK = "cd_deck_v1"
        private const val KEY_PINNED_IDS = "pinned_speed_dial_ids"
    }
}
