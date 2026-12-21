package com.musicintime.playback

import android.content.Context
import com.musicintime.data.AppDatabase
import com.musicintime.data.LibrarySong

/**
 * Sets a song's genre, creating a [LibrarySong] row if the song isn't in the
 * library cache yet (an "orphan" queue entry — e.g. a file picked from a folder
 * that MediaStore hasn't indexed). Once it has a row it shows up in
 * Settings → Edit song genres and in the Genres list.
 */
object SongGenre {
    /**
     * Every genre name known to the app: ones actually assigned to a song, plus any
     * pre-created via Settings → Add genre (see [[Genre]]) that no song uses yet —
     * merged so a brand-new genre is immediately selectable everywhere (song genre
     * picker, device tags, GPS place rules) before any song is tagged with it.
     */
    suspend fun allKnownGenres(context: Context): List<String> {
        val db = AppDatabase.get(context)
        return (db.librarySongDao().distinctGenres() + db.genreDao().all())
            .distinct()
            .sorted()
    }

    suspend fun set(context: Context, filePath: String, genre: String?) {
        val db = AppDatabase.get(context)
        val dao = db.librarySongDao()
        val existing = dao.byPath(filePath)
        if (existing != null) {
            dao.updateGenre(filePath, genre)
        } else {
            dao.upsertAll(
                listOf(
                    LibrarySong(
                        filePath = filePath,
                        size = 0,
                        genre = genre,
                        title = MediaUri.displayName(filePath),
                        artist = null,
                    ),
                ),
            )
        }
        GenreShortcuts.refresh(context, db)
    }
}
