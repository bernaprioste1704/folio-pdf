package app.folio.pdf.pdf

import app.folio.pdf.pdf.Fonts.drawable
import app.folio.pdf.pdf.Fonts.width
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream.AppendMode
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

enum class NumberPlace { TOP_LEFT, TOP, TOP_RIGHT, BOTTOM_LEFT, BOTTOM, BOTTOM_RIGHT }
enum class NumberStyle { PLAIN, OF_TOTAL }

object StampOps {
    fun watermark(input: File, output: File, password: String?, text: String, opacity: Float, color: Int = 0x6B7280) =
        PdfEdit.edit(input, output, password, Need.MODIFY) { doc ->
            val font = Fonts.load(doc)
            val label = font.drawable(text.trim().replace('\n', ' '))
            require(label.isNotBlank())
            for (page in doc.pages) {
                val g = page.geometry
                val size = (hypot(g.width, g.height) * 0.7f / font.width(label, 1f)).coerceAtMost(minOf(g.width, g.height) / 4)
                val angle = atan2(g.height, g.width)
                // Unit vectors of the text, in display space, rising to the right.
                val dx = cos(angle)
                val dy = -sin(angle)
                val half = font.width(label, size) / 2
                val drop = size * 0.35f
                val start = g.toPdf(g.width / 2 - dx * half - dy * drop, g.height / 2 - dy * half + dx * drop)
                val a = g.ux * dx + g.vx * dy
                val b = g.uy * dx + g.vy * dy
                PDPageContentStream(doc, page, AppendMode.APPEND, true, true).use { cs ->
                    cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = opacity })
                    cs.setNonStrokingColor((color shr 16 and 255) / 255f, (color shr 8 and 255) / 255f, (color and 255) / 255f)
                    cs.beginText()
                    cs.setFont(font, size)
                    cs.setTextMatrix(Matrix(a, b, -b, a, start.x, start.y))
                    cs.showText(label)
                    cs.endText()
                }
            }
        }

    fun pageNumbers(input: File, output: File, password: String?, place: NumberPlace, style: NumberStyle, first: Int) =
        PdfEdit.edit(input, output, password, Need.MODIFY) { doc ->
            val font = Fonts.load(doc)
            val last = first + doc.numberOfPages - 1
            doc.pages.forEachIndexed { i, page ->
                val g = page.geometry
                val label = if (style == NumberStyle.PLAIN) "${first + i}" else "${first + i} / $last"
                val size = (g.width / 55).coerceIn(8f, 16f)
                val margin = size * 2.4f
                val w = font.width(label, size)
                val x = when (place) {
                    NumberPlace.TOP_LEFT, NumberPlace.BOTTOM_LEFT -> margin
                    NumberPlace.TOP, NumberPlace.BOTTOM -> (g.width - w) / 2
                    else -> g.width - margin - w
                }
                val y = if (place.name.startsWith("TOP")) margin else g.height - margin + size * 0.7f
                val at = g.toPdf(x, y)
                PDPageContentStream(doc, page, AppendMode.APPEND, true, true).use { cs ->
                    cs.setNonStrokingColor(0.2f, 0.2f, 0.2f)
                    cs.beginText()
                    cs.setFont(font, size)
                    cs.setTextMatrix(Matrix(g.ux, g.uy, -g.vx, -g.vy, at.x, at.y))
                    cs.showText(label)
                    cs.endText()
                }
            }
        }
}
