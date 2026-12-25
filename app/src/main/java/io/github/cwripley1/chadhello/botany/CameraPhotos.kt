package io.github.cwripley1.chadhello.botany

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/*
 * Botany's Take a photo opens the phone's camera app with Android's TakePicture, which saves the photo into a file
 * the app hands it. The app asks for no camera permission: declaring one would make Android refuse to open the
 * camera app until it's granted.
 */

private fun folder(context: Context) = File(context.cacheDir, "camera")

/** A new, empty file in the app's cache for the camera app to save one photo in, shared through the app's FileProvider. */
fun newCameraPhoto(context: Context): Uri {
    val file = File(folder(context).apply { mkdirs() }, "plant-${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}

private fun Uri.file(context: Context): File? = lastPathSegment?.let { File(folder(context), it) }

/** Whether the camera app saved a photo in [uri]. Some camera apps report a save they didn't make, or the opposite. */
fun hasPhoto(context: Context, uri: Uri): Boolean = (uri.file(context)?.length() ?: 0L) > 0L

/** Deletes the full-size photos the camera saved, once they're no longer needed. */
fun deleteCameraPhotos(context: Context, uris: List<Uri>) = uris.forEach { it.file(context)?.delete() }

/** Deletes photos left from an earlier time, such as when Android closed the app while photos waited, except [keep]. */
fun deleteOldCameraPhotos(context: Context, keep: List<Uri>) {
    val kept = keep.mapNotNull { it.lastPathSegment }.toSet()
    folder(context).listFiles()?.filter { it.name !in kept }?.forEach { it.delete() }
}
