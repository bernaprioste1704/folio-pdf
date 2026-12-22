package app.folio.pdf

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.folio.pdf.Samples.app
import app.folio.pdf.data.EditSession
import app.folio.pdf.data.Library
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LibraryTest {
    private lateinit var dir: File
    @Before fun setUp() { dir = Samples.dir("library") }

    private fun EditSession.edit(text: String) = commit(draft().apply { writeText(text) })

    @Test fun aReceivedFileStillOpensAfterTheOriginalIsGone() {
        val src = Samples.text(File(dir, "fatura.pdf"))
        val doc = Library(app, File(dir, "lib")).import(Uri.fromFile(src))
        assertTrue(src.delete())
        val again = Library(app, File(dir, "lib"))
        assertEquals("fatura.pdf", again.docs.value.single().name)
        assertTrue(again.session(doc.id).current.length() > 0)
    }

    @Test fun openingTheSameDocumentAgainKeepsThePlace() {
        val lib = Library(app, File(dir, "lib"))
        val src = Samples.text(File(dir, "a.pdf"))
        val first = lib.import(Uri.fromFile(src))
        lib.update(first.id) { it.copy(page = 2, bookmarks = listOf(1)) }
        val second = lib.import(Uri.fromFile(src))
        assertEquals(first.id, second.id)
        assertEquals(2, second.page)
        assertEquals(1, lib.docs.value.size)
    }

    @Test fun undoRedoAndUnsavedEditsSurviveARestart() {
        File(dir, "doc.pdf").writeText("0")
        fun session() = EditSession(dir)
        fun now() = session().current.readText()
        assertFalse(session().canUndo)
        for (t in listOf("1", "2", "3")) session().edit(t)
        session().undo(); session().undo()
        assertEquals("1", now())
        session().redo(); assertEquals("2", now())
        session().edit("2b"); assertFalse(session().canRedo)
        repeat(3) { session().undo() }
        assertEquals("0", now()); assertFalse(session().canUndo); assertFalse(session().hasEdits)
        session().edit("x"); assertEquals("x", now()); assertTrue(session().canUndo)
        session().settle()
        assertEquals("x", File(dir, "doc.pdf").readText()); assertFalse(session().hasEdits)
    }

    @Test fun longHistoriesStopRatherThanLeapBack() {
        File(dir, "doc.pdf").writeText("0")
        val s = EditSession(dir)
        repeat(EditSession.LIMIT + 5) { s.edit("${it + 1}") }
        while (s.canUndo) s.undo()
        assertEquals("6", s.current.readText())
        assertTrue(s.hasEdits)
    }

    @Test fun savingMakesTheEditTheDocument() {
        val lib = Library(app, File(dir, "lib"))
        val src = Samples.text(File(dir, "a.pdf"))
        val doc = lib.import(Uri.fromFile(src))
        val edited = Samples.text(File(dir, "b.pdf"), 1)
        lib.session(doc.id).commit(lib.session(doc.id).draft().also { edited.copyTo(it) })
        assertTrue(lib.canOverwrite(lib.get(doc.id)!!))
        lib.write(lib.session(doc.id).current, Uri.fromFile(src))
        lib.saved(doc.id, Uri.fromFile(src))
        assertArrayEquals(edited.readBytes(), src.readBytes())
        assertEquals(doc.id, lib.import(Uri.fromFile(src)).id)
    }

    @Test fun folioIsOfferedForPdfsAndCannotReachTheInternet() {
        val pm = app.packageManager
        fun offered(i: Intent) = pm.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY).any { it.activityInfo.packageName == app.packageName }
        val pdf = Uri.parse("content://com.whatsapp.provider.media/item/123")
        assertTrue(offered(Intent(Intent.ACTION_VIEW).setDataAndType(pdf, "application/pdf")))
        assertTrue(offered(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://x/files/a.pdf"), "application/octet-stream")))
        assertFalse(offered(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://x/files/a.zip"), "application/octet-stream")))
        assertTrue(offered(Intent(Intent.ACTION_SEND).setType("application/pdf")))
        assertTrue(offered(Intent(Intent.ACTION_SEND_MULTIPLE).setType("application/pdf")))
        val asked = pm.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertFalse(asked.contains(android.Manifest.permission.INTERNET))
    }
}
