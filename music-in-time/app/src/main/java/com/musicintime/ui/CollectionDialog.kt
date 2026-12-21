package com.musicintime.ui

import android.content.Context
import android.widget.EditText
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.musicintime.data.Collection
import com.musicintime.playback.CollectionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Long-press a song → "Add to collection…": shows existing collections to pick
 * from. If there are none yet, offers to create the first one right here (capped
 * at [CollectionManager.MAX_COLLECTIONS]) so the user isn't forced out to
 * Settings mid-flow. [onAdded] receives the collection name, for a confirmation
 * toast/snackbar.
 */
fun showAddToCollectionDialog(
    context: Context,
    scope: CoroutineScope,
    filePath: String,
    songTitle: String,
    onAdded: (String) -> Unit,
) {
    scope.launch {
        val collections = withContext(Dispatchers.IO) { CollectionManager.all(context) }
        if (collections.isEmpty()) {
            promptNewCollection(context, scope) { created ->
                if (created != null) {
                    scope.launch {
                        withContext(Dispatchers.IO) { CollectionManager.addSong(context, created.id, filePath) }
                        onAdded(created.name)
                    }
                }
            }
            return@launch
        }
        val names = collections.map { it.name }.toTypedArray()
        MaterialAlertDialogBuilder(context)
            .setTitle("Add \"$songTitle\" to…")
            .setItems(names) { _, which ->
                scope.launch {
                    withContext(Dispatchers.IO) { CollectionManager.addSong(context, collections[which].id, filePath) }
                    onAdded(collections[which].name)
                }
            }
            .show()
    }
}

private fun promptNewCollection(context: Context, scope: CoroutineScope, onResult: (Collection?) -> Unit) {
    val input = EditText(context).apply {
        hint = "Collection name"
        val pad = (16 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad, pad, pad)
    }
    MaterialAlertDialogBuilder(context)
        .setTitle("No collections yet — create one?")
        .setView(input)
        .setPositiveButton("Create") { _, _ ->
            val name = input.text.toString().trim()
            if (name.isEmpty()) {
                onResult(null)
            } else {
                scope.launch {
                    val created = withContext(Dispatchers.IO) { CollectionManager.create(context, name) }
                    onResult(created)
                }
            }
        }
        .setNegativeButton("Cancel") { _, _ -> onResult(null) }
        .show()
}
