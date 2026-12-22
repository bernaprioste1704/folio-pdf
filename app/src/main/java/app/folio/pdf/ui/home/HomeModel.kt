package app.folio.pdf.ui.home

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.folio.pdf.FolioApp
import app.folio.pdf.data.DocEntry
import app.folio.pdf.data.Export
import app.folio.pdf.data.Passwords
import app.folio.pdf.pdf.*
import app.folio.pdf.ui.viewer.Busy
import app.folio.pdf.ui.viewer.explain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** Brings documents in and makes new ones. Shared by the home and merge screens. */
class HomeModel(app: Application) : AndroidViewModel(app) {
    private val folio = app as FolioApp
    val library = folio.library
    val settings = folio.settings
    var busy by mutableStateOf<Busy?>(null); private set
    var message by mutableStateOf<String?>(null)
    var merging by mutableStateOf<List<DocEntry>>(emptyList())
    private var task: Job? = null

    init { viewModelScope.launch(Dispatchers.IO) { Export.clearOld(folio) } }

    private fun run(label: String, cancellable: Boolean = false, block: suspend () -> Unit) {
        task = viewModelScope.launch {
            busy = Busy(label, cancellable = cancellable)
            try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { message = explain(e) } finally { busy = null }
        }
    }

    fun cancel() { task?.cancel() }

    fun open(uri: Uri, then: (String) -> Unit) = run("Opening") { then(withContext(Dispatchers.IO) { library.import(uri) }.id) }

    fun addToMerge(uris: List<Uri>, then: () -> Unit = {}) = run("Opening") {
        val new = withContext(Dispatchers.IO) { uris.map(library::import) }
        merging = (merging + new).distinctBy { it.id }
        then()
    }

    /** Null when the password is right. */
    suspend fun unlock(doc: DocEntry, password: String): String? = withContext(Dispatchers.IO) {
        val file = library.session(doc.id).current
        try { PdfReader.open(folio, file, password).close(); Passwords[file] = password; null }
        catch (e: Exception) { if (e is LockedPdfException) "That password doesn't open it" else explain(e) }
    }

    /** The first document that still needs its password, if any. */
    suspend fun firstLocked(): DocEntry? = withContext(Dispatchers.IO) {
        merging.firstOrNull { d ->
            val f = library.session(d.id).current
            try { PdfReader.open(folio, f, Passwords[f]).close(); false } catch (e: LockedPdfException) { true } catch (e: Exception) { false }
        }
    }

    fun merge(then: (String) -> Unit) = run("Merging") {
        val doc = make("Merged ${LocalDate.now()}.pdf") { out ->
            PageOps.merge(merging.map { d -> library.session(d.id).current.let { PdfSource(it, Passwords[it], d.name) } }, out)
        }
        merging = emptyList()
        then(doc.id)
    }

    fun fromImages(images: List<Uri>, a4: Boolean, then: (String) -> Unit) = run("Making the PDF", cancellable = true) {
        val doc = make("Photos ${LocalDate.now()}.pdf") { out ->
            val ctx = kotlin.coroutines.coroutineContext
            ConvertOps.imagesToPdf(folio, images, out, a4) { ctx.ensureActive(); busy = busy?.copy(progress = it) }
        }
        then(doc.id)
    }

    fun fromScan(pdf: Uri, then: (String) -> Unit) = run("Saving the scan") {
        val doc = make("Scan ${LocalDate.now()}.pdf") { out -> folio.contentResolver.openInputStream(pdf)!!.use { i -> out.outputStream().use { i.copyTo(it) } } }
        then(doc.id)
    }

    private suspend fun make(name: String, write: suspend (File) -> Unit): DocEntry = withContext(Dispatchers.IO) {
        val temp = File.createTempFile("made", ".pdf", folio.cacheDir)
        try { write(temp); library.create(temp, name) } finally { temp.delete() }
    }

    /** A one-page PDF to open when choosing the default app. */
    suspend fun samplePdf(): Uri = withContext(Dispatchers.IO) {
        val f = File(folio.cacheDir, "sample.pdf")
        com.tom_roush.pdfbox.pdmodel.PDDocument().use { doc ->
            val page = com.tom_roush.pdfbox.pdmodel.PDPage(com.tom_roush.pdfbox.pdmodel.common.PDRectangle.A4).also(doc::addPage)
            val font = Fonts.load(doc)
            com.tom_roush.pdfbox.pdmodel.PDPageContentStream(doc, page).use {
                it.beginText(); it.setFont(font, 30f); it.newLineAtOffset(70f, 700f); it.showText("Folio opens your PDFs now."); it.endText()
                it.beginText(); it.setFont(font, 14f); it.newLineAtOffset(70f, 666f); it.showText("If you chose Always, every PDF you receive opens here."); it.endText()
            }
            PdfEdit.save(doc, f)
        }
        Export.copyForSharing(folio, f, "Welcome to Folio.pdf")
    }
}
