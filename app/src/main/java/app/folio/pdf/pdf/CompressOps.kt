package app.folio.pdf.pdf

import android.graphics.Bitmap
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.File
import java.util.IdentityHashMap
import kotlin.math.roundToInt

enum class Compression(val dpi: Int, val quality: Float) {
    LIGHT(200, 0.85f), BALANCED(150, 0.72f), STRONG(96, 0.55f)
}

object CompressOps {
    /** Shrinks the pictures inside a PDF; text and drawings stay sharp. */
    fun compress(input: File, output: File, password: String?, level: Compression, progress: (Float) -> Unit = {}) =
        PdfEdit.edit(input, output, password, Need.MODIFY) { doc ->
            val done = IdentityHashMap<COSBase, PDImageXObject?>()
            val total = doc.numberOfPages
            doc.pages.forEachIndexed { i, page ->
                val inches = maxOf(page.cropBox.width, page.cropBox.height) / 72f
                page.resources?.let { visit(doc, it, (inches * level.dpi).roundToInt().coerceAtLeast(64), level, done, 0) }
                progress((i + 1f) / total)
            }
        }

    private fun visit(
        doc: PDDocument, res: PDResources, maxSide: Int, level: Compression,
        done: IdentityHashMap<COSBase, PDImageXObject?>, depth: Int,
    ) {
        if (depth > 8) return
        for (name in res.xObjectNames.toList()) {
            val x = runCatching { res.getXObject(name) }.getOrNull() ?: continue
            when (x) {
                is PDImageXObject -> {
                    val key = x.cosObject
                    if (!done.containsKey(key)) done[key] = runCatching { shrink(doc, x, maxSide, level) }.getOrNull()
                    done[key]?.let { res.put(name, it) }
                }
                is PDFormXObject -> if (!done.containsKey(x.cosObject)) {
                    done[x.cosObject] = null
                    x.resources?.let { visit(doc, it, maxSide, level, done, depth + 1) }
                }
            }
        }
    }

    /** A smaller stand-in for [image], or null when it is best left alone. */
    private fun shrink(doc: PDDocument, image: PDImageXObject, maxSide: Int, level: Compression): PDImageXObject? {
        val cos: COSStream = image.cosObject
        val before = cos.length
        // Line art, colour-keyed and print-colour images lose more than they gain as JPEG.
        if (before < 8_000 || image.isStencil || image.bitsPerComponent == 1) return null
        if (cos.getDictionaryObject(COSName.MASK) is COSArray || cos.containsKey(COSName.DECODE)) return null
        if (image.colorSpace.numberOfComponents == 4) return null
        val mask = cos.getItem(COSName.SMASK)
        val scale = minOf(1f, maxSide.toFloat() / maxOf(image.width, image.height))
        // The mask is stored apart from the picture, so read the picture without it.
        if (mask != null) cos.removeItem(COSName.SMASK)
        val full = try {
            image.image
        } finally {
            if (mask != null) cos.setItem(COSName.SMASK, mask)
        }
        val w = (image.width * scale).roundToInt().coerceAtLeast(1)
        val h = (image.height * scale).roundToInt().coerceAtLeast(1)
        val small = if (full.width == w && full.height == h) full else Bitmap.createScaledBitmap(full, w, h, true)
        val out = JPEGFactory.createFromImage(doc, small, level.quality)
        if (small !== full) small.recycle()
        full.recycle()
        if (out.cosObject.length > before * 0.9) return null
        if (mask != null) out.cosObject.setItem(COSName.SMASK, mask)
        return out
    }
}
