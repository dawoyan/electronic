package com.musicintime.ui

import android.content.Context
import android.widget.EditText
import com.google.android.material.dialog.MaterialAlertDialogBuilder

private const val NO_GENRE = "(No genre)"
private const val NEW_GENRE = "+ New genre…"

/**
 * Shared "set / clear a genre" dialog — a **pick-from-a-list** of [knownGenres]
 * (radio-style, tap to apply immediately), not a text field: the point is you
 * choose an existing genre rather than having to type one every time. "+ New
 * genre…" is still there as an explicit, secondary option for a genre that
 * doesn't exist yet (prefer Settings → Add genre so it's available everywhere,
 * but this covers a one-off without leaving the flow). [current] pre-selects the
 * matching row. [onResult] gets the chosen genre, or null for "(No genre)" / an
 * empty typed name.
 */
fun Context.showGenreDialog(
    subject: String,
    current: String?,
    knownGenres: List<String>,
    onResult: (String?) -> Unit,
) {
    val options = listOf(NO_GENRE) + knownGenres.sorted() + NEW_GENRE
    val checkedIndex = current?.let { c -> options.indexOfFirst { it == c } }?.takeIf { it >= 0 } ?: 0
    MaterialAlertDialogBuilder(this)
        .setTitle("Genre — $subject")
        .setSingleChoiceItems(options.toTypedArray(), checkedIndex) { dialog, which ->
            dialog.dismiss()
            when (val picked = options[which]) {
                NO_GENRE -> onResult(null)
                NEW_GENRE -> showNewGenreDialog(subject, onResult)
                else -> onResult(picked)
            }
        }
        .setNegativeButton("Cancel", null)
        .show()
}

private fun Context.showNewGenreDialog(subject: String, onResult: (String?) -> Unit) {
    val input = EditText(this).apply {
        hint = "Genre name"
        val pad = (16 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad, pad, pad)
    }
    MaterialAlertDialogBuilder(this)
        .setTitle("New genre — $subject")
        .setView(input)
        .setPositiveButton("Save") { _, _ -> onResult(input.text.toString().trim().ifBlank { null }) }
        .setNegativeButton("Cancel", null)
        .show()
}
