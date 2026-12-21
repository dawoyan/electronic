package com.musicintime.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Best-effort embedded album art loader (ID3/whatever tag the file carries), memory
 * cached by [path]. Returns null when the file has no embedded picture — callers
 * fall back to a placeholder icon.
 */
object AlbumArt {
    // LruCache rejects null values, so "checked, no art" is cached as a box holding null.
    private class Slot(val bitmap: Bitmap?)

    private val cache = object : LruCache<String, Slot>(40) {
        override fun sizeOf(key: String, value: Slot) = 1
    }

    suspend fun load(context: Context, path: String): Bitmap? = withContext(Dispatchers.IO) {
        cache.get(path)?.let { return@withContext it.bitmap }

        val bmp = runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, MediaUri.resolve(context, path))
                retriever.embeddedPicture?.let { bytes ->
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            } finally {
                retriever.release()
            }
        }.getOrNull()

        cache.put(path, Slot(bmp))
        bmp
    }
}
