package com.musicintime.playback

import android.content.Context
import android.net.Uri
import android.os.Build
import com.musicintime.data.AppDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Permanently deletes an audio file from the device, plus the DB rows that
 * reference it (every device's queue, the library cache). On API 30+, deleting a
 * `content://` MediaStore item needs the system's own confirmation
 * (`MediaStore.createDeleteRequest`, a `PendingIntent` the caller must launch via
 * `ActivityResultContracts.StartIntentSenderForRequest` — see
 * [[NowPlayingFragment]] / [[GenreEditorActivity]] for the launcher); below that,
 * or for a non-`content://` path, [deleteDirect] deletes immediately.
 */
object FileDelete {
    fun resolveUri(context: Context, filePath: String): Uri = MediaUri.resolve(context, filePath)

    fun needsSystemConfirmation(uri: Uri): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && uri.scheme == "content"

    suspend fun deleteDirect(context: Context, filePath: String, uri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            val viaResolver = runCatching { context.contentResolver.delete(uri, null, null) > 0 }.getOrDefault(false)
            viaResolver || runCatching {
                if (filePath.startsWith("content://") || filePath.startsWith("file://")) {
                    false
                } else {
                    File(filePath).delete()
                }
            }.getOrDefault(false)
        }

    /** Removes the DB rows for a file that's been deleted from storage. */
    suspend fun cleanUpDb(context: Context, filePath: String) = withContext(Dispatchers.IO) {
        val db = AppDatabase.get(context)
        db.playlistDao().deleteEverywhere(filePath)
        db.collectionDao().removeSongEverywhere(filePath)
        db.librarySongDao().delete(filePath)
        // Also drop it from the player that is already loaded, else it stays in the
        // live queue and plays as silence when its turn comes.
        com.musicintime.service.PlaybackService.removeFromLive(context, filePath, mac = null)
    }
}
