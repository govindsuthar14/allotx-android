package com.bsi.geminibridge

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.ValueCallback
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File

/**
 * Activity-side helpers for the kit. Create it as a property of your activity (it registers
 * activity-result launchers, which Android only allows before the activity starts):
 *
 *     private val files = GeminiFileSaver(this, downloadsFolder = "MyApp")
 *
 * - [save]: "Download" on a file card. Android 10+: straight into Downloads/<downloadsFolder>.
 *   Android 8-9: the system "save as" screen, so no storage permission is needed.
 * - [chooseFiles]: pass to [GeminiSession] for Gemini's own upload button (only reachable while
 *   Gemini's page is shown; the kit's attach step never opens a picker).
 */
class GeminiFileSaver(
    private val activity: ComponentActivity,
    private val downloadsFolder: String = "Gemini",
) {
    private var pendingSave: GeminiFile? = null
    private var pendingChooser: ValueCallback<Array<Uri>>? = null

    private val createDocument = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val file = pendingSave ?: return@registerForActivityResult
        pendingSave = null
        if (uri == null) return@registerForActivityResult
        val ok = runCatching {
            activity.contentResolver.openOutputStream(uri)!!.use { out -> File(file.path!!).inputStream().use { it.copyTo(out) } }
        }.isSuccess
        toast(if (ok) "Saved ${file.name}" else "Could not save ${file.name}")
    }

    private val pickFiles = activity.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        pendingChooser?.onReceiveValue(uris.toTypedArray())
        pendingChooser = null
    }

    /** Copies a READY file into the phone's Downloads. */
    fun save(file: GeminiFile) {
        val src = file.path?.let { File(it) }?.takeIf { it.exists() } ?: run {
            toast("That file is no longer available")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val ok = runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                    put(MediaStore.Downloads.MIME_TYPE, file.mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + downloadsFolder)
                }
                val uri = activity.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("no uri")
                activity.contentResolver.openOutputStream(uri)!!.use { out -> src.inputStream().use { it.copyTo(out) } }
            }.isSuccess
            toast(if (ok) "Saved to Downloads/$downloadsFolder/${file.name}" else "Could not save ${file.name}")
        } else {
            pendingSave = file
            try {
                createDocument.launch(file.name)
            } catch (e: ActivityNotFoundException) {
                pendingSave = null
                toast("No file manager to save with")
            }
        }
    }

    /** For [GeminiSession]'s onFileChooser: opens the system picker for Gemini's own upload button. */
    fun chooseFiles(callback: ValueCallback<Array<Uri>>) {
        pendingChooser?.onReceiveValue(null)
        pendingChooser = callback
        try {
            pickFiles.launch(arrayOf("*/*"))
        } catch (e: ActivityNotFoundException) {
            pendingChooser?.onReceiveValue(null)
            pendingChooser = null
            toast("No file picker on this phone")
        }
    }

    /** Call from onDestroy so a picker the page is waiting on is closed cleanly. */
    fun release() {
        pendingChooser?.onReceiveValue(null)
        pendingChooser = null
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
}
