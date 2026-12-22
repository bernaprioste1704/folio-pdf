package app.folio.pdf

import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import app.folio.pdf.Samples.app
import app.folio.pdf.data.Export
import app.folio.pdf.pdf.AnnotOps
import app.folio.pdf.pdf.FormOps
import app.folio.pdf.pdf.PdfEdit
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Drives the real app the way other apps and a person would. */
@RunWith(AndroidJUnit4::class)
class OpenWithTest {
    private val ui = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private lateinit var dir: File
    private val library get() = (app.applicationContext as FolioApp).library

    @Before fun setUp() { dir = Samples.dir("open"); library.docs.value.forEach { library.remove(it.id) } }

    private fun sent(file: File) = Export.copyForSharing(app, file, file.name)
    private fun find(s: BySelector): UiObject2 = ui.wait(Until.findObject(s), 6000) ?: throw AssertionError("Not on screen: $s")
    private fun start(i: Intent) = app.startActivity(
        i.setPackage(app.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )

    @Test fun aPdfFromAnotherAppOpens() {
        start(Intent(Intent.ACTION_VIEW).setDataAndType(sent(Samples.text(File(dir, "Fatura.pdf"))), "application/pdf"))
        find(By.text("Fatura")); find(By.text("1 / 3"))
    }

    @Test fun aSharedPdfOpens() {
        start(Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, sent(Samples.text(File(dir, "Bilhete.pdf")))))
        find(By.text("Bilhete"))
    }

    @Test fun severalSharedPdfsMerge() {
        val files = arrayListOf(sent(Samples.text(File(dir, "Um.pdf"), 1)), sent(Samples.text(File(dir, "Dois.pdf"), 2)))
        start(Intent(Intent.ACTION_SEND_MULTIPLE).setType("application/pdf").putParcelableArrayListExtra(Intent.EXTRA_STREAM, files))
        find(By.text("Merge 2 PDFs")).click()
        find(By.text("1 / 3")); find(By.text("Not saved to your phone yet"))
    }

    @Test fun aBrokenFileIsExplainedAndNotListed() {
        start(Intent(Intent.ACTION_VIEW).setDataAndType(sent(File(dir, "x.pdf").apply { writeText("oops") }), "application/pdf"))
        find(By.text("This file can't be read as a PDF"))
        assertTrue(library.docs.value.isEmpty())
    }

    @Test fun aFileThatIsGoneIsExplained() {
        start(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://app.folio.pdf.files/shared/gone.pdf"), "application/pdf"))
        find(By.textContains("didn't work"))
    }

    @Test fun aLockedPdfAsksForItsPassword() {
        start(Intent(Intent.ACTION_VIEW).setDataAndType(sent(Samples.text(File(dir, "Segredo.pdf"), 1, owner = "abc", user = "abc")), "application/pdf"))
        find(By.text("Password for this PDF"))
        find(By.clazz("android.widget.EditText")).text = "wrong"
        find(By.text("Open")).click()
        find(By.text("That password doesn't open it"))
        find(By.clazz("android.widget.EditText")).text = "abc"
        find(By.text("Open")).click()
        find(By.text("Segredo"))
        find(By.desc("Search"))
    }

    @Test fun aFormIsFilledByTappingIt() {
        start(Intent(Intent.ACTION_VIEW).setDataAndType(sent(Samples.form(File(dir, "Form.pdf"))), "application/pdf"))
        find(By.text("Fill in")).click()
        find(By.text("Tap a field to fill it in"))
        val page = find(By.descStartsWith("Page 1 of 1")).visibleBounds
        // The page fills the width below the top bar; the field's centre is 200 pt across and 130 pt down.
        val k = page.width() / PDRectangle.A4.width
        val density = app.resources.displayMetrics.density
        val top = 64 * density + ui.wait(Until.findObject(By.desc("Back")), 2000).visibleBounds.centerY() - 30 * density
        ui.click((200 * k).toInt(), (top + 130 * k).toInt())
        find(By.clazz("android.widget.EditText")).text = "Inês Conceição"
        find(By.text("Done")).click()
        find(By.text("Unsaved changes"))
        val doc = library.docs.value.single()
        assertEquals("Inês Conceição", PdfEdit.read(library.session(doc.id).current, null) { FormOps.list(it) }.single().value)
    }

    @Test fun marksSurviveKeepingANewPdfInFolio() {
        val files = arrayListOf(sent(Samples.text(File(dir, "Um.pdf"), 1)), sent(Samples.text(File(dir, "Dois.pdf"), 1500)))
        start(Intent(Intent.ACTION_SEND_MULTIPLE).setType("application/pdf").putParcelableArrayListExtra(Intent.EXTRA_STREAM, files))
        find(By.text("Merge 2 PDFs")).click()
        find(By.text("Mark up")).click()
        find(By.desc("Pen")).click()
        ui.swipe(300, 900, 700, 1100, 12)
        find(By.desc("Undo"))
        find(By.desc("Back")).click()
        find(By.text("Keep in Folio only")).click()
        find(By.text("Open PDF"))
        val doc = library.docs.value.first { it.source == null }
        assertEquals(listOf("Ink"), PdfEdit.read(library.session(doc.id).current, null) { AnnotOps.list(it) }.map { it.type })
    }
}
