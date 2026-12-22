package app.folio.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.platform.app.InstrumentationRegistry
import app.folio.pdf.pdf.Fonts
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import java.io.File
import java.util.Random

object Samples {
    val app: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    fun dir(name: String) = File(app.cacheDir, "test/$name").apply { deleteRecursively(); mkdirs() }

    /** Pages reading "Página N não"; page N may be rotated and cropped. */
    fun text(
        file: File, pages: Int = 3, rotation: Int = 0, crop: PDRectangle? = null,
        owner: String? = null, user: String = "", permissions: AccessPermission = AccessPermission(),
    ): File {
        PDDocument().use { doc ->
            val font = Fonts.load(doc)
            val outline = PDDocumentOutline().also { doc.documentCatalog.documentOutline = it }
            for (n in 1..pages) {
                val page = PDPage(PDRectangle.A4)
                page.rotation = rotation
                crop?.let { page.cropBox = it }
                doc.addPage(page)
                PDPageContentStream(doc, page).use {
                    it.beginText(); it.setFont(font, 24f); it.newLineAtOffset(150f, 500f)
                    it.showText("Página $n não"); it.endText()
                }
                outline.addLast(PDOutlineItem().apply { title = "Parte $n"; destination = PDPageFitDestination().also { d -> d.page = page } })
            }
            if (owner != null) doc.protect(StandardProtectionPolicy(owner, user, permissions).apply { encryptionKeyLength = 128 })
            doc.save(file)
        }
        return file
    }

    /** A picture of text, as a scanner would make it. */
    fun scanned(text: String): Bitmap = Bitmap.createBitmap(1240, 1754, Bitmap.Config.ARGB_8888).also {
        Canvas(it).apply {
            drawColor(Color.WHITE)
            drawText(text, 120f, 400f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 72f; color = Color.BLACK })
        }
    }

    fun noise(w: Int, h: Int): Bitmap {
        val r = Random(1)
        // Large blotches with fine grain, roughly like a photo.
        val px = IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val v = (128 + 80 * Math.sin(x / 90.0) * Math.cos(y / 70.0)).toInt() + r.nextInt(24)
            Color.rgb(v.coerceIn(0, 255), (v / 2 + 60).coerceIn(0, 255), (255 - v).coerceIn(0, 255))
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    fun image(file: File, bitmap: Bitmap, rotation: Int = 0): File {
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4)
            page.rotation = rotation
            doc.addPage(page)
            val img = JPEGFactory.createFromImage(doc, bitmap, 0.98f)
            PDPageContentStream(doc, page).use { it.drawImage(img, 0f, 0f, page.mediaBox.width, page.mediaBox.height) }
            doc.save(file)
        }
        return file
    }

    fun form(file: File): File {
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4)
            doc.addPage(page)
            val form = PDAcroForm(doc).also { doc.documentCatalog.acroForm = it }
            form.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
            form.defaultAppearance = "/Helv 12 Tf 0 g"
            val f = PDTextField(form).apply { partialName = "nome"; defaultAppearance = "/Helv 12 Tf 0 g" }
            f.widgets[0].apply { rectangle = PDRectangle(100f, 700f, 200f, 24f); this.page = page; isPrinted = true }
            page.annotations = listOf(f.widgets[0])
            form.fields = listOf(f)
            doc.save(file)
        }
        return file
    }
}
