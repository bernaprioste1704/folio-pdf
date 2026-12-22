package app.folio.pdf.pdf

import android.graphics.Rect
import app.folio.pdf.pdf.Fonts.drawable
import app.folio.pdf.pdf.Fonts.width
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream.AppendMode
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import java.io.File

/** Reads scanned pages on the phone and lays invisible, selectable text over them. */
object OcrOps {
    private class Word(val text: String, val box: Box)

    /** Returns how many pages gained text. Pages that already have text are left alone. */
    fun recognise(
        reader: PdfReader, input: File, output: File, password: String?,
        progress: (Float) -> Unit = {}, cancelled: () -> Boolean = { false },
    ): Int {
        val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val found = LinkedHashMap<Int, List<List<Word>>>()
        client.use {
            for (i in 0 until reader.pageCount) {
                if (cancelled()) return 0
                if (reader.text(i).isBlank()) {
                    val size = reader.sizes[i]
                    val bmp = reader.renderPage(i, (size.width * (2400 / maxOf(size.width, size.height))).toInt().coerceAtLeast(1))
                    val k = size.width / bmp.width
                    fun Rect.display() = Box(left * k, top * k, right * k, bottom * k)
                    val lines = Tasks.await(client.process(InputImage.fromBitmap(bmp, 0))).textBlocks
                        .flatMap { it.lines }
                        .map { l -> l.elements.mapNotNull { e -> e.boundingBox?.let { Word(e.text, it.display()) } } }
                        .filter { it.isNotEmpty() }
                    bmp.recycle()
                    if (lines.isNotEmpty()) found[i] = lines
                }
                progress((i + 1f) / reader.pageCount)
            }
        }
        if (found.isEmpty()) return 0
        PdfEdit.edit(input, output, password, Need.MODIFY) { doc ->
            val font = Fonts.load(doc)
            for ((i, lines) in found) {
                val page = doc.getPage(i)
                val g = page.geometry
                PDPageContentStream(doc, page, AppendMode.APPEND, true, true).use { cs ->
                    cs.beginText()
                    cs.setRenderingMode(RenderingMode.NEITHER)
                    for (line in lines) line.forEachIndexed { n, w ->
                        val text = font.drawable(w.text)
                        val size = w.box.height.coerceAtLeast(1f)
                        val natural = font.width(text, size)
                        if (natural > 0) {
                            cs.setFont(font, size)
                            cs.setHorizontalScaling(w.box.width / natural * 100)
                            val at = g.toPdf(w.box.left, w.box.bottom - size * 0.2f)
                            cs.setTextMatrix(Matrix(g.ux, g.uy, -g.vx, -g.vy, at.x, at.y))
                            cs.showText(if (n < line.lastIndex) "$text " else text)
                        }
                    }
                    cs.endText()
                }
            }
        }
        return found.size
    }
}
