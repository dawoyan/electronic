package com.musicintime.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface BtDeviceDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(mapping: BtDeviceMapping)

    @Query("SELECT * FROM BtDeviceMapping WHERE macAddress = :mac LIMIT 1")
    suspend fun byMac(mac: String): BtDeviceMapping?

    @Query("SELECT * FROM BtDeviceMapping WHERE deviceName = :name LIMIT 1")
    suspend fun byName(name: String): BtDeviceMapping?

    @Query("SELECT * FROM BtDeviceMapping ORDER BY deviceName")
    suspend fun all(): List<BtDeviceMapping>

    @Query("DELETE FROM BtDeviceMapping WHERE macAddress = :mac")
    suspend fun delete(mac: String)
}

@Dao
interface PlaceRuleDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: PlaceRule): Long

    @Query("SELECT * FROM PlaceRule ORDER BY name")
    suspend fun all(): List<PlaceRule>

    @Query("SELECT * FROM PlaceRule WHERE enabled = 1")
    suspend fun enabled(): List<PlaceRule>

    @Query("DELETE FROM PlaceRule WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
abstract class CollectionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsert(collection: Collection): Long

    @Query("SELECT * FROM Collection ORDER BY name")
    abstract suspend fun all(): List<Collection>

    @Query("SELECT COUNT(*) FROM Collection")
    abstract suspend fun count(): Int

    @Query("UPDATE Collection SET name = :name WHERE id = :id")
    abstract suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM Collection WHERE id = :id")
    abstract suspend fun deleteCollection(id: Long)

    @Query("DELETE FROM CollectionEntry WHERE collectionId = :id")
    abstract suspend fun clearEntries(id: Long)

    @Transaction
    open suspend fun delete(id: Long) {
        clearEntries(id)
        deleteCollection(id)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun addSong(entry: CollectionEntry)

    @Query("DELETE FROM CollectionEntry WHERE collectionId = :collectionId AND filePath = :filePath")
    abstract suspend fun removeSong(collectionId: Long, filePath: String)

    @Query("DELETE FROM CollectionEntry WHERE filePath = :filePath")
    abstract suspend fun removeSongEverywhere(filePath: String)

    @Query("SELECT filePath FROM CollectionEntry WHERE collectionId = :collectionId")
    abstract suspend fun songPaths(collectionId: Long): List<String>

    @Query("SELECT COUNT(*) FROM CollectionEntry WHERE collectionId = :collectionId")
    abstract suspend fun songCount(collectionId: Long): Int
}

@Dao
interface GenreDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun upsert(genre: Genre)

    @Query("SELECT name FROM Genre ORDER BY name")
    suspend fun all(): List<String>

    @Query("DELETE FROM Genre WHERE name = :name")
    suspend fun delete(name: String)
}

@Dao
abstract class PlaylistDao {
    @Query("SELECT * FROM PlaylistEntry WHERE btMac = :mac ORDER BY orderIndex")
    abstract suspend fun forDevice(mac: String): List<PlaylistEntry>

    @Query("SELECT * FROM PlaylistEntry WHERE btMac = :mac ORDER BY orderIndex")
    abstract fun forDeviceFlow(mac: String): Flow<List<PlaylistEntry>>

    @Query("SELECT COALESCE(MAX(orderIndex), -1) FROM PlaylistEntry WHERE btMac = :mac")
    abstract suspend fun maxOrderIndex(mac: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insert(entry: PlaylistEntry)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertAll(entries: List<PlaylistEntry>)

    @Query("DELETE FROM PlaylistEntry WHERE btMac = :mac AND filePath = :filePath")
    abstract suspend fun delete(mac: String, filePath: String)

    @Query("DELETE FROM PlaylistEntry WHERE btMac = :mac")
    abstract suspend fun clearDevice(mac: String)

    /** Removes a file from every device's queue — used after permanently deleting it from the phone. */
    @Query("DELETE FROM PlaylistEntry WHERE filePath = :filePath")
    abstract suspend fun deleteEverywhere(filePath: String)

    @Query("UPDATE PlaylistEntry SET btMac = :newMac WHERE btMac = :oldMac")
    abstract suspend fun rekey(oldMac: String, newMac: String)

    @Query(
        "SELECT DISTINCT filePath FROM PlaylistEntry " +
            "WHERE filePath LIKE 'content://%' OR filePath LIKE 'file://%'",
    )
    abstract suspend fun uriEntries(): List<String>

    @Query("UPDATE OR IGNORE PlaylistEntry SET filePath = :newPath WHERE filePath = :oldPath")
    abstract suspend fun repath(oldPath: String, newPath: String)

    @Transaction
    open suspend fun replaceDevice(mac: String, filePaths: List<String>) {
        clearDevice(mac)
        insertAll(filePaths.mapIndexed { i, p -> PlaylistEntry(mac, p, i) })
    }
}

@Dao
interface PlaybackStateDao {
    @Query("SELECT * FROM PlaybackState WHERE btMac = :mac LIMIT 1")
    suspend fun forDevice(mac: String): PlaybackState?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: PlaybackState)

    @Query("SELECT * FROM PlaybackState ORDER BY btMac")
    suspend fun all(): List<PlaybackState>

    @Query("UPDATE PlaybackState SET btMac = :newMac WHERE btMac = :oldMac")
    suspend fun rekey(oldMac: String, newMac: String)

    @Query("UPDATE PlaybackState SET lastFilePath = :newPath WHERE lastFilePath = :oldPath")
    suspend fun repath(oldPath: String, newPath: String)
}

@Dao
interface LibrarySongDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(songs: List<LibrarySong>)

    @Query("SELECT * FROM LibrarySong")
    suspend fun all(): List<LibrarySong>

    @Query("SELECT * FROM LibrarySong WHERE lower(filePath) LIKE '%.mp3' ORDER BY title, filePath")
    suspend fun allMp3(): List<LibrarySong>

    @Query("SELECT * FROM LibrarySong WHERE filePath = :filePath LIMIT 1")
    suspend fun byPath(filePath: String): LibrarySong?

    @Query("SELECT COUNT(*) FROM LibrarySong")
    suspend fun count(): Int

    @Query("UPDATE LibrarySong SET genre = :genre WHERE filePath = :filePath")
    suspend fun updateGenre(filePath: String, genre: String?): Int

    @Query("UPDATE LibrarySong SET genre = :genre WHERE filePath IN (:filePaths)")
    suspend fun updateGenres(filePaths: List<String>, genre: String?): Int

    @Query("UPDATE LibrarySong SET rating = :rating WHERE filePath = :filePath")
    suspend fun setRating(filePath: String, rating: Int): Int

    /** Songs with no genre set — the "no genre" list surfaced in Edit song genres. */
    @Query("SELECT * FROM LibrarySong WHERE genre IS NULL OR TRIM(genre) = '' ORDER BY title")
    suspend fun withoutGenre(): List<LibrarySong>

    /** Drops the library row — used after permanently deleting the file from the phone. */
    @Query("DELETE FROM LibrarySong WHERE filePath = :filePath")
    suspend fun delete(filePath: String)

    // Only prune real filesystem paths that MediaStore no longer reports. Rows keyed
    // by a content:// / file:// URI are user-added orphans — keep them.
    @Query(
        "DELETE FROM LibrarySong WHERE filePath NOT IN (:keepPaths) " +
            "AND filePath NOT LIKE 'content://%' AND filePath NOT LIKE 'file://%'",
    )
    suspend fun deleteMissing(keepPaths: List<String>)

    @Query("SELECT filePath FROM LibrarySong ORDER BY RANDOM() LIMIT 1")
    suspend fun randomPath(): String?

    @Query(
        "SELECT genre AS name, COUNT(*) AS count FROM LibrarySong " +
            "WHERE genre IS NOT NULL AND TRIM(genre) != '' " +
            "GROUP BY genre ORDER BY count DESC, genre ASC LIMIT :limit",
    )
    suspend fun topGenres(limit: Int): List<NameCount>

    @Query(
        "SELECT genre AS name, COUNT(*) AS count FROM LibrarySong " +
            "WHERE genre IS NOT NULL AND TRIM(genre) != '' " +
            "GROUP BY genre ORDER BY count DESC, genre ASC",
    )
    suspend fun allGenres(): List<NameCount>

    @Query(
        "SELECT artist AS name, COUNT(*) AS count FROM LibrarySong " +
            "WHERE artist IS NOT NULL AND TRIM(artist) != '' AND artist != '<unknown>' " +
            "GROUP BY artist ORDER BY count DESC, artist ASC",
    )
    suspend fun allArtists(): List<NameCount>

    @Query("SELECT DISTINCT genre FROM LibrarySong WHERE genre IS NOT NULL AND TRIM(genre) != '' ORDER BY genre")
    suspend fun distinctGenres(): List<String>

    @Query("SELECT filePath FROM LibrarySong WHERE genre = :genre ORDER BY RANDOM() LIMIT 500")
    suspend fun pathsForGenre(genre: String): List<String>

    @Query("SELECT filePath FROM LibrarySong WHERE artist = :artist ORDER BY title, filePath LIMIT 500")
    suspend fun pathsForArtist(artist: String): List<String>
}

data class NameCount(val name: String, val count: Int)
