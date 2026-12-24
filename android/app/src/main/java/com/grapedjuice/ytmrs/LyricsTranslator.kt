package com.grapedjuice.ytmrs

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import uniffi.ytm_android_bindings.LyricsSourceItem
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

@Immutable
data class LyricsEnhancements(
    val translations: Map<Int, String> = emptyMap(),
    val romanizations: Map<Int, String> = emptyMap(),
)

/**
 * Provides English translations and Japanese/Korean romanizations for lyrics ONLY.
 *
 * Priority:
 * 1. Studio translations & romanizations already parsed by ytm-core (TTML / NetEase).
 * 2. Offline deterministic romanization for Korean Hangul (Revised Romanization)
 *    and Japanese Hiragana/Katakana (Hepburn).
 * 3. Free, cookie-free MyMemory translation API cached locally on disk for any
 *    non-English lines (Bengali, Japanese, Korean, Hindi, etc.) lacking English.
 *
 * Never sends user cookies, auth headers, or device telemetry.
 */
object LyricsTranslator {
    private const val TAG = "LyricsTranslator"
    private const val CACHE_DIR = "lyrics_tl_cache"
    private const val MAX_CHUNK_CHARS = 350
    private const val MAX_CACHE_FILES = 150

    fun clearCache(context: Context) {
        runCatching {
            File(context.applicationContext.filesDir, CACHE_DIR).listFiles()?.forEach { it.delete() }
        }
    }

    suspend fun enhanceLyrics(
        context: Context,
        trackId: String?,
        source: LyricsSourceItem,
        wantTranslation: Boolean,
        wantRomanization: Boolean,
    ): LyricsEnhancements = withContext(Dispatchers.IO) {
        if ((!wantTranslation && !wantRomanization) || source.lines.isEmpty()) {
            return@withContext LyricsEnhancements()
        }

        val translations = mutableMapOf<Int, String>()
        val romanizations = mutableMapOf<Int, String>()

        // 1. Seed with studio-provided fields from ytm-core (0ms, highest quality).
        for (i in source.lines.indices) {
            val line = source.lines[i]
            if (line.instrumental || line.text.isBlank()) continue
            if (wantTranslation) {
                line.translationEn?.trim()?.takeIf { it.isNotEmpty() && !it.equals(line.text.trim(), ignoreCase = true) }?.let {
                    translations[i] = it
                }
            }
            if (wantRomanization) {
                line.romanization?.trim()?.takeIf { it.isNotEmpty() && !it.equals(line.text.trim(), ignoreCase = true) }?.let {
                    romanizations[i] = it
                }
            }
        }

        // 2. Offline deterministic romanization for Korean Hangul & Japanese Kana.
        if (wantRomanization) {
            for (i in source.lines.indices) {
                if (romanizations.containsKey(i)) continue
                val line = source.lines[i]
                if (line.instrumental || line.text.isBlank()) continue
                val rom = romanizeIfJaOrKo(line.text)
                if (!rom.isNullOrBlank() && !rom.equals(line.text.trim(), ignoreCase = true)) {
                    romanizations[i] = rom
                }
            }
        }

        // 3. Cached network translation fallback for remaining non-English script lines.
        if (wantTranslation) {
            val pendingIndices = mutableListOf<Int>()
            for (i in source.lines.indices) {
                if (translations.containsKey(i)) continue
                val line = source.lines[i]
                if (line.instrumental || line.text.isBlank()) continue
                if (detectNonLatinLang(line.text) != null) {
                    pendingIndices.add(i)
                }
            }

            if (pendingIndices.isNotEmpty()) {
                val safeId = sanitizeCacheKey(trackId, source.provider)
                val cacheFile = File(File(context.filesDir, CACHE_DIR), "$safeId.json")
                val cachedMap = loadCache(cacheFile)

                val stillMissing = mutableListOf<Int>()
                for (idx in pendingIndices) {
                    val key = source.lines[idx].text.trim()
                    val hit = cachedMap[key]
                    if (!hit.isNullOrBlank()) {
                        translations[idx] = hit
                    } else {
                        stillMissing.add(idx)
                    }
                }

                if (stillMissing.isNotEmpty()) {
                    // Group missing unique texts by detected language so MyMemory gets accurate langpairs.
                    val byLang = linkedMapOf<String, MutableList<Pair<Int, String>>>()
                    for (idx in stillMissing) {
                        val txt = source.lines[idx].text.trim()
                        val lang = detectNonLatinLang(txt) ?: continue
                        byLang.getOrPut(lang) { mutableListOf() }.add(idx to txt)
                    }

                    var cacheDirty = false
                    for ((lang, entries) in byLang) {
                        val uniqueTexts = entries.map { it.second }.distinct()
                        val translatedByText = mutableMapOf<String, String>()
                        val chunks = chunkByLength(uniqueTexts, MAX_CHUNK_CHARS)

                        for (chunk in chunks) {
                            val result = fetchMyMemoryBatch(chunk, lang)
                            if (result != null && result.size == chunk.size) {
                                for (k in chunk.indices) {
                                    val src = chunk[k]
                                    val dst = result[k].trim()
                                    if (dst.isNotEmpty() && !dst.equals(src, ignoreCase = true)) {
                                        translatedByText[src] = dst
                                        cachedMap[src] = dst
                                        cacheDirty = true
                                    }
                                }
                            } else {
                                // Fallback: translate line-by-line only if batch newline count drifted.
                                for (single in chunk) {
                                    val one = fetchMyMemorySingle(single, lang)?.trim()
                                    if (!one.isNullOrEmpty() && !one.equals(single, ignoreCase = true)) {
                                        translatedByText[single] = one
                                        cachedMap[single] = one
                                        cacheDirty = true
                                    }
                                }
                            }
                        }

                        for ((idx, src) in entries) {
                            translatedByText[src]?.let { translations[idx] = it }
                        }
                    }

                    if (cacheDirty) {
                        saveCache(cacheFile, cachedMap)
                    }
                }
            }
        }

        LyricsEnhancements(
            translations = translations,
            romanizations = romanizations,
        )
    }

    private fun chunkByLength(items: List<String>, maxChars: Int): List<List<String>> {
        val result = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        var currentLen = 0
        for (item in items) {
            val clean = item.replace('\n', ' ').trim()
            if (clean.isEmpty()) continue
            val addLen = clean.length + if (current.isEmpty()) 0 else 1
            if (current.isNotEmpty() && currentLen + addLen > maxChars) {
                result.add(current)
                current = mutableListOf()
                currentLen = 0
            }
            current.add(clean)
            currentLen += clean.length + 1
        }
        if (current.isNotEmpty()) result.add(current)
        return result
    }

    private fun fetchMyMemoryBatch(lines: List<String>, srcLang: String): List<String>? {
        if (lines.isEmpty()) return emptyList()
        if (lines.size == 1) {
            val single = fetchMyMemorySingle(lines[0], srcLang) ?: return null
            return listOf(single)
        }
        val joined = lines.joinToString("\n")
        val translated = fetchMyMemorySingle(joined, srcLang) ?: return null
        val split = translated.split('\n').map { it.trim() }
        return if (split.size == lines.size) split else null
    }

    private val httpClient by lazy {
        YtmApplication.sharedHttpClient.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    private fun fetchMyMemorySingle(text: String, srcLang: String): String? {
        return runCatching {
            val encodedQ = URLEncoder.encode(text, "UTF-8")
            val encodedPair = URLEncoder.encode("$srcLang|en", "UTF-8")
            val req = Request.Builder()
                .url("https://api.mymemory.translated.net/get?q=$encodedQ&langpair=$encodedPair")
                .header("User-Agent", "ytm-rs-android/0.4.2")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val json = JSONObject(body)
                val status = json.optInt("responseStatus", 0)
                if (status != 200) return null
                val responseData = json.optJSONObject("responseData") ?: return null
                val translated = responseData.optString("translatedText", "")
                if (translated.isBlank() || translated.startsWith("MYMEMORY WARNING", ignoreCase = true)) {
                    null
                } else {
                    decodeBasicHtmlEntities(translated)
                }
            }
        }.onFailure { err ->
            Log.d(TAG, "Translation request failed ($srcLang|en): ${err.message}")
        }.getOrNull()
    }

    private fun decodeBasicHtmlEntities(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }

    private fun sanitizeCacheKey(trackId: String?, provider: String): String {
        val raw = "${trackId.orEmpty().ifBlank { "unknown" }}_${provider.ifBlank { "src" }}"
        return raw.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
    }

    private fun loadCache(file: File): MutableMap<String, String> {
        val map = mutableMapOf<String, String>()
        if (!file.exists()) return map
        runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val keys = json.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = json.optString(k, "")
                if (v.isNotBlank()) map[k] = v
            }
        }
        return map
    }

    private fun saveCache(file: File, map: Map<String, String>) {
        runCatching {
            val dir = file.parentFile ?: return
            dir.mkdirs()
            val json = JSONObject()
            for ((k, v) in map) {
                if (v.isNotBlank()) json.put(k, v)
            }
            file.writeText(json.toString(), Charsets.UTF_8)
            val files = dir.listFiles() ?: return
            if (files.size > MAX_CACHE_FILES) {
                files.sortedBy { it.lastModified() }
                    .take(files.size - MAX_CACHE_FILES)
                    .forEach { it.delete() }
            }
        }
    }

    /**
     * Detects the dominant non-Latin script in a lyric line and returns a MyMemory ISO code,
     * or null when the line is already Latin/English/punctuation.
     */
    internal fun detectNonLatinLang(text: String): String? {
        val counts = mutableMapOf<String, Int>()
        var hasKana = false
        var hasHangul = false
        var hasCjk = false

        for (ch in text) {
            val code = ch.code
            when (code) {
                in 0x3040..0x30FF, in 0x31F0..0x31FF -> hasKana = true
                in 0xAC00..0xD7AF, in 0x1100..0x11FF, in 0x3130..0x318F -> hasHangul = true
                in 0x4E00..0x9FFF, in 0x3400..0x4DBF -> hasCjk = true
                in 0x0980..0x09FF -> counts["bn"] = (counts["bn"] ?: 0) + 1 // Bengali
                in 0x0900..0x097F -> counts["hi"] = (counts["hi"] ?: 0) + 1 // Devanagari (Hindi)
                in 0x0B80..0x0BFF -> counts["ta"] = (counts["ta"] ?: 0) + 1 // Tamil
                in 0x0C00..0x0C7F -> counts["te"] = (counts["te"] ?: 0) + 1 // Telugu
                in 0x0D00..0x0D7F -> counts["ml"] = (counts["ml"] ?: 0) + 1 // Malayalam
                in 0x0A00..0x0A7F -> counts["pa"] = (counts["pa"] ?: 0) + 1 // Punjabi (Gurmukhi)
                in 0x0A80..0x0AFF -> counts["gu"] = (counts["gu"] ?: 0) + 1 // Gujarati
                in 0x0C80..0x0CFF -> counts["kn"] = (counts["kn"] ?: 0) + 1 // Kannada
                in 0x0600..0x06FF -> counts["ar"] = (counts["ar"] ?: 0) + 1 // Arabic
                in 0x0400..0x04FF -> counts["ru"] = (counts["ru"] ?: 0) + 1 // Cyrillic
                in 0x0E00..0x0E7F -> counts["th"] = (counts["th"] ?: 0) + 1 // Thai
                in 0x0370..0x03FF -> counts["el"] = (counts["el"] ?: 0) + 1 // Greek
                in 0x0590..0x05FF -> counts["he"] = (counts["he"] ?: 0) + 1 // Hebrew
            }
        }

        if (hasHangul) return "ko"
        if (hasKana) return "ja"
        if (hasCjk) return "zh"
        return counts.maxByOrNull { it.value }?.key
    }

    /**
     * Offline deterministic romanization for Korean Hangul and Japanese Hiragana/Katakana.
     * Leaves Kanji untouched (preferring studio TTML/NetEase romanization when available),
     * and returns null if the line has neither Hangul nor Kana.
     */
    internal fun romanizeIfJaOrKo(text: String): String? {
        var hasHangul = false
        var hasKana = false
        for (ch in text) {
            val code = ch.code
            if (code in 0xAC00..0xD7A3) hasHangul = true
            if (code in 0x3041..0x3096 || code in 0x30A1..0x30FA) hasKana = true
            if (hasHangul && hasKana) break
        }
        if (!hasHangul && !hasKana) return null

        val sb = StringBuilder(text.length * 2)
        var i = 0
        var geminate = false
        while (i < text.length) {
            val ch = text[i]
            val code = ch.code

            // Korean Hangul syllable block decomposition (Revised Romanization).
            if (code in 0xAC00..0xD7A3) {
                if (geminate) {
                    geminate = false
                }
                val sIndex = code - 0xAC00
                val cho = sIndex / 588
                val jung = (sIndex % 588) / 28
                val jong = sIndex % 28
                sb.append(HANGUL_CHO[cho])
                sb.append(HANGUL_JUNG[jung])
                sb.append(HANGUL_JONG[jong])
                i++
                continue
            }

            // Normalize Katakana to Hiragana for a single Hepburn table.
            val hira = if (code in 0x30A1..0x30F6) (code - 0x60).toChar() else ch

            // Small tsu (っ / ッ) doubles the next consonant.
            if (hira == 'っ') {
                geminate = true
                i++
                continue
            }

            // Katakana long vowel mark (ー) repeats the previous vowel if present.
            if (ch == 'ー') {
                val last = sb.lastOrNull()
                if (last != null && last in "aeiou") {
                    sb.append(last)
                }
                i++
                continue
            }

            // Try 2-char Kana digraph first (きゃ, しゃ, ちょ, etc.).
            if (i + 1 < text.length) {
                val nextCode = text[i + 1].code
                val nextHira = if (nextCode in 0x30A1..0x30F6) (nextCode - 0x60).toChar() else text[i + 1]
                val digraph = KANA_DIGRAPHS["$hira$nextHira"]
                if (digraph != null) {
                    if (geminate && digraph.isNotEmpty()) {
                        sb.append(geminateConsonant(digraph))
                        geminate = false
                    }
                    sb.append(digraph)
                    i += 2
                    continue
                }
            }

            val mono = KANA_MONO[hira]
            if (mono != null) {
                if (geminate && mono.isNotEmpty()) {
                    sb.append(geminateConsonant(mono))
                    geminate = false
                }
                sb.append(mono)
                i++
                continue
            }

            geminate = false
            sb.append(ch)
            i++
        }

        val out = sb.toString().replace(Regex("\\s{2,}"), " ").trim()
        return out.takeIf { it.isNotEmpty() }
    }

    private fun geminateConsonant(romaji: String): String {
        val c = romaji[0]
        return when {
            romaji.startsWith("ch") -> "t"
            c in "aeiou" -> ""
            else -> c.toString()
        }
    }

    private val HANGUL_CHO = arrayOf(
        "g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s",
        "ss", "", "j", "jj", "ch", "k", "t", "p", "h",
    )

    private val HANGUL_JUNG = arrayOf(
        "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa",
        "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i",
    )

    private val HANGUL_JONG = arrayOf(
        "", "k", "k", "k", "n", "n", "n", "t", "l", "k",
        "m", "l", "l", "l", "p", "l", "m", "p", "p", "t",
        "t", "ng", "t", "t", "k", "t", "p", "t",
    )

    private val KANA_DIGRAPHS = mapOf(
        "きゃ" to "kya", "きゅ" to "kyu", "きょ" to "kyo",
        "しゃ" to "sha", "しゅ" to "shu", "しょ" to "sho",
        "ちゃ" to "cha", "ちゅ" to "chu", "ちょ" to "cho",
        "にゃ" to "nya", "にゅ" to "nyu", "にょ" to "nyo",
        "ひゃ" to "hya", "ひゅ" to "hyu", "ひょ" to "hyo",
        "みゃ" to "mya", "みゅ" to "myu", "みょ" to "myo",
        "りゃ" to "rya", "りゅ" to "ryu", "りょ" to "ryo",
        "ぎゃ" to "gya", "ぎゅ" to "gyu", "ぎょ" to "gyo",
        "じゃ" to "ja", "じゅ" to "ju", "じょ" to "jo",
        "びゃ" to "bya", "びゅ" to "byu", "びょ" to "byo",
        "ぴゃ" to "pya", "ぴゅ" to "pyu", "ぴょ" to "pyo",
        "ふぁ" to "fa", "ふぃ" to "fi", "ふぇ" to "fe", "ふぉ" to "fo",
        "てぃ" to "ti", "でぃ" to "di", "うぃ" to "wi", "うぇ" to "we", "うぉ" to "wo",
        "しぇ" to "she", "じぇ" to "je", "ちぇ" to "che",
    )

    private val KANA_MONO = mapOf(
        'あ' to "a", 'い' to "i", 'う' to "u", 'え' to "e", 'お' to "o",
        'か' to "ka", 'き' to "ki", 'く' to "ku", 'け' to "ke", 'こ' to "ko",
        'さ' to "sa", 'し' to "shi", 'す' to "su", 'せ' to "se", 'そ' to "so",
        'た' to "ta", 'ち' to "chi", 'つ' to "tsu", 'て' to "te", 'と' to "to",
        'な' to "na", 'に' to "ni", 'ぬ' to "nu", 'ね' to "ne", 'の' to "no",
        'は' to "ha", 'ひ' to "hi", 'ふ' to "fu", 'へ' to "he", 'ほ' to "ho",
        'ま' to "ma", 'み' to "mi", 'む' to "mu", 'め' to "me", 'も' to "mo",
        'や' to "ya", 'ゆ' to "yu", 'よ' to "yo",
        'ら' to "ra", 'り' to "ri", 'る' to "ru", 'れ' to "re", 'ろ' to "ro",
        'わ' to "wa", 'ゐ' to "wi", 'ゑ' to "we", 'を' to "o", 'ん' to "n",
        'が' to "ga", 'ぎ' to "gi", 'ぐ' to "gu", 'げ' to "ge", 'ご' to "go",
        'ざ' to "za", 'じ' to "ji", 'ず' to "zu", 'ぜ' to "ze", 'ぞ' to "zo",
        'だ' to "da", 'ぢ' to "ji", 'づ' to "zu", 'で' to "de", 'ど' to "do",
        'ば' to "ba", 'び' to "bi", 'ぶ' to "bu", 'べ' to "be", 'ぼ' to "bo",
        'ぱ' to "pa", 'ぴ' to "pi", 'ぷ' to "pu", 'ぺ' to "pe", 'ぽ' to "po",
        'ぁ' to "a", 'ぃ' to "i", 'ぅ' to "u", 'ぇ' to "e", 'ぉ' to "o",
        'ゃ' to "ya", 'ゅ' to "yu", 'ょ' to "yo", 'ゎ' to "wa",
        'ゔ' to "vu",
    )
}
