package com.musicintime.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        BtDeviceMapping::class,
        PlaylistEntry::class,
        PlaybackState::class,
        LibrarySong::class,
        PlaceRule::class,
        Genre::class,
        Collection::class,
        CollectionEntry::class,
    ],
    version = 7,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun btDeviceDao(): BtDeviceDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun playbackStateDao(): PlaybackStateDao
    abstract fun librarySongDao(): LibrarySongDao
    abstract fun placeRuleDao(): PlaceRuleDao
    abstract fun genreDao(): GenreDao
    abstract fun collectionDao(): CollectionDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        // v1 -> v2: added LibrarySong.rating for the like/dislike feature. A real
        // migration (not fallbackToDestructiveMigration) so existing playlists,
        // device mappings and playback positions on a user's phone survive the update.
        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE LibrarySong ADD COLUMN rating INTEGER NOT NULL DEFAULT 0")
            }
        }

        // v2 -> v3: added BtDeviceMapping.activityTag for CSV-assigned "Driving" /
        // "Gym" / etc. device tags (auto-selects a matching genre on a device's
        // very first connection). Same real-migration policy as MIGRATION_1_2.
        private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE BtDeviceMapping ADD COLUMN activityTag TEXT")
            }
        }

        // v3 -> v4: new PlaceRule table for GPS place/speed auto-context rules (the
        // fallback for when no tagged BT device is connected). A new table, so this
        // migration only needs CREATE TABLE — nothing existing changes shape.
        private val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `PlaceRule` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`category` TEXT NOT NULL, " +
                        "`type` TEXT NOT NULL, " +
                        "`lat` REAL, `lng` REAL, `radiusMeters` REAL, `minSpeedKmh` REAL, " +
                        "`enabled` INTEGER NOT NULL DEFAULT 1)",
                )
            }
        }

        // v4 -> v5: new Genre table so a genre name can be pre-created (Settings →
        // Add genre) before any song uses it — see SongGenre.allKnownGenres.
        private val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `Genre` (`name` TEXT NOT NULL, PRIMARY KEY(`name`))")
            }
        }

        // v5 -> v6: new Collection / CollectionEntry tables (Settings → Collections,
        // capped at 5 — see CollectionDao.count()). Two new tables, plain CREATEs.
        private val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `Collection` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `CollectionEntry` (" +
                        "`collectionId` INTEGER NOT NULL, `filePath` TEXT NOT NULL, " +
                        "PRIMARY KEY(`collectionId`, `filePath`))",
                )
            }
        }

        // v6 -> v7: retain MediaStore's added date so a playlist can be sorted by
        // newest first. Existing rows get 0 until the next library refresh fills it.
        private val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE LibrarySong ADD COLUMN dateAddedSeconds INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun get(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "music-in-time.db",
                ).addMigrations(
                    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                    MIGRATION_5_6, MIGRATION_6_7,
                )
                    .fallbackToDestructiveMigration() // last-resort only; the real path above is used first
                    .build().also { INSTANCE = it }
            }
    }
}
