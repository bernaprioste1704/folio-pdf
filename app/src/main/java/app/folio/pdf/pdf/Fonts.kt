package app.folio.pdf.pdf

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font

/** Liberation Sans, which covers Portuguese and the rest of Latin, Greek and Cyrillic. */
object Fonts {
    fun load(doc: PDDocument, subset: Boolean = true): PDFont =
        PDFBoxResourceLoader.getStream("com/tom_roush/pdfbox/resources/ttf/LiberationSans-Regular.ttf")
            .use { PDType0Font.load(doc, it, subset) }

    /** [text] with anything the font cannot draw, such as emoji, replaced by a question mark. */
    fun PDFont.drawable(text: String): String = buildString {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val s = String(Character.toChars(cp))
            i += s.length
            append(
                when {
                    cp == '\t'.code -> "    "
                    Character.isISOControl(cp) || cp == 0xFE0F || cp == 0x200D -> ""
                    runCatching { encode(s) }.isSuccess -> s
                    else -> "?"
                },
            )
        }
    }

    fun PDFont.width(text: String, size: Float) = getStringWidth(text) / 1000f * size
}
