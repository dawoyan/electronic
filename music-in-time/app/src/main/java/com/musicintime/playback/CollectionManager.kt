package com.musicintime.playback

import android.content.Context
import com.musicintime.data.AppDatabase
import com.musicintime.data.Collection
import com.musicintime.data.CollectionEntry

/** DB access for user-defined song collections (Settings → Collections). */
object CollectionManager {
    const val MAX_COLLECTIONS = 5

    suspend fun all(context: Context): List<Collection> = AppDatabase.get(context).collectionDao().all()

    /** @return the new collection, or null if already at [MAX_COLLECTIONS]. */
    suspend fun create(context: Context, name: String): Collection? {
        val dao = AppDatabase.get(context).collectionDao()
        if (dao.count() >= MAX_COLLECTIONS) return null
        val id = dao.upsert(Collection(name = name))
        return Collection(id, name)
    }

    suspend fun addSong(context: Context, collectionId: Long, filePath: String) {
        AppDatabase.get(context).collectionDao().addSong(CollectionEntry(collectionId, filePath))
    }
}
