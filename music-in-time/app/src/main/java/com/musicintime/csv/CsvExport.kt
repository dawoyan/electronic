package com.musicintime.csv

import android.content.Context
import com.musicintime.data.AppDatabase
import com.musicintime.data.MediaLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream

object CsvExport {

    const val SONGS_HEADER = "file-name,size,genre,song-title,artist"

    /**
     * Exports the MediaStore audio library and refreshes the [LibrarySong] cache
     * from the same query. Returns the number of song rows written.
     */
    suspend fun exportSongs(context: Context, out: OutputStream): Int = withContext(Dispatchers.IO) {
        val db = AppDatabase.get(context)
        val rows = MediaLibrary.query(context)
        val cached = db.librarySongDao().all().associateBy { it.filePath }

        out.bufferedWriter().use { w ->
            w.appendLine(SONGS_HEADER)
            for (r in rows) {
                val genre = r.genre ?: cached[r.filePath]?.genre
                w.appendLine(
                    CsvUtils.encodeRow(
                        listOf(r.filePath, r.size.toString(), genre, r.title, r.artist),
                    ),
                )
            }
        }
        // refresh cache
        MediaLibrary.refresh(context, db)
        rows.size
    }

    const val HEADSET_HEADER = "headset-name,activity,songs"

    /**
     * Exports [BtDeviceMapping] joined with [PlaylistEntry], one row per device:
     *   headset-name,activity,"song1.mp3;song2.mp3;song3.mp3"
     * `activity` is the device's place/activity tag (e.g. "Driving", "Gym") — see
     * [[BtDeviceMapping.activityTag]]; blank when unset. Returns the number of
     * device rows written.
     */
    suspend fun exportHeadsetTied(context: Context, out: OutputStream): Int = withContext(Dispatchers.IO) {
        val db = AppDatabase.get(context)
        val devices = db.btDeviceDao().all()
        out.bufferedWriter().use { w ->
            w.appendLine(HEADSET_HEADER)
            for (d in devices) {
                val songs = db.playlistDao().forDevice(d.macAddress)
                    .sortedBy { it.orderIndex }
                    .joinToString(";") { it.filePath.substringAfterLast('/') }
                // Always quote the semicolon-list cell, per the agreed format.
                val quotedSongs = "\"" + songs.replace("\"", "\"\"") + "\""
                w.appendLine(
                    CsvUtils.encodeField(d.deviceName) + "," +
                        CsvUtils.encodeField(d.activityTag ?: "") + "," + quotedSongs,
                )
            }
        }
        devices.size
    }
}
