package com.musicintime.playback

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File

/**
 * Turns a stored `PlaylistEntry.filePath` into a playable [Uri].
 *
 * A stored value can be:
 *  - a `content://` URI string (picked via SAF — "Add MP3 files" / "Add a folder"),
 *  - a `file://` URI string,
 *  - an absolute filesystem path from `MediaStore.Audio.Media.DATA` (library scan).
 */
object MediaUri {
    fun resolve(context: Context, path: String): Uri {
        // Already a URI (SAF document / tree-child / file): use it verbatim.
        if (path.startsWith("content://") || path.startsWith("file://")) {
            return Uri.parse(path)
        }

        // A DATA path we indexed — prefer the MediaStore content URI so playback
        // works without direct-file-access quirks on scoped storage.
        try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media._ID),
                "${MediaStore.Audio.Media.DATA} = ?",
                arrayOf(path),
                null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    return ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        c.getLong(0),
                    )
                }
            }
        } catch (_: Exception) {
            // fall through
        }
        return Uri.fromFile(File(path))
    }

    /** False only when the song can definitely not be opened any more (deleted/moved). */
    fun exists(context: Context, path: String): Boolean {
        if (!path.startsWith("content://") && !path.startsWith("file://") && File(path).exists()) return true
        return runCatching {
            context.contentResolver.openFileDescriptor(resolve(context, path), "r")?.use { true } ?: false
        }.getOrElse { it is SecurityException } // no permission ≠ deleted
    }

    /** Human-readable name for a stored path/URI, for the Debug Log and UI. */
    fun displayName(path: String): String {
        if (path.startsWith("content://") || path.startsWith("file://")) {
            val last = Uri.parse(path).lastPathSegment ?: path
            return Uri.decode(last).substringAfterLast('/').substringAfterLast(':')
        }
        return path.substringAfterLast('/')
    }
}
