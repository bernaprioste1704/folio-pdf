package app.folio.pdf

import android.graphics.Color
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.folio.pdf.Samples.app
import app.folio.pdf.pdf.*
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class EngineTest {
    @get:Rule val limit: Timeout = Timeout.seconds(40)
    private lateinit var dir: File
    private fun f(name: String) = File(dir, name)
    private fun reader(file: File, pw: String? = null) = PdfReader.open(app, file, pw)
    private fun texts(file: File, pw: String? = null) = reader(file, pw).use { r -> (0 until r.pageCount).map { r.text(it).trim() } }

    @Before fun setUp() { dir = Samples.dir("engine") }

    // --- reading ---

    @Test fun readsTextSizesOutlineAndSearch() = reader(Samples.text(f("a.pdf"))).use { r ->
        assertEquals(3, r.pageCount)
        assertEquals(PDRectangle.A4.width, r.sizes[0].width, 0.1f)
        assertEquals("Página 2 não", r.text(1).trim())
        assertEquals(listOf("Parte 1" to 0, "Parte 2" to 1, "Parte 3" to 2), r.outline().map { it.title to it.page })
        val hit = r.search(2, "pagina 3 NAO").single()
        assertEquals("Página 3 não", hit.snippet.substring(hit.snippetHit))
        val b = hit.boxes.reduce(Box::union)
        assertEquals(150f, b.left, 4f)
        assertTrue("baseline 500 from the bottom", b.bottom in (PDRectangle.A4.height - 505)..(PDRectangle.A4.height - 490))
        assertNotNull(r.charAt(2, b.left + 5, (b.top + b.bottom) / 2, 4f))
    }

    @Test fun wrongFilesAndPasswordsAreToldApart() {
        val junk = f("junk.pdf").apply { writeText("<html>not a pdf</html>") }
        val empty = f("empty.pdf").apply { createNewFile() }
        val locked = Samples.text(f("l.pdf"), owner = "pw", user = "pw")
        for (bad in listOf(junk, empty)) {
            assertThrows(UnreadablePdfException::class.java) { reader(bad) }
            assertThrows(UnreadablePdfException::class.java) { PdfEdit.load(bad, null) }
        }
        assertThrows(LockedPdfException::class.java) { reader(locked) }
        assertThrows(LockedPdfException::class.java) { reader(locked, "no") }
        assertEquals(3, texts(locked, "pw").size)
    }

    // --- marks ---

    /** Draws a page and reports the colour at a display point. */
    private fun colour(file: File, x: Float, y: Float, pw: String? = null) = reader(file, pw).use { r ->
        val bmp = r.renderPage(0, (r.sizes[0].width * 2).toInt())
        bmp.getPixel((x * 2).toInt(), (y * 2).toInt())
    }

    @Test fun marksLandWhereTheyWerePutOnRotatedAndCroppedPages() {
        for (rotation in listOf(0, 90, 180, 270)) for (crop in listOf(null, PDRectangle(40f, 60f, 400f, 600f))) {
            val src = Samples.text(f("r.pdf"), 1, rotation, crop)
            val out = f("out.pdf")
            AnnotOps.add(src, out, null, listOf(
                Mark.Markup(0, MarkupKind.HIGHLIGHT, listOf(Box(50f, 60f, 90f, 80f)), 0xFFD84D),
                Mark.Ink(0, listOf(listOf(Pt(200f, 30f), Pt(200f, 60f), Pt(200f, 90f))), 0xFF0000, 6f),
            ))
            val at = "rotation $rotation crop $crop"
            assertEquals(at, 0xFFFFD84D.toInt(), colour(out, 70f, 70f))
            assertEquals(at, Color.RED, colour(out, 200f, 60f))
            assertEquals(at, Color.WHITE, colour(out, 120f, 70f))
            val listed = PdfEdit.read(out, null) { AnnotOps.list(it) }
            assertEquals(listOf("Highlight", "Ink"), listed.map { it.type })
            assertTrue(at, listed[0].box.contains(70f, 70f))
        }
    }

    @Test fun highlightKeepsTheTextReadable() {
        val src = Samples.text(f("a.pdf"), 1)
        val boxes = reader(src).use { r -> r.search(0, "Página").single().boxes }
        AnnotOps.add(src, f("o.pdf"), null, listOf(Mark.Markup(0, MarkupKind.HIGHLIGHT, boxes, 0xFFD84D)))
        reader(f("o.pdf")).use { r ->
            val b = boxes[0]
            val bmp = r.renderPage(0, (r.sizes[0].width * 2).toInt())
            var dark = 0
            for (x in (b.left * 2).toInt()..(b.right * 2).toInt()) for (y in (b.top * 2).toInt()..(b.bottom * 2).toInt())
                if (Color.luminance(bmp.getPixel(x, y)) < 0.05) dark++
            assertTrue("dark letters under the highlight: $dark", dark > 50)
        }
    }

    @Test fun textNoteAndSignatureAreKeptAndCanBeDeleted() {
        val src = Samples.text(f("a.pdf"), 1)
        AnnotOps.add(src, f("1.pdf"), null, listOf(
            Mark.Text(0, Pt(40f, 40f), "Ação não 😀\nlinha 2", 18f, 0x0000FF),
            Mark.Note(0, Pt(300f, 40f), "lembrar"),
            Mark.Signature(0, Box(40f, 600f, 240f, 700f), listOf(listOf(Pt(0f, .5f), Pt(.5f, .5f), Pt(1f, .5f))), 0x000000),
        ))
        val marks = PdfEdit.read(f("1.pdf"), null) { AnnotOps.list(it) }
        assertEquals(listOf("FreeText", "Text", "Stamp"), marks.map { it.type })
        assertEquals("Ação não 😀\nlinha 2", marks[0].contents)
        assertTrue(Color.luminance(colour(f("1.pdf"), 140f, 650f)) < 0.2)
        AnnotOps.delete(f("1.pdf"), f("2.pdf"), null, marks[2])
        assertEquals(listOf("FreeText", "Text"), PdfEdit.read(f("2.pdf"), null) { AnnotOps.list(it) }.map { it.type })
        assertEquals(Color.WHITE, colour(f("2.pdf"), 140f, 650f))
    }

    // --- passwords ---

    @Test fun editsKeepThePassword() {
        val src = Samples.text(f("a.pdf"), 1, owner = "segredo", user = "segredo")
        AnnotOps.add(src, f("o.pdf"), "segredo", listOf(Mark.Note(0, Pt(9f, 9f), "x")))
        assertThrows(LockedPdfException::class.java) { reader(f("o.pdf")) }
        assertEquals("Página 1 não", texts(f("o.pdf"), "segredo").single())
    }

    @Test fun passwordCanBeAddedAndRemoved() {
        PdfEdit.setPassword(Samples.text(f("a.pdf"), 1), f("p.pdf"), null, "olá123")
        assertThrows(LockedPdfException::class.java) { reader(f("p.pdf")) }
        assertThrows(LockedPdfException::class.java) { PdfEdit.removePassword(f("p.pdf"), f("n.pdf"), "x") }
        PdfEdit.removePassword(f("p.pdf"), f("n.pdf"), "olá123")
        assertEquals("Página 1 não", texts(f("n.pdf")).single())
    }

    @Test fun authorsRestrictionsNeedTheOwnerPassword() {
        val none = AccessPermission(0)
        val src = Samples.text(f("a.pdf"), 2, owner = "dono", permissions = none)
        assertEquals(2, texts(src).size)
        assertThrows(RestrictedPdfException::class.java) { PageOps.extract(src, f("o.pdf"), null, listOf(0)) }
        assertThrows(RestrictedPdfException::class.java) { PdfEdit.removePassword(src, f("o.pdf"), null) }
        assertFalse(f("o.pdf").exists())
        PageOps.extract(src, f("o.pdf"), "dono", listOf(0))
        assertEquals("still opens without a password", 1, texts(f("o.pdf")).size)
        assertThrows("still restricted for everyone else", RestrictedPdfException::class.java) {
            AnnotOps.add(f("o.pdf"), f("p.pdf"), null, listOf(Mark.Note(0, Pt(9f, 9f), "x")))
        }
    }

    // --- pages ---

    @Test fun arrangeReordersTurnsAndAddsBlanks() {
        PageOps.arrange(Samples.text(f("a.pdf")), f("o.pdf"), null, listOf(PagePlan(2, 90), PagePlan(PagePlan.BLANK), PagePlan(0)))
        assertEquals(listOf("Página 3 não", "", "Página 1 não"), texts(f("o.pdf")))
        reader(f("o.pdf")).use { r ->
            assertTrue(r.sizes[0].width > r.sizes[0].height)
            assertEquals(listOf("Parte 1" to 2, "Parte 3" to 0), r.outline().map { it.title to it.page })
        }
    }

    @Test fun removedPagesLeaveNothingBehind() {
        PageOps.extract(Samples.text(f("a.pdf")), f("o.pdf"), null, listOf(1))
        assertEquals(listOf("Página 2 não"), texts(f("o.pdf")))
        PdfEdit.read(f("o.pdf"), null) { doc ->
            val pages = doc.document.objects.map { it.`object` }.filterIsInstance<COSDictionary>()
                .count { it.getCOSName(COSName.TYPE) == COSName.PAGE }
            assertEquals(1, pages)
        }
    }

    @Test fun removingAPageRemovesItsFormAnswers() {
        val form = Samples.form(f("form.pdf"))
        FormOps.fill(form, f("filled.pdf"), null, "nome", "Segredo")
        PageOps.insert(f("filled.pdf"), f("both.pdf"), null, PdfSource(Samples.text(f("t.pdf"), 1), null, "t"), 1)
        PageOps.extract(f("both.pdf"), f("o.pdf"), null, listOf(1))
        PdfEdit.read(f("o.pdf"), null) { assertTrue(FormOps.list(it).isEmpty()); assertTrue(it.documentCatalog.acroForm.fields.isEmpty()) }
    }

    @Test fun mergeAndInsert() {
        val a = PdfSource(Samples.text(f("a.pdf"), 1), null, "a")
        val b = PdfSource(Samples.text(f("b.pdf"), 2, owner = "x", user = "x"), "x", "b")
        PageOps.merge(listOf(b, a), f("m.pdf"))
        assertEquals(listOf("Página 1 não", "Página 2 não", "Página 1 não"), texts(f("m.pdf")))
        PageOps.insert(Samples.text(f("c.pdf"), 3), f("i.pdf"), null, b, 1)
        assertEquals(listOf(1, 1, 2, 2, 3), texts(f("i.pdf")).map { it.filter(Char::isDigit).toInt() })
        val e = assertThrows(SourceException::class.java) { PageOps.merge(listOf(a, b.copy(password = "no")), f("x.pdf")) }
        assertEquals("b", e.source.name)
        assertTrue(e.cause is LockedPdfException)
    }

    // --- finishing ---

    @Test fun watermarkAndNumbersReadUpright() {
        for (r in listOf(0, 90)) {
            val src = Samples.text(f("a.pdf"), 2, r)
            StampOps.watermark(src, f("w.pdf"), null, "CÓPIA", 0.2f)
            StampOps.pageNumbers(f("w.pdf"), f("n.pdf"), null, NumberPlace.BOTTOM_RIGHT, NumberStyle.OF_TOTAL, 1)
            reader(f("n.pdf")).use { rd ->
                assertEquals(1, rd.search(0, "cópia").size)
                val b = rd.search(1, "2 / 2").single().boxes.reduce(Box::union)
                val s = rd.sizes[1]
                assertTrue("wide, not tall: $b", b.width > b.height)
                assertTrue(b.left > s.width * .8f && b.top > s.height * .9f && b.right < s.width && b.bottom < s.height)
            }
        }
    }

    @Test fun compressShrinksPhotosAndKeepsTheLook() {
        val src = Samples.image(f("a.pdf"), Samples.noise(2480, 3508))
        val sizes = Compression.entries.map { CompressOps.compress(src, f("${it.name}.pdf"), null, it); f("${it.name}.pdf").length() }
        assertTrue("$sizes of ${src.length()}", sizes[0] < src.length() && sizes[1] < sizes[0] && sizes[2] < sizes[1])
        val a = colour(src, 300f, 400f)
        val b = colour(f("STRONG.pdf"), 300f, 400f)
        assertEquals(Color.red(a).toFloat(), Color.red(b).toFloat(), 25f)
        assertEquals(Color.blue(a).toFloat(), Color.blue(b).toFloat(), 25f)
    }

    @Test fun formFieldsFillWithAccents() {
        val src = Samples.form(f("a.pdf"))
        val spot = PdfEdit.read(src, null) { FormOps.list(it) }.single()
        assertEquals("nome", spot.name)
        assertTrue(spot.box.contains(150f, PDRectangle.A4.height - 712))
        for (value in listOf("João Conceição", "Łukasz Żółć")) {
            FormOps.fill(src, f("o.pdf"), null, "nome", value)
            assertEquals(value, PdfEdit.read(f("o.pdf"), null) { FormOps.list(it) }.single().value)
            assertTrue(Color.luminance(reader(f("o.pdf")).use { r ->
                val bmp = r.renderPage(0, 1190); var min = Color.WHITE
                for (x in 200..400) for (y in 240..290) if (Color.luminance(bmp.getPixel(x, y)) < Color.luminance(min)) min = bmp.getPixel(x, y)
                min
            }) < 0.3)
        }
    }

    // --- converting ---

    @Test fun picturesBecomePages() {
        val png = f("p.png").also { x -> FileOutputStream(x).use { Samples.noise(400, 200).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        ConvertOps.imagesToPdf(app, listOf(Uri.fromFile(png), Uri.fromFile(png)), f("a4.pdf"), a4 = true)
        ConvertOps.imagesToPdf(app, listOf(Uri.fromFile(png)), f("fit.pdf"), a4 = false)
        reader(f("a4.pdf")).use { assertEquals(2, it.pageCount); assertTrue("turned to suit", it.sizes[0].width > it.sizes[0].height) }
        reader(f("fit.pdf")).use { assertEquals(2f, it.sizes[0].width / it.sizes[0].height, 0.02f); assertEquals(842f * 200 / 72, ConvertOps.pageToImage(it, 0).width.toFloat(), 2f) }
    }

    @Test fun scansBecomeSearchableInPlaceEvenWhenRotated() {
        for (rotation in listOf(0, 90)) {
            var bmp = Samples.scanned("Declaração de rendimentos")
            if (rotation == 90) bmp = android.graphics.Bitmap.createBitmap(
                bmp, 0, 0, bmp.width, bmp.height, android.graphics.Matrix().apply { postRotate(-90f) }, true)
            val src = Samples.image(f("s.pdf"), bmp, rotation)
            assertEquals(1, reader(src).use { OcrOps.recognise(it, src, f("o.pdf"), null) })
            reader(f("o.pdf")).use { r ->
                val b = r.search(0, "rendimentos").single().boxes.reduce(Box::union)
                val s = r.sizes[0]
                assertTrue("$rotation $b in $s", b.width > b.height && b.top / s.height in .15f.. .25f && b.left / s.width > .4f)
            }
        }
    }

    @Test fun longDocumentsOpenQuickly() {
        val file = Samples.text(f("long.pdf"), 1500)
        var t = System.nanoTime()
        fun lap() = ((System.nanoTime() - t) / 1_000_000).also { t = System.nanoTime() }
        reader(file).use { r ->
            val open = lap(); r.renderPage(1400, 1080); val draw = lap()
            for (p in 0 until r.pageCount) r.search(p, "Página 1499")
            val search = lap()
            PdfEdit.read(file, null) { AnnotOps.list(it); FormOps.list(it) }
            val facts = lap()
            AnnotOps.add(file, f("o.pdf"), null, listOf(Mark.Note(3, Pt(9f, 9f), "x")))
            println("LONG open=$open draw=$draw search=$search facts=$facts edit=${lap()}")
            assertTrue("open took $open ms", open < 1500)
        }
    }
}
