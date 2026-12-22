package app.folio.pdf.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.File
import kotlin.math.roundToInt

object ConvertOps {
    /** One page per picture, upright. On A4 (turned to suit each picture) or sized to the picture. */
    fun imagesToPdf(context: Context, images: List<Uri>, output: File, a4: Boolean, progress: (Float) -> Unit = {}) {
        require(images.isNotEmpty())
        PDDocument(PdfEdit.memory(output)).use { doc ->
            images.forEachIndexed { i, uri ->
                val bmp = decode(context, uri)
                val wide = bmp.width > bmp.height
                val size = when {
                    !a4 -> (842f / maxOf(bmp.width, bmp.height)).let { PDRectangle(bmp.width * it, bmp.height * it) }
                    wide -> PDRectangle(PDRectangle.A4.height, PDRectangle.A4.width)
                    else -> PDRectangle.A4
                }
                val page = PDPage(size)
                doc.addPage(page)
                val image = JPEGFactory.createFromImage(doc, bmp, 0.88f)
                val margin = if (a4) 24f else 0f
                val s = minOf((size.width - 2 * margin) / bmp.width, (size.height - 2 * margin) / bmp.height)
                val w = bmp.width * s
                val h = bmp.height * s
                PDPageContentStream(doc, page).use { it.drawImage(image, (size.width - w) / 2, (size.height - h) / 2, w, h) }
                bmp.recycle()
                progress((i + 1f) / images.size)
            }
            PdfEdit.save(doc, output)
        }
    }

    /** Decoded the right way up, at most 2600 px, on white where it was see-through. */
    private fun decode(context: Context, uri: Uri): Bitmap {
        val raw = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val s = 2600f / maxOf(info.size.width, info.size.height)
            if (s < 1) d.setTargetSize((info.size.width * s).roundToInt().coerceAtLeast(1), (info.size.height * s).roundToInt().coerceAtLeast(1))
        }
        val flat = Bitmap.createBitmap(raw.width, raw.height, Bitmap.Config.ARGB_8888)
        Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(raw, 0f, 0f, null) }
        raw.recycle()
        return flat
    }

    fun pageToImage(reader: PdfReader, page: Int): Bitmap =
        reader.renderPage(page, (reader.sizes[page].width * 200 / 72).roundToInt().coerceIn(1, 4096))
}
