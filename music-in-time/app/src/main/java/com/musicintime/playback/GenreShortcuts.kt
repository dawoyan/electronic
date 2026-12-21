package com.musicintime.playback

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.musicintime.R
import com.musicintime.data.AppDatabase
import com.musicintime.ui.MainActivity

/**
 * Publishes up to 3 launcher long-press shortcuts: the **last 3 genres / artists you
 * played** (most recent first). Falls back to the 3 most common library genres until
 * you've played something. Tapping one starts that genre/artist.
 */
object GenreShortcuts {

    private const val MAX = 3
    const val ID_PREFIX = "genre:"

    fun idFor(genre: String) = ID_PREFIX + genre

    suspend fun refresh(context: Context, db: AppDatabase) {
        val recent = PlayHistory.recent(context).take(MAX)
        val entries: List<PlayHistory.Entry> = recent.ifEmpty {
            runCatching { db.librarySongDao().topGenres(MAX) }.getOrNull()
                ?.map { PlayHistory.Entry("genre", it.name) }
                ?: emptyList()
        }

        val shortcuts = entries.map { e ->
            val isArtist = e.kind == "artist"
            ShortcutInfoCompat.Builder(context, "${e.kind}:${e.value}")
                .setShortLabel(e.value.take(20))
                .setLongLabel(("Play ${e.value}" + if (isArtist) " (artist)" else "").take(25))
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_genre))
                .setIntent(
                    Intent(context, MainActivity::class.java).apply {
                        if (isArtist) {
                            action = MainActivity.ACTION_PLAY_ARTIST
                            putExtra(MainActivity.EXTRA_ARTIST, e.value)
                        } else {
                            action = MainActivity.ACTION_PLAY_GENRE
                            putExtra(MainActivity.EXTRA_GENRE, e.value)
                        }
                    },
                )
                .build()
        }
        runCatching {
            if (shortcuts.isEmpty()) {
                ShortcutManagerCompat.removeAllDynamicShortcuts(context)
            } else {
                ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
            }
        }
    }
}
