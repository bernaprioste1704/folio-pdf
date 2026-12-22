package app.folio.pdf.pdf

import app.folio.pdf.pdf.Fonts.drawable
import app.folio.pdf.pdf.Fonts.width
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.blend.BlendMode
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotation
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationPopup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.util.Calendar
import java.util.UUID

enum class MarkupKind { HIGHLIGHT, UNDERLINE, STRIKEOUT }

/** Something the reader puts on a page. All positions are display points. */
sealed interface Mark {
    val page: Int

    data class Markup(override val page: Int, val kind: MarkupKind, val boxes: List<Box>, val color: Int) : Mark
    data class Ink(override val page: Int, val strokes: List<List<Pt>>, val color: Int, val width: Float) : Mark
    data class Text(override val page: Int, val at: Pt, val text: String, val size: Float, val color: Int) : Mark
    data class Note(override val page: Int, val at: Pt, val text: String) : Mark

    /** [strokes] are 0..1 across and down [box]. */
    data class Signature(override val page: Int, val box: Box, val strokes: List<List<Pt>>, val color: Int) : Mark
}

data class AnnotInfo(val page: Int, val index: Int, val type: String, val box: Box, val contents: String)

object AnnotOps {
    const val LINE_HEIGHT = 1.25f
    const val NOTE_SIZE = 22f
    private val editable = setOf(
        "Highlight", "Underline", "StrikeOut", "Squiggly", "Ink", "FreeText", "Text", "Stamp",
        "Square", "Circle", "Line", "Polygon", "PolyLine", "Caret",
    )

    fun add(input: File, output: File, password: String?, marks: List<Mark>) =
        PdfEdit.edit(input, output, password, Need.ANNOTATE) { doc ->
            var font: com.tom_roush.pdfbox.pdmodel.font.PDFont? = null
            for (m in marks) {
                val page = doc.getPage(m.page)
                val annot = when (m) {
                    is Mark.Markup -> markup(doc, page, m)
                    is Mark.Ink -> ink(doc, page, m)
                    is Mark.Text -> text(doc, page, m, font ?: Fonts.load(doc).also { font = it })
                    is Mark.Note -> note(doc, page, m)
                    is Mark.Signature -> signature(doc, page, m)
                }
                annot.isPrinted = true
                annot.annotationName = UUID.randomUUID().toString()
                annot.setModifiedDate(Calendar.getInstance())
                // Reassigned because a page without annotations hands out a detached list.
                page.annotations = page.annotations.apply { add(annot) }
            }
        }

    fun list(doc: PDDocument): List<AnnotInfo> = doc.pages.flatMapIndexed { p, page ->
        val g = page.geometry
        runCatching { page.annotations }.getOrDefault(emptyList()).mapIndexedNotNull { i, a ->
            val r = a.rectangle
            if (a.subtype !in editable || r == null || a.isHidden) null
            else AnnotInfo(p, i, a.subtype, g.toDisplay(r.lowerLeftX, r.lowerLeftY, r.upperRightX, r.upperRightY), a.contents.orEmpty())
        }
    }

    fun delete(input: File, output: File, password: String?, target: AnnotInfo) =
        PdfEdit.edit(input, output, password, Need.ANNOTATE) { doc ->
            val page = doc.getPage(target.page)
            val list = page.annotations
            val victim = list[target.index]
            check(victim.subtype == target.type) { "The page changed" }
            page.annotations = list.filter {
                it !== victim && !(it is PDAnnotationPopup && it.cosObject.getDictionaryObject(COSName.PARENT) === victim.cosObject)
            }
        }

    // --- drawing -------------------------------------------------------------------------------

    private fun rgb(c: Int) = floatArrayOf((c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f)
    private fun pdColor(c: Int) = PDColor(rgb(c), PDDeviceRGB.INSTANCE)

    private fun PageGeometry.pdfRect(b: Box): PDRectangle {
        val p = toPdf(b.left, b.top)
        val q = toPdf(b.right, b.bottom)
        return PDRectangle(minOf(p.x, q.x), minOf(p.y, q.y), kotlin.math.abs(p.x - q.x), kotlin.math.abs(p.y - q.y))
    }

    /** Gives [annot] a picture drawn in page coordinates, so every PDF app shows the same thing. */
    private fun appearance(
        doc: PDDocument, annot: PDAnnotation, rect: PDRectangle,
        blend: BlendMode? = null, draw: PDPageContentStream.() -> Unit,
    ) {
        annot.rectangle = rect
        val stream = PDAppearanceStream(doc)
        stream.bBox = rect
        stream.resources = PDResources()
        PDPageContentStream(doc, stream).use { cs ->
            if (blend != null) cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply { blendMode = blend })
            cs.draw()
        }
        annot.appearance = PDAppearanceDictionary().apply { setNormalAppearance(stream) }
    }

    private fun PDPageContentStream.stroke(c: Int) = rgb(c).let { setStrokingColor(it[0], it[1], it[2]) }
    private fun PDPageContentStream.fill(c: Int) = rgb(c).let { setNonStrokingColor(it[0], it[1], it[2]) }
    private fun PDPageContentStream.move(p: Pt) = moveTo(p.x, p.y)
    private fun PDPageContentStream.line(p: Pt) = lineTo(p.x, p.y)

    /** A smooth line through the middle of each pair of points, as the screen draws it. */
    private fun PDPageContentStream.path(points: List<Pt>) {
        move(points[0])
        if (points.size < 3) { line(points.last()); return }
        var from = points[0]
        for (i in 1 until points.lastIndex) {
            val c = points[i]
            val to = Pt((c.x + points[i + 1].x) / 2, (c.y + points[i + 1].y) / 2)
            curveTo(
                from.x + 2f / 3 * (c.x - from.x), from.y + 2f / 3 * (c.y - from.y),
                to.x + 2f / 3 * (c.x - to.x), to.y + 2f / 3 * (c.y - to.y), to.x, to.y,
            )
            from = to
        }
        line(points.last())
    }

    private fun markup(doc: PDDocument, page: PDPage, m: Mark.Markup): PDAnnotation {
        val g = page.geometry
        val annot = PDAnnotationTextMarkup(
            when (m.kind) {
                MarkupKind.HIGHLIGHT -> PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT
                MarkupKind.UNDERLINE -> PDAnnotationTextMarkup.SUB_TYPE_UNDERLINE
                MarkupKind.STRIKEOUT -> PDAnnotationTextMarkup.SUB_TYPE_STRIKEOUT
            },
        )
        annot.color = pdColor(m.color)
        annot.quadPoints = m.boxes.flatMap { b ->
            listOf(g.toPdf(b.left, b.top), g.toPdf(b.right, b.top), g.toPdf(b.left, b.bottom), g.toPdf(b.right, b.bottom))
                .flatMap { listOf(it.x, it.y) }
        }.toFloatArray()
        val area = m.boxes.reduce(Box::union).inset(-2f)
        val blend = if (m.kind == MarkupKind.HIGHLIGHT) BlendMode.MULTIPLY else null
        appearance(doc, annot, g.pdfRect(area), blend) {
            for (b in m.boxes) when (m.kind) {
                MarkupKind.HIGHLIGHT -> {
                    fill(m.color)
                    val r = g.pdfRect(b)
                    addRect(r.lowerLeftX, r.lowerLeftY, r.width, r.height)
                    fill()
                }
                else -> {
                    val y = if (m.kind == MarkupKind.UNDERLINE) b.bottom else (b.top + b.bottom) / 2
                    stroke(m.color)
                    setLineWidth((b.height / 14).coerceIn(0.8f, 3f))
                    move(g.toPdf(b.left, y)); line(g.toPdf(b.right, y)); stroke()
                }
            }
        }
        return annot
    }

    private fun ink(doc: PDDocument, page: PDPage, m: Mark.Ink): PDAnnotation {
        val g = page.geometry
        val strokes = m.strokes.map { s -> s.map { g.toPdf(it.x, it.y) } }
        val annot = PDAnnotationMarkup().apply { cosObject.setName(COSName.SUBTYPE, PDAnnotationMarkup.SUB_TYPE_INK) }
        annot.color = pdColor(m.color)
        annot.setInkList(strokes.map { s -> s.flatMap { listOf(it.x, it.y) }.toFloatArray() }.toTypedArray())
        annot.borderStyle = PDBorderStyleDictionary().apply { width = m.width }
        val all = m.strokes.flatten()
        val area = Box(all.minOf { it.x }, all.minOf { it.y }, all.maxOf { it.x }, all.maxOf { it.y }).inset(-m.width - 1)
        appearance(doc, annot, g.pdfRect(area)) { strokes(strokes, m.color, m.width) }
        return annot
    }

    private fun PDPageContentStream.strokes(strokes: List<List<Pt>>, color: Int, width: Float) {
        stroke(color); setLineWidth(width); setLineCapStyle(1); setLineJoinStyle(1)
        for (s in strokes) if (s.isNotEmpty()) { path(s); stroke() }
    }

    private fun signature(doc: PDDocument, page: PDPage, m: Mark.Signature): PDAnnotation {
        val g = page.geometry
        val b = m.box
        val annot = PDAnnotationMarkup().apply { cosObject.setName(COSName.SUBTYPE, "Stamp") }
        annot.contents = "Signature"
        val strokes = m.strokes.map { s -> s.map { g.toPdf(b.left + it.x * b.width, b.top + it.y * b.height) } }
        val width = (b.height / 40).coerceIn(0.8f, 4f)
        appearance(doc, annot, g.pdfRect(b.inset(-width))) { strokes(strokes, m.color, width) }
        return annot
    }

    private fun text(doc: PDDocument, page: PDPage, m: Mark.Text, font: com.tom_roush.pdfbox.pdmodel.font.PDFont): PDAnnotation {
        val g = page.geometry
        val lines = m.text.replace("\r", "").split('\n').map { font.drawable(it) }
        val annot = PDAnnotationMarkup().apply { cosObject.setName(COSName.SUBTYPE, PDAnnotationMarkup.SUB_TYPE_FREETEXT) }
        annot.contents = m.text
        val c = rgb(m.color)
        annot.cosObject.setString(COSName.DA, "/Helv ${m.size} Tf ${c[0]} ${c[1]} ${c[2]} rg")
        val w = lines.maxOf { font.width(it, m.size) }.coerceAtLeast(4f)
        val area = Box(m.at.x, m.at.y, m.at.x + w, m.at.y + lines.size * m.size * LINE_HEIGHT).inset(-2f)
        appearance(doc, annot, g.pdfRect(area)) {
            fill(m.color)
            beginText()
            setFont(font, m.size)
            lines.forEachIndexed { i, line ->
                val at = g.toPdf(m.at.x, m.at.y + m.size * (0.95f + i * LINE_HEIGHT))
                setTextMatrix(Matrix(g.ux, g.uy, -g.vx, -g.vy, at.x, at.y))
                showText(line)
            }
            endText()
        }
        return annot
    }

    private fun note(doc: PDDocument, page: PDPage, m: Mark.Note): PDAnnotation {
        val g = page.geometry
        val s = NOTE_SIZE
        val x = m.at.x.coerceIn(0f, (g.width - s).coerceAtLeast(0f))
        val y = m.at.y.coerceIn(0f, (g.height - s).coerceAtLeast(0f))
        val annot = PDAnnotationText()
        annot.contents = m.text
        annot.name = PDAnnotationText.NAME_COMMENT
        annot.color = pdColor(0xFFD84D)
        appearance(doc, annot, g.pdfRect(Box(x, y, x + s, y + s))) {
            fun poly(vararg p: Pair<Float, Float>) =
                p.forEachIndexed { i, (px, py) -> g.toPdf(x + px * s, y + py * s).let { if (i == 0) move(it) else line(it) } }
            fill(0xFFD84D); stroke(0x5C4A00); setLineWidth(1f); setLineJoinStyle(1)
            poly(.08f to .1f, .92f to .1f, .92f to .74f, .5f to .74f, .28f to .94f, .28f to .74f, .08f to .74f)
            closePath(); fillAndStroke()
            for (ly in listOf(.32f, .52f)) { poly(.24f to ly, .76f to ly); stroke() }
        }
        return annot
    }
}
