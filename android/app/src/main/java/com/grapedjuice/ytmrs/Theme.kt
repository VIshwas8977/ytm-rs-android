package com.grapedjuice.ytmrs

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object YtmPalette {
    val CanvasTopTeal = Color(0xFF102A30)
    val CanvasBase = Color(0xFF040608)
    val Surface = Color(0xFF0F1316)
    val SurfaceElevated = Color(0xFF192024)
    val NavBar = Color(0xFF06080A)
    val MiniPlayer = Color(0xFF111519)
    val RedAccent = Color(0xFFFF0033)
    val CoralAccent = Color(0xFFFF3B3B)
    val TextPrimary = Color(0xFFF5F7F8)
    val TextSecondary = Color(0xFF9BA3AA)
    val Hairline = Color(0x18FFFFFF)
    val GlassChip = Color(0x16FFFFFF)
    val GlassChipBorder = Color(0x22FFFFFF)

    val AtmosphericBackground: Brush = Brush.verticalGradient(
        0.0f to CanvasTopTeal,
        0.34f to Color(0xFF081014),
        0.65f to CanvasBase,
        1.0f to CanvasBase,
    )

    val NowPlayingBackground: Brush = Brush.verticalGradient(
        0.0f to Color(0xFF16353B),
        0.48f to Color(0xFF0B1418),
        1.0f to CanvasBase,
    )
}

@Immutable
data class DynamicGradientPalette(
    val topColor: Color = YtmPalette.CanvasTopTeal,
    val midColor: Color = Color(0xFF081014),
    val accentColor: Color = Color(0xFF16353B),
)

val DefaultGradientPalette = DynamicGradientPalette()

private val YTIMG_REGEX = Regex("^(https?://i\\d?\\.ytimg\\.com/vi(?:_webp)?/[^/]+)/.*")

internal fun highResArtworkUrl(url: String?, targetPx: Int = 1200): String? {
    if (url.isNullOrBlank()) return url
    if (url.contains("googleusercontent.com") || url.contains("ggpht.com")) {
        val eqIdx = url.lastIndexOf('=')
        if (eqIdx > 0) {
            val opts = url.substring(eqIdx + 1)
            val parts = opts.split('-')
            val hasCropFlag = parts.any { it == "p" || it == "c" }
            val hasSquareParam = parts.any { p ->
                p.startsWith("s") && p.drop(1).all(Char::isDigit)
            } || run {
                val w = parts.firstOrNull { it.startsWith("w") }?.drop(1)?.toIntOrNull()
                val h = parts.firstOrNull { it.startsWith("h") }?.drop(1)?.toIntOrNull()
                w != null && w == h
            }
            val keepCrop = hasCropFlag && hasSquareParam
            val base = url.substring(0, eqIdx)
            return "$base=w$targetPx-h$targetPx${if (keepCrop) "-p" else ""}-l95-rj"
        }
        return "$url=w$targetPx-h$targetPx-l95-rj"
    }
    val match = YTIMG_REGEX.matchEntire(url)
    if (match != null) {
        val prefix = match.groupValues[1].replace("/vi_webp/", "/vi/")
        return "$prefix/maxresdefault.jpg"
    }
    return url
}

internal fun artworkCandidateUrls(url: String?, targetPx: Int = 1200): List<String> {
    if (url.isNullOrBlank()) return emptyList()
    val out = mutableListOf<String>()
    highResArtworkUrl(url, targetPx)?.let { out += it }
    val match = YTIMG_REGEX.matchEntire(url)
    if (match != null) {
        val prefix = match.groupValues[1].replace("/vi_webp/", "/vi/")
        out += "$prefix/sddefault.jpg"
        out += "$prefix/hqdefault.jpg"
    }
    out += url
    return out.distinct()
}

private val SongPaletteCache = android.util.LruCache<String, DynamicGradientPalette>(128)

internal fun clearSongPaletteCache() {
    SongPaletteCache.evictAll()
}

@Composable
internal fun rememberSizedImageRequest(url: String?, sizePx: Int): Any? {
    val context = LocalContext.current
    return remember(context, url, sizePx) {
        if (url.isNullOrBlank()) null
        else ImageRequest.Builder(context)
            .data(url)
            .size(sizePx, sizePx)
            .crossfade(true)
            .build()
    }
}

@Composable
internal fun rememberAnimatedSongPalette(thumbnailUrl: String?): DynamicGradientPalette {
    val context = LocalContext.current
    val initial = remember(thumbnailUrl) {
        if (thumbnailUrl.isNullOrBlank()) DefaultGradientPalette
        else SongPaletteCache.get(thumbnailUrl) ?: DefaultGradientPalette
    }
    var target by remember { mutableStateOf(initial) }

    LaunchedEffect(thumbnailUrl) {
        if (thumbnailUrl.isNullOrBlank()) {
            target = DefaultGradientPalette
            return@LaunchedEffect
        }
        SongPaletteCache.get(thumbnailUrl)?.let { cached ->
            target = cached
            return@LaunchedEffect
        }
        val sampleUrl = highResArtworkUrl(thumbnailUrl, 240) ?: thumbnailUrl
        val extracted = withContext(Dispatchers.IO) {
            runCatching {
                val request = ImageRequest.Builder(context)
                    .data(sampleUrl)
                    .size(96, 96)
                    .allowHardware(false)
                    .build()
                val result = context.imageLoader.execute(request) as? SuccessResult
                val bmp = result?.drawable?.toBitmap(width = 48, height = 48)
                if (bmp != null) {
                    extractSongGradientPalette(bmp).also {
                        SongPaletteCache.put(thumbnailUrl, it)
                    }
                } else {
                    DefaultGradientPalette
                }
            }.getOrDefault(DefaultGradientPalette)
        }
        target = extracted
    }

    val top by animateColorAsState(
        targetValue = target.topColor,
        animationSpec = tween(durationMillis = 700),
        label = "song_grad_top",
    )
    val mid by animateColorAsState(
        targetValue = target.midColor,
        animationSpec = tween(durationMillis = 700),
        label = "song_grad_mid",
    )
    val accent by animateColorAsState(
        targetValue = target.accentColor,
        animationSpec = tween(durationMillis = 700),
        label = "song_grad_accent",
    )
    return DynamicGradientPalette(topColor = top, midColor = mid, accentColor = accent)
}

internal fun extractSongGradientPalette(bitmap: Bitmap): DynamicGradientPalette {
    val w = bitmap.width.coerceAtLeast(1)
    val h = bitmap.height.coerceAtLeast(1)
    val scaled = if (w > 48 || h > 48) {
        Bitmap.createScaledBitmap(bitmap, 48, 48, true)
    } else {
        bitmap
    }
    val sw = scaled.width
    val sh = scaled.height
    val pixels = IntArray(sw * sh)
    scaled.getPixels(pixels, 0, sw, 0, 0, sw, sh)
    if (scaled !== bitmap) scaled.recycle()

    val bucketCount = 24
    val bucketWeight = FloatArray(bucketCount)
    val bucketR = FloatArray(bucketCount)
    val bucketG = FloatArray(bucketCount)
    val bucketB = FloatArray(bucketCount)
    var fallbackWeight = 0f
    var fallbackR = 0f
    var fallbackG = 0f
    var fallbackB = 0f

    val hsv = FloatArray(3)
    for (px in pixels) {
        val alpha = (px ushr 24) and 0xFF
        if (alpha < 128) continue
        val r = ((px ushr 16) and 0xFF) / 255f
        val g = ((px ushr 8) and 0xFF) / 255f
        val b = (px and 0xFF) / 255f
        android.graphics.Color.RGBToHSV((r * 255f).toInt(), (g * 255f).toInt(), (b * 255f).toInt(), hsv)
        val hue = hsv[0]
        val sat = hsv[1]
        val value = hsv[2]
        if (value < 0.08f) continue

        fallbackWeight += 1f
        fallbackR += r
        fallbackG += g
        fallbackB += b

        if (sat < 0.14f || (value > 0.96f && sat < 0.22f)) continue
        val weight = (0.25f + sat * 2.0f) * (0.4f + value * 0.8f)
        val bin = ((hue / 360f) * bucketCount).toInt().coerceIn(0, bucketCount - 1)
        bucketWeight[bin] += weight
        bucketR[bin] += r * weight
        bucketG[bin] += g * weight
        bucketB[bin] += b * weight
    }

    var bestBin = -1
    var bestScore = 0f
    for (i in 0 until bucketCount) {
        if (bucketWeight[i] > bestScore) {
            bestScore = bucketWeight[i]
            bestBin = i
        }
    }

    val rawColor = if (bestBin >= 0 && bucketWeight[bestBin] > 0f) {
        val wSum = bucketWeight[bestBin]
        Color(bucketR[bestBin] / wSum, bucketG[bestBin] / wSum, bucketB[bestBin] / wSum)
    } else if (fallbackWeight > 0f) {
        Color(fallbackR / fallbackWeight, fallbackG / fallbackWeight, fallbackB / fallbackWeight)
    } else {
        return DefaultGradientPalette
    }

    val outHsv = FloatArray(3)
    android.graphics.Color.colorToHSV(rawColor.toArgb(), outHsv)
    val hue = outHsv[0]
    val sat = if (bestBin >= 0) outHsv[1].coerceIn(0.32f, 0.78f) else outHsv[1].coerceAtMost(0.18f)

    val topColor = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, if (bestBin >= 0) 0.27f else 0.18f)))
    val accentColor = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, if (bestBin >= 0) 0.36f else 0.22f)))
    val midColor = lerp(topColor, YtmPalette.CanvasBase, 0.62f)
    return DynamicGradientPalette(
        topColor = topColor,
        midColor = midColor,
        accentColor = accentColor,
    )
}

internal val YtmDarkColorScheme = darkColorScheme(
    primary = YtmPalette.RedAccent,
    onPrimary = Color.White,
    background = YtmPalette.CanvasBase,
    surface = YtmPalette.Surface,
    surfaceVariant = YtmPalette.SurfaceElevated,
    onBackground = YtmPalette.TextPrimary,
    onSurface = YtmPalette.TextPrimary,
    onSurfaceVariant = YtmPalette.TextSecondary,
)

internal val YtmLightColorScheme = lightColorScheme(
    primary = YtmPalette.RedAccent,
    onPrimary = Color.White,
    background = Color(0xFFF6F7F9),
    surface = Color.White,
    surfaceVariant = Color(0xFFE9ECEF),
    onBackground = Color(0xFF111315),
    onSurface = Color(0xFF111315),
    onSurfaceVariant = Color(0xFF5A626B),
)

@Composable
internal fun rememberYtmColorScheme(
    themeMode: AppThemeMode,
    dynamicColorEnabled: Boolean,
    amoledBlack: Boolean,
): ColorScheme {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> systemDark
    }
    if (dynamicColorEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val dyn = if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        return if (useDark && amoledBlack) dyn.copy(background = Color.Black, surface = Color(0xFF0A0A0A)) else dyn
    }
    return if (useDark) {
        if (amoledBlack) YtmDarkColorScheme.copy(background = Color.Black) else YtmDarkColorScheme
    } else {
        YtmLightColorScheme
    }
}

internal fun formatPlayCount(plays: ULong?): String? {
    val count = plays?.toDouble() ?: return null
    val label = when {
        count >= 1_000_000_000.0 -> {
            val v = count / 1_000_000_000.0
            if (v >= 10.0) "%.0fB".format(v) else "%.1fB".format(v).removeSuffix(".0B") + "B"
        }
        count >= 1_000_000.0 -> {
            val v = count / 1_000_000.0
            if (v >= 10.0) "%.0fM".format(v) else "%.1fM".format(v)
        }
        count >= 1_000.0 -> "%.0fK".format(count / 1_000.0)
        else -> plays.toString()
    }
    return "$label plays"
}

internal fun formatTrackSecs(totalSecs: Long): String {
    val s = totalSecs.coerceAtLeast(0L)
    val m = s / 60L
    val rem = s % 60L
    return "%d:%02d".format(m, rem)
}

@Composable
internal fun GlassFilterChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) Color.White else YtmPalette.GlassChip)
            .border(
                width = 1.dp,
                color = if (selected) Color.White else YtmPalette.GlassChipBorder,
                shape = shape,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) YtmPalette.CanvasBase else YtmPalette.TextPrimary,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
        )
    }
}
