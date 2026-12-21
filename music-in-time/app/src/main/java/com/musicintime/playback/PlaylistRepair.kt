package com.musicintime.playback

import android.content.Context
import com.musicintime.data.AppDatabase
import com.musicintime.service.DebugLog

/**
 * Self-healing pass: playlist entries stored as `content://` / `file://` URIs
 * (picked via SAF) are fragile — the grant can be lost on reinstall, and some
 * providers aren't seekable. If the same file is now in the MediaStore library
 * (matched by name), rewrite the entry to the real path so [MediaUri] can hand
 * ExoPlayer a stable MediaStore URI.
 */
object PlaylistRepair {
    suspend fun run(context: Context, db: AppDatabase) {
        val library = db.librarySongDao().all()
        if (library.isEmpty()) return
        val byName = HashMap<String, String>()
        for (s in library) byName.putIfAbsent(s.filePath.substringAfterLast('/'), s.filePath)

        var fixed = 0
        for (uriStr in db.playlistDao().uriEntries()) {
            val real = byName[MediaUri.displayName(uriStr)] ?: continue
            db.playlistDao().repath(uriStr, real)
            db.playbackStateDao().repath(uriStr, real)
            fixed++
        }
        if (fixed > 0) DebugLog.log(context, "PlaylistRepair: relinked $fixed SAF entrie(s) to library paths")
    }
}
