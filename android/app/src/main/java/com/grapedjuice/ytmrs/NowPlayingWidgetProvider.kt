package com.grapedjuice.ytmrs

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.RemoteViews
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class NowPlayingWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        updateWidgets(context, appWidgetManager, appWidgetIds)
    }

    companion object {
        const val ACTION_WIDGET_PREV = "com.grapedjuice.ytmrs.WIDGET_PREV"
        const val ACTION_WIDGET_TOGGLE = "com.grapedjuice.ytmrs.WIDGET_TOGGLE"
        const val ACTION_WIDGET_NEXT = "com.grapedjuice.ytmrs.WIDGET_NEXT"

        private val ioExecutor = Executors.newSingleThreadExecutor()

        @Volatile
        private var lastTitle: String = ""

        @Volatile
        private var lastArtist: String = ""

        @Volatile
        private var lastArtworkUrl: String? = null

        @Volatile
        private var lastIsPlaying: Boolean = false

        @Volatile
        private var cachedArtworkUrl: String? = null

        @Volatile
        private var cachedArtworkBitmap: Bitmap? = null

        fun updateState(
            context: Context,
            title: String,
            artist: String,
            artworkUrl: String?,
            isPlaying: Boolean,
        ) {
            lastTitle = title
            lastArtist = artist
            lastArtworkUrl = artworkUrl
            lastIsPlaying = isPlaying

            val appContext = context.applicationContext
            val mgr = AppWidgetManager.getInstance(appContext)
            val ids = mgr.getAppWidgetIds(ComponentName(appContext, NowPlayingWidgetProvider::class.java))
            if (ids.isEmpty()) return

            updateWidgets(appContext, mgr, ids)

            if (!artworkUrl.isNullOrBlank() && artworkUrl != cachedArtworkUrl) {
                ioExecutor.execute {
                    val bmp = fetchScaledBitmap(artworkUrl)
                    if (bmp != null) {
                        cachedArtworkUrl = artworkUrl
                        cachedArtworkBitmap = bmp
                        updateWidgets(appContext, mgr, ids)
                    }
                }
            }
        }

        private fun updateWidgets(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
        ) {
            val title = lastTitle.ifBlank { context.getString(R.string.widget_nothing_playing) }
            val artist = lastArtist.ifBlank { context.getString(R.string.app_name) }
            val playIcon = if (lastIsPlaying) {
                android.R.drawable.ic_media_pause
            } else {
                android.R.drawable.ic_media_play
            }

            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPi = PendingIntent.getActivity(
                context,
                100,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val prevPi = serviceActionPendingIntent(context, ACTION_WIDGET_PREV, 101)
            val togglePi = serviceActionPendingIntent(context, ACTION_WIDGET_TOGGLE, 102)
            val nextPi = serviceActionPendingIntent(context, ACTION_WIDGET_NEXT, 103)

            val bmp = if (lastArtworkUrl != null && lastArtworkUrl == cachedArtworkUrl) {
                cachedArtworkBitmap
            } else {
                null
            }

            for (id in appWidgetIds) {
                val views = RemoteViews(context.packageName, R.layout.widget_now_playing).apply {
                    setTextViewText(R.id.widget_title, title)
                    setTextViewText(R.id.widget_artist, artist)
                    setImageViewResource(R.id.widget_play_pause, playIcon)
                    if (bmp != null) {
                        setImageViewBitmap(R.id.widget_cover, bmp)
                    } else {
                        setImageViewResource(R.id.widget_cover, R.mipmap.ic_launcher)
                    }
                    setOnClickPendingIntent(R.id.widget_root, openAppPi)
                    setOnClickPendingIntent(R.id.widget_prev, prevPi)
                    setOnClickPendingIntent(R.id.widget_play_pause, togglePi)
                    setOnClickPendingIntent(R.id.widget_next, nextPi)
                }
                appWidgetManager.updateAppWidget(id, views)
            }
        }

        private fun serviceActionPendingIntent(
            context: Context,
            action: String,
            requestCode: Int,
        ): PendingIntent {
            val intent = Intent(context, PlaybackService::class.java).setAction(action)
            return PendingIntent.getService(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun fetchScaledBitmap(url: String): Bitmap? {
            return runCatching {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 8000
                    instanceFollowRedirects = true
                }
                try {
                    if (conn.responseCode !in 200..299) return@runCatching null
                    val bytes = conn.inputStream.use { it.readBytes() }
                    val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
                    val scaled = Bitmap.createScaledBitmap(raw, 192, 192, true)
                    if (scaled !== raw) raw.recycle()
                    scaled
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        }
    }
}
