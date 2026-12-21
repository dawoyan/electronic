package com.musicintime.csv

import android.content.Context
import com.musicintime.data.AppDatabase
import com.musicintime.data.BtDeviceMapping
import com.musicintime.data.LibrarySong
import com.musicintime.data.PENDING_MAC_PREFIX
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

object CsvImport {

    data class GenreResult(val updated: Int, val total: Int, val unmatched: List<String>) {
        val summary: String
            get() = buildString {
                append("Updated genre for $updated of $total songs.")
                if (unmatched.isNotEmpty()) {
                    append("\n${unmatched.size} row(s) matched no song")
                    append(" (e.g. ${unmatched.take(3).joinToString(", ")})")
                }
            }
    }

    private val HEADER_KEYS = setOf("file-name", "filename", "file", "name", "path", "song")

    data class HeadsetResult(
        val devicesUpdated: Int,
        val unresolvedFilenames: Int,
        val pendingDeviceNames: List<String>,
    ) {
        val summary get() = "Updated playlists for $devicesUpdated devices, $unresolvedFilenames unresolved filenames."
    }

    /**
     * Import a CSV that maps songs to genres. Tolerant of what comes back from a
     * spreadsheet / ChatGPT round-trip:
     *  - the standard 5-column export (`file-name,size,genre,song-title,artist`),
     *  - a hand-typed 2-column `name,genre` file,
     *  - `file-name` as a full path OR just a base filename,
     *  - a header row or none, a UTF-8 BOM, `\r\n` line endings.
     * An empty genre cell clears that song's genre.
     */
    suspend fun importGenres(context: Context, input: InputStream): GenreResult =
        withContext(Dispatchers.IO) {
            val db = AppDatabase.get(context)
            val dao = db.librarySongDao()
            val library = dao.all()
            val byPath = library.associateBy { it.filePath }
            val byBase = library.groupBy { it.filePath.substringAfterLast('/') }

            val lines = input.bufferedReader().readLines()
            if (lines.isEmpty()) return@withContext GenreResult(0, 0, emptyList())

            // Column layout: default to the standard export (name=0, genre=2), but
            // if there's a header row, trust its column names.
            var nameCol = 0
            var genreCol = 2
            var startRow = 0
            val header = CsvUtils.parseLine(lines[0].removePrefix("﻿"))
                .map { it.trim().trim('"').lowercase() }
            if (header.any { it in HEADER_KEYS } || header.contains("genre")) {
                startRow = 1
                header.indexOfFirst { it in HEADER_KEYS }.takeIf { it >= 0 }?.let { nameCol = it }
                header.indexOfFirst { it == "genre" || it == "genres" }.takeIf { it >= 0 }?.let { genreCol = it }
            }

            var total = 0
            val unmatched = ArrayList<String>()
            val toApply = HashMap<String, String?>() // filePath -> genre, last row wins

            for (rowIndex in startRow until lines.size) {
                val line = lines[rowIndex].trimEnd('\r', '\n')
                if (line.isBlank()) continue
                val f = CsvUtils.parseLine(line).map { it.trim().trim('"') }
                val key = f.getOrNull(nameCol)?.takeIf { it.isNotEmpty() } ?: continue
                if (startRow == 0 && key.lowercase() in HEADER_KEYS) continue // headerless but first row is labels

                val genre = (f.getOrNull(genreCol) ?: f.getOrNull(1) ?: "").ifBlank { null }

                val matches = byPath[key]?.let { listOf(it) }
                    ?: byBase[key.substringAfterLast('/')].orEmpty()
                total++
                if (matches.isEmpty()) unmatched.add(key.substringAfterLast('/'))
                else matches.forEach { toApply[it.filePath] = genre }
            }

            toApply.forEach { (path, g) -> dao.updateGenre(path, g) }
            GenreResult(updated = toApply.size, total = total, unmatched = unmatched)
        }

    /**
     * Import a CSV mapping headset devices to their playlist (and optionally an
     * `activity` tag — see [[BtDeviceMapping.activityTag]]). Tolerant of both the
     * current 3-column export (`headset-name,activity,songs`, with header) and the
     * older 2-column one (`headset-name,songs`, no activity, header or not). An
     * empty `activity` cell clears the tag; a missing activity column leaves it
     * as-is (import doesn't wipe a tag you set through a different, songs-only file).
     */
    suspend fun importHeadsetTied(context: Context, input: InputStream): HeadsetResult =
        withContext(Dispatchers.IO) {
            val db = AppDatabase.get(context)
            val library = db.librarySongDao().all()
            val byBasename = HashMap<String, LibrarySong>()
            for (s in library) byBasename.putIfAbsent(s.filePath.substringAfterLast('/'), s)

            var devicesUpdated = 0
            var unresolved = 0
            val pending = ArrayList<String>()

            val lines = input.bufferedReader().readLines()
            var nameCol = 0
            var activityCol = -1
            var songsCol = -1 // resolved per-row when unknown (depends on field count)
            var startRow = 0
            if (lines.isNotEmpty()) {
                val header = CsvUtils.parseLine(lines[0].removePrefix("﻿"))
                    .map { it.trim().trim('"').lowercase() }
                if (header.getOrNull(0) == "headset-name") {
                    startRow = 1
                    header.indexOfFirst { it == "activity" || it == "category" || it == "place" }
                        .takeIf { it >= 0 }?.let { activityCol = it }
                    header.indexOfFirst { it == "songs" || it == "song-list" }
                        .takeIf { it >= 0 }?.let { songsCol = it }
                }
            }

            for (rowIndex in startRow until lines.size) {
                val line = lines[rowIndex].trimEnd('\r')
                if (line.isBlank()) continue
                val fields = CsvUtils.parseLine(line)
                if (fields.size < 2) continue

                val deviceName = fields.getOrNull(nameCol)?.trim().orEmpty()
                if (deviceName.isEmpty()) continue

                // No header: 2 columns = legacy (name, songs); 3+ = (name, activity, songs).
                val effectiveActivityCol = activityCol.takeIf { it >= 0 } ?: if (fields.size >= 3) 1 else -1
                val effectiveSongsCol = songsCol.takeIf { it >= 0 } ?: if (fields.size >= 3) 2 else 1
                val activityProvided = effectiveActivityCol >= 0
                val activity = fields.getOrNull(effectiveActivityCol)?.trim()?.ifBlank { null }

                val songTokens = (fields.getOrNull(effectiveSongsCol) ?: "")
                    .split(";").map { it.trim() }.filter { it.isNotEmpty() }

                val resolvedPaths = songTokens.map { token ->
                    val match = byBasename[token] ?: byBasename[token.substringAfterLast('/')]
                    if (match == null) {
                        unresolved++
                        token // keep the raw name so a later library refresh can still match by basename
                    } else {
                        match.filePath
                    }
                }

                val existing = db.btDeviceDao().byName(deviceName)
                val mac: String
                when {
                    existing != null -> {
                        mac = existing.macAddress
                        if (activityProvided && existing.activityTag != activity) {
                            db.btDeviceDao().upsert(existing.copy(activityTag = activity))
                        }
                    }
                    else -> {
                        val placeholder = PENDING_MAC_PREFIX + deviceName
                        mac = placeholder
                        db.btDeviceDao().upsert(
                            BtDeviceMapping(placeholder, deviceName, activityTag = if (activityProvided) activity else null),
                        )
                        pending.add(deviceName)
                    }
                }
                db.playlistDao().replaceDevice(mac, resolvedPaths)
                devicesUpdated++
            }
            HeadsetResult(devicesUpdated, unresolved, pending)
        }
}
