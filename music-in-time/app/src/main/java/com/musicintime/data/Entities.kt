package com.musicintime.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Sentinel MAC used for the "default / unknown device" queue. */
const val DEFAULT_BT_MAC = "__default__"

/** Prefix for placeholder mappings created by CSV import before a real MAC is known. */
const val PENDING_MAC_PREFIX = "pending:"

@Entity
data class BtDeviceMapping(
    @PrimaryKey val macAddress: String,
    val deviceName: String,
    // The genre/artist most recently selected while this device was connected —
    // set automatically by playFilter()/handleConnect(), not user-editable. Also
    // shown as the "device context" label in the Now Playing header.
    val category: String? = null,
    /**
     * User-assigned activity/place label for this device, e.g. "Driving", "Gym" —
     * set via the headset-tied CSV's `activity` column. When this device connects
     * for the very first time (no queue yet), and the tag case-insensitively
     * matches an existing genre, that genre is loaded (paused) as the starting
     * queue instead of the plain default/random fallback. Doesn't override a
     * device's own remembered [category]/queue on later reconnects.
     */
    val activityTag: String? = null,
)

@Entity(primaryKeys = ["btMac", "filePath"])
data class PlaylistEntry(
    val btMac: String, // FK -> BtDeviceMapping.macAddress
    val filePath: String,
    val orderIndex: Int,
)

@Entity
data class PlaybackState(
    @PrimaryKey val btMac: String,
    val lastFilePath: String?,
    val lastPositionMs: Long,
)

/**
 * A GPS-based auto-context rule (the fallback for when no tagged Bluetooth device
 * is connected — see [[BtDeviceMapping.activityTag]]): "place" rules fire via
 * geofencing (arrived within [radiusMeters] of [lat]/[lng]); "speed" rules fire
 * when GPS speed crosses above [minSpeedKmh] (e.g. "Driving"). [category]
 * case-insensitively matches a genre name, exactly like activityTag. Managed by
 * [[ContextMonitor]] / [[ContextTriggerReceiver]]; only takes effect while
 * [[AutoMode]] is on and no Bluetooth device is connected.
 */
@Entity
data class PlaceRule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val category: String,
    val type: String, // "place" | "speed"
    val lat: Double? = null,
    val lng: Double? = null,
    val radiusMeters: Float? = null,
    val minSpeedKmh: Float? = null,
    val enabled: Boolean = true,
)

/**
 * A pre-created genre name (Settings → Add genre) — lets a genre exist and be
 * selectable (song genre picker, device tags, GPS place rules) before any song is
 * actually tagged with it. Once at least one song uses the name it also shows up
 * in `LibrarySongDao.distinctGenres()`; the two lists are merged by
 * `SongGenre.allKnownGenres`. Harmless if the name duplicates one already in use.
 */
@Entity
data class Genre(
    @PrimaryKey val name: String,
)

/** A user-defined song collection (Settings → Collections). Capped at 5 — see CollectionDao.count(). */
@Entity
data class Collection(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
)

/** Membership: one song in one collection. */
@Entity(primaryKeys = ["collectionId", "filePath"])
data class CollectionEntry(
    val collectionId: Long, // FK -> Collection.id
    val filePath: String,
)

@Entity
data class LibrarySong(
    @PrimaryKey val filePath: String,
    val size: Long,
    /** Seconds since epoch from MediaStore; used when a queue is sorted by newest first. */
    val dateAddedSeconds: Long = 0,
    val genre: String?,
    val title: String?,
    val artist: String?,
    /** -1 = disliked (💩), 0 = unrated, 1 = liked (❤). Drives sort order and shuffle weight. */
    val rating: Int = 0,
)
