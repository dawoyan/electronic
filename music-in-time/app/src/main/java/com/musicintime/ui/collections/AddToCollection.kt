package com.musicintime.ui.collections

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.musicintime.R
import com.musicintime.playback.AppState
import com.musicintime.ui.addfolder.FolderPickerActivity
import com.musicintime.ui.pick.LibraryPickerActivity

/**
 * "Add songs to <collection>" — from the library or from a folder — straight into
 * one chosen collection, whether or not it is the one playing. Must be created
 * during the activity's construction/onCreate (it registers a result launcher).
 */
class AddToCollection(private val activity: AppCompatActivity) {
    private val pickFolder: ActivityResultLauncher<android.net.Uri?> =
        activity.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            val id = pendingId
            pendingId = null
            if (uri != null && id != null) {
                FolderPickerActivity.start(activity, uri, AppState.addTargetMac(), id)
            }
        }

    fun show(collectionId: Long, name: String) {
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.add_songs_to, name))
            .setItems(
                arrayOf(activity.getString(R.string.from_library), activity.getString(R.string.add_folder)),
            ) { _, which ->
                when (which) {
                    0 -> LibraryPickerActivity.start(activity, AppState.addTargetMac(), collectionId)
                    1 -> { pendingId = collectionId; pickFolder.launch(null) }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private companion object {
        // Static so it survives the activity being recreated while the folder picker is open.
        var pendingId: Long? = null
    }
}
