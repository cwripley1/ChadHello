package io.github.cwripley1.chadhello.botany

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// PDFs store photos without much compression, so this keeps a report to a size that's easy to send.
private const val REPORT_PHOTO_PIXELS = 1000

/** Saves a PDF of one result, for checking how well it did. Never includes the user's keys. */
suspend fun writePlantReport(context: Context, result: PlantResult, place: String?): File = withContext(Dispatchers.IO) {
    val now = Date()
    val folder = File(context.cacheDir, "reports").apply {
        deleteRecursively() // Only the latest is needed; shared copies live elsewhere.
        mkdirs()
    }
    val file = File(folder, "plant-report-${SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(now)}.pdf")
    val document = PdfDocument()
    try {
        val pages = ReportPages(document)
        writeReport(context, pages, result, place, now)
        pages.finish()
        file.outputStream().use { document.writeTo(it) }
    } finally {
        document.close()
    }
    file
}

fun sharePlantReport(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("application/pdf")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(file.name, uri)
    context.startActivity(Intent.createChooser(send, "Share plant report"))
}

private fun writeReport(context: Context, pages: ReportPages, result: PlantResult, place: String?, now: Date) {
    val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
    val choices = (result.plantNet as? Answer.Got)?.value

    pages.text("Plant report", 22f, bold = true)
    pages.text(
        SimpleDateFormat("MMMM d, yyyy, h:mm a", Locale.US).format(now) + "\nChadHello $version, $CLAUDE_MODEL\n" +
            "Location hint: ${place ?: "none"}\nPhotos: ${result.jpegs.size}",
        10f
    )

    when (val pick = result.pick) {
        is Answer.Got -> {
            val match = pick.value.choice?.let { choices?.getOrNull(it) }?.match
            pages.text("Claude's pick, ${pick.value.confidence.label} confidence", 14f, bold = true)
            pages.text(match?.let { headline(pick.value, it) } ?: "None of Pl@ntNet's matches", 18f)
            if (match != null) pages.text(match.scientificName, 12f)
            if (pick.value.reason.isNotEmpty()) pages.text("Reason: ${pick.value.reason}")
            if (pick.value.nextPhoto.isNotEmpty()) pages.text("To be more sure: ${pick.value.nextPhoto}")
        }
        is Answer.Failed -> pages.text("Claude's pick failed: ${pick.message}")
        Answer.NotAsked -> Unit
    }
    when (val claude = result.claude) {
        is Answer.Got -> {
            pages.text("Claude's own answer", 14f, bold = true)
            if (claude.value.isEmpty()) pages.text("No plant recognized.")
            claude.value.forEach {
                pages.text("${plantName(it.commonName, it.scientificName)}, ${it.confidence.label} confidence")
            }
        }
        is Answer.Failed -> pages.text("Claude failed: ${claude.message}")
        Answer.NotAsked -> Unit
    }

    pages.text("Your photos", 14f, bold = true)
    result.jpegs.chunked(2).forEachIndexed { row, jpegs ->
        pages.photos(jpegs.mapIndexedNotNull { column, jpeg ->
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.let { shrink(it) to "Photo ${row * 2 + column + 1}" }
        })
    }

    when (val plantNet = result.plantNet) {
        is Answer.Got -> {
            pages.text("Pl@ntNet's closest matches", 14f, bold = true)
            if (plantNet.value.isEmpty()) pages.text("No plant found.")
            plantNet.value.forEachIndexed { index, choice ->
                val name = plantName(choice.match.commonName, choice.match.scientificName)
                val heading = "${index + 1}. $name, score ${(choice.match.score * 100).roundToInt()}%"
                if (choice.references.isEmpty()) pages.text("$heading (no reference photo)")
                else pages.photos(
                    choice.references.map { (reference, photo) -> shrink(photo) to "${partLabel(reference.part)}: ${reference.credit}" },
                    heading
                )
            }
        }
        is Answer.Failed -> pages.text("Pl@ntNet failed: ${plantNet.message}")
        Answer.NotAsked -> pages.text("Pl@ntNet wasn't asked: no key.")
    }
}

private fun shrink(photo: Bitmap): Bitmap {
    val (width, height) = fit(photo.width, photo.height, REPORT_PHOTO_PIXELS)
    return if (width == photo.width) photo else Bitmap.createScaledBitmap(photo, width, height, true)
}

/** Fills US Letter pages from top to bottom, starting a new page when something doesn't fit. */
private class ReportPages(private val document: PdfDocument) {
    private var number = 0
    private var page = newPage()
    private var y = MARGIN

    private fun newPage(): PdfDocument.Page =
        document.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, ++number).create())

    private fun makeRoom(height: Float) {
        if (y + height <= HEIGHT - MARGIN || y == MARGIN) return
        document.finishPage(page)
        page = newPage()
        y = MARGIN
    }

    fun text(text: String, size: Float = 11f, bold: Boolean = false) {
        val layout = layout(text, size, bold, CONTENT_WIDTH)
        // A heading also needs some of what follows it on the same page.
        makeRoom(layout.height + if (bold) 80f else 0f)
        draw(layout, MARGIN)
        y += layout.height + 6f
    }

    /** One or two photos side by side, uncropped, each with a caption, all on the same page as [heading]. */
    fun photos(photos: List<Pair<Bitmap, String>>, heading: String? = null) {
        if (photos.isEmpty()) return
        val cell = (CONTENT_WIDTH - GAP) / 2
        val headingLayout = heading?.let { layout(it, 12f, true, CONTENT_WIDTH) }
        val captions = photos.map { (_, caption) -> layout(caption, 8f, false, cell) }
        val scales = photos.map { (photo, _) -> min(cell / photo.width, PHOTO_HEIGHT / photo.height) }
        val tallest = photos.zip(scales).maxOf { (photo, scale) -> photo.first.height * scale }
        makeRoom((headingLayout?.height ?: 0) + 4f + tallest + 4f + captions.maxOf { it.height })
        if (headingLayout != null) {
            draw(headingLayout, MARGIN)
            y += headingLayout.height + 4f
        }
        photos.forEachIndexed { index, (photo, _) ->
            val x = MARGIN + index * (cell + GAP)
            val area = RectF(x, y, x + photo.width * scales[index], y + photo.height * scales[index])
            page.canvas.drawBitmap(photo, null, area, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        y += tallest + 4f
        captions.forEachIndexed { index, caption -> draw(caption, MARGIN + index * (cell + GAP)) }
        y += captions.maxOf { it.height } + 12f
    }

    fun finish() = document.finishPage(page)

    private fun draw(layout: StaticLayout, x: Float) {
        val canvas = page.canvas
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun layout(text: String, size: Float, bold: Boolean, width: Float): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, max(1, width.toInt()))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .build()
    }

    private companion object {
        // In points, 72 to an inch.
        const val WIDTH = 612
        const val HEIGHT = 792
        const val MARGIN = 36f
        const val GAP = 12f
        const val CONTENT_WIDTH = WIDTH - 2 * MARGIN
        const val PHOTO_HEIGHT = 300f
    }
}
