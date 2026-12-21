package com.musicintime.playback

import android.content.Context

/** Recently-played genre / artist selections, most-recent first. */
object PlayHistory {
    private const val PREFS = "play_history"
    private const val KEY = "recent"
    private const val CAP = 12

    data class Entry(val kind: String, val value: String) // kind = "genre" | "artist"

    fun record(context: Context, kind: String, value: String) {
        val list = recent(context).toMutableList()
        list.removeAll { it.kind == kind && it.value.equals(value, ignoreCase = true) }
        list.add(0, Entry(kind, value))
        val trimmed = list.take(CAP)
        prefs(context).edit()
            .putString(KEY, trimmed.joinToString("\n") { "${it.kind}\t${it.value}" })
            .apply()
    }

    fun recent(context: Context): List<Entry> =
        prefs(context).getString(KEY, null)
            ?.split("\n")
            ?.mapNotNull { line ->
                val i = line.indexOf('\t')
                if (i <= 0) null else Entry(line.substring(0, i), line.substring(i + 1))
            }
            ?: emptyList()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
