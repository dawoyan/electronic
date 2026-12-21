package com.musicintime.playback

import android.content.Context
import com.musicintime.data.AppDatabase
import com.musicintime.data.BtDeviceMapping
import com.musicintime.data.DEFAULT_BT_MAC
import com.musicintime.data.PlaylistEntry

/** Shared "append songs to a device's queue" logic used by the pickers. */
object QueueEditor {

    /**
     * @param items pairs of (display name or null, fallback path/URI string).
     *   When the display name matches a `LibrarySong` by base name, the real
     *   library path is stored; otherwise the fallback string is stored verbatim.
     * @return the paths actually inserted (post name-resolution) in order — lets a
     *   caller also tag them into a collection with the exact same identity used
     *   in `PlaylistEntry`, see [[CollectionManager]].
     */
    suspend fun add(context: Context, mac: String, items: List<Pair<String?, String>>): List<String> {
        val db = AppDatabase.get(context)
        ensureMapping(db, mac)
        val byName = db.librarySongDao().all()
            .associateBy { it.filePath.substringAfterLast('/') }
        var next = db.playlistDao().maxOrderIndex(mac) + 1
        val resolved = ArrayList<String>(items.size)
        for ((name, fallback) in items) {
            val path = name?.let { byName[it]?.filePath } ?: fallback
            db.playlistDao().insert(PlaylistEntry(mac, path, next++))
            resolved.add(path)
        }
        return resolved
    }

    suspend fun ensureMapping(db: AppDatabase, mac: String) {
        if (db.btDeviceDao().byMac(mac) == null) {
            val name = if (mac == DEFAULT_BT_MAC) {
                "Default queue"
            } else {
                AppState.active.value?.name ?: mac
            }
            db.btDeviceDao().upsert(BtDeviceMapping(mac, name, null))
        }
    }

    fun label(mac: String): String =
        if (mac == DEFAULT_BT_MAC) "the default queue" else (AppState.active.value?.name ?: mac)

    /** Stable partition: liked (❤) first, then unrated, then disliked (💩) last — keeps each tier's relative order. */
    private fun groupOrder(paths: List<String>, ratings: Map<String, Int>): List<String> =
        paths.sortedByDescending { ratings[it] ?: 0 }

    /**
     * Applied to any freshly built queue (a genre/artist selection, an auto-context
     * trigger, …) so liked songs are on top **by default**, not only after an
     * explicit rating change — see [[PlaybackService.playFilter]]. Preserves the
     * incoming order within each tier (so a query that already returned songs in a
     * random order stays randomized within its tier).
     */
    suspend fun applyBaseOrder(context: Context, paths: List<String>): List<String> {
        if (paths.size < 2) return paths
        val ratings = AppDatabase.get(context).librarySongDao().all().associate { it.filePath to it.rating }
        return groupOrder(paths, ratings)
    }

    /**
     * Reorders a device's queue by rating — liked (❤) songs first, then unrated, then
     * disliked (💩) last — preserving each tier's existing relative order (stable
     * sort). Returns the new order (also the full queue if nothing needed sorting).
     */
    suspend fun sortByRating(context: Context, mac: String): List<String> {
        val db = AppDatabase.get(context)
        val entries = db.playlistDao().forDevice(mac)
        if (entries.size < 2) return entries.map { it.filePath }
        val ratings = db.librarySongDao().all().associate { it.filePath to it.rating }
        val paths = groupOrder(entries.map { it.filePath }, ratings)
        db.playlistDao().replaceDevice(mac, paths)
        return paths
    }

    /**
     * Saves a newest-first order for this queue. The saved [PlaylistEntry.orderIndex]
     * is the source of truth on later app opens and Bluetooth reconnects, so this is
     * a one-time operation rather than a display-only sort that gets reset.
     */
    suspend fun sortByDateDescending(context: Context, mac: String): List<String> {
        val db = AppDatabase.get(context)
        val entries = db.playlistDao().forDevice(mac)
        if (entries.size < 2) return entries.map { it.filePath }
        val addedDates = db.librarySongDao().all().associate { it.filePath to it.dateAddedSeconds }
        // Keep the previous order for files that MediaStore cannot date (such as
        // SAF folder entries), as well as ties with the same added timestamp.
        val paths = entries.map { it.filePath }
            .withIndex()
            .sortedWith(compareByDescending<IndexedValue<String>> { addedDates[it.value] ?: 0L }
                .thenBy { it.index })
            .map { it.value }
        db.playlistDao().replaceDevice(mac, paths)
        return paths
    }

    private const val PREFS = "queue_editor"
    private const val KEY_NEXT_SHUFFLE_GROUPED = "next_shuffle_grouped"

    fun rememberRuleShuffle(context: Context, ruleId: Long, grouped: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("rule_shuffle_$ruleId", if (grouped) "grouped" else "full").apply()
    }

    suspend fun applyRuleOrder(context: Context, ruleId: Long?, paths: List<String>): List<String> {
        val mode = ruleId?.let {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("rule_shuffle_$it", null)
        }
        return when (mode) {
            "full" -> paths.shuffled()
            "grouped" -> applyBaseOrder(context, paths.shuffled())
            else -> applyBaseOrder(context, paths)
        }
    }

    /**
     * Shuffle **alternates mode on every call**: "grouped" — liked/unrated/disliked
     * tiers stay intact (liked strictly always on top), only shuffled *within* each
     * tier — then "full" — every song shuffled together, ratings ignored entirely —
     * then back to grouped, and so on. Doesn't pin the currently-playing track to
     * position 0 (an earlier version did, to avoid a jump when this reloaded the
     * queue from scratch) — the caller now re-syncs the live player's *upcoming*
     * order afterward instead (`PlaybackService.syncQueueOrder`, same
     * non-interrupting mechanism a rating re-sort uses), which never needs the
     * current track pinned and doesn't undermine strict grouping by forcing
     * whatever's currently playing to the front regardless of its rating. Returns
     * the new size and whether this shuffle was the grouped (rating-respecting) kind.
     */
    suspend fun shuffle(context: Context, mac: String): Pair<Int, Boolean> {
        val db = AppDatabase.get(context)
        val entries = db.playlistDao().forDevice(mac)
        if (entries.size < 2) return entries.size to true
        // Alternates starting with "grouped" on the very first-ever shuffle.
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val grouped = prefs.getBoolean(KEY_NEXT_SHUFFLE_GROUPED, true)
        prefs.edit().putBoolean(KEY_NEXT_SHUFFLE_GROUPED, !grouped).apply()

        val filePaths = entries.map { it.filePath }
        val paths = if (grouped) {
            val ratings = db.librarySongDao().all().associate { it.filePath to it.rating }
            listOf(1, 0, -1).flatMap { tier -> filePaths.filter { (ratings[it] ?: 0) == tier }.shuffled() }
        } else {
            filePaths.shuffled()
        }
        db.playlistDao().replaceDevice(mac, paths)
        return paths.size to grouped
    }
}
