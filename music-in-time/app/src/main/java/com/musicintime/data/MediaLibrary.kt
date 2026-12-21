package com.musicintime.data

import android.content.Context
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Builds/refreshes the [LibrarySong] cache from MediaStore.Audio (never raw
 * filesystem walking).
 */
object MediaLibrary {

    data class Row(
        val filePath: String,
        val size: Long,
        val dateAddedSeconds: Long,
        val genre: String?,
        val title: String?,
        val artist: String?,
    )

    suspend fun query(context: Context): List<Row> = withContext(Dispatchers.IO) {
        val out = ArrayList<Row>()
        val hasGenreColumn = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val projection = buildList {
            add(MediaStore.Audio.Media.DATA)
            add(MediaStore.Audio.Media.SIZE)
            add(MediaStore.Audio.Media.DATE_ADDED)
            add(MediaStore.Audio.Media.TITLE)
            add(MediaStore.Audio.Media.ARTIST)
            if (hasGenreColumn) add(MediaStore.Audio.Media.GENRE)
        }.toTypedArray()

        // Everything that isn't a system sound. MediaStore flags Download-folder
        // MP3s as IS_MUSIC = 0, so filtering on IS_MUSIC would hide them.
        val selection = "${MediaStore.Audio.Media.IS_RINGTONE} = 0 AND " +
            "${MediaStore.Audio.Media.IS_NOTIFICATION} = 0 AND " +
            "${MediaStore.Audio.Media.IS_ALARM} = 0"
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            null,
            MediaStore.Audio.Media.TITLE + " ASC",
        )?.use { c ->
            val dataIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val sizeIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val dateAddedIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val titleIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistIdx = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val genreIdx = if (hasGenreColumn) {
                c.getColumnIndex(MediaStore.Audio.Media.GENRE)
            } else {
                -1
            }
            while (c.moveToNext()) {
                val path = c.getString(dataIdx) ?: continue
                out.add(
                    Row(
                        filePath = path,
                        size = c.getLong(sizeIdx),
                        dateAddedSeconds = c.getLong(dateAddedIdx),
                        genre = TextFix.tag(if (genreIdx >= 0) c.getString(genreIdx) else null),
                        title = TextFix.tag(c.getString(titleIdx)),
                        artist = TextFix.tag(c.getString(artistIdx)),
                    ),
                )
            }
        }
        out
    }

    /** Refreshes the Room cache; genres already present in the cache are preserved. */
    suspend fun refresh(context: Context, db: AppDatabase): Int {
        val rows = query(context)
        val dao = db.librarySongDao()
        val existing = dao.all().associateBy { it.filePath }
        val songs = rows.map { r ->
            val cached = existing[r.filePath]
            LibrarySong(
                filePath = r.filePath,
                size = r.size,
                dateAddedSeconds = r.dateAddedSeconds,
                // Once a song is in the cache, its genre is owned by the user
                // (in-app editor / CSV import); MediaStore's genre only seeds new rows.
                genre = if (cached != null) cached.genre else r.genre,
                title = r.title,
                artist = r.artist,
                rating = cached?.rating ?: 0,
            )
        }
        dao.upsertAll(songs)
        if (songs.isNotEmpty()) dao.deleteMissing(songs.map { it.filePath })
        return songs.size
    }
}
