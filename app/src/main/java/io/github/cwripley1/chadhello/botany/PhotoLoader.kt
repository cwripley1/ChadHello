package io.github.cwripley1.chadhello.botany

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

// Pl@ntNet doesn't promise accuracy below 800 pixels on the short side.
private const val PHOTO_PIXELS = 1280
private const val THUMBNAIL_PIXELS = 480

class LoadedPhoto(val jpeg: ByteArray, val thumbnail: ImageBitmap)

/** Shrinks a photo and saves it as a new JPEG, which leaves out the original's location and other metadata. */
suspend fun loadPhoto(context: Context, uri: Uri): LoadedPhoto = withContext(Dispatchers.IO) {
    val photo = decode(context, uri, PHOTO_PIXELS)
    val jpeg = ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    val (width, height) = fit(photo.width, photo.height, THUMBNAIL_PIXELS)
    LoadedPhoto(jpeg, Bitmap.createScaledBitmap(photo, width, height, true).asImageBitmap())
}

/** A small copy of a photo to show on screen, such as the camera's photos while they wait to be identified. */
suspend fun loadThumbnail(context: Context, uri: Uri): ImageBitmap = withContext(Dispatchers.IO) {
    decode(context, uri, THUMBNAIL_PIXELS).asImageBitmap()
}

private fun decode(context: Context, uri: Uri, longest: Int): Bitmap {
    val resolver = context.contentResolver
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val (width, height) = fit(info.size.width, info.size.height, longest)
            decoder.setTargetSize(width, height)
        }
    }
    // Older phones: some photos may appear sideways, because this ignores the rotation tag.
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, size) }
    val options = BitmapFactory.Options().apply {
        inSampleSize = max(1, max(size.outWidth, size.outHeight) / longest)
    }
    return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw IOException("Couldn't read the photo.")
}

/** The size that fits within [longest] on its longer side, never larger than the original. */
fun fit(width: Int, height: Int, longest: Int): Pair<Int, Int> {
    val scale = minOf(1.0, longest.toDouble() / max(width, height))
    return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
}
