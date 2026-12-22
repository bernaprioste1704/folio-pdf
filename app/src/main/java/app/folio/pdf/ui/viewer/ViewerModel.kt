package app.folio.pdf.ui.viewer

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.folio.pdf.FolioApp
import app.folio.pdf.data.Export
import app.folio.pdf.data.Passwords
import app.folio.pdf.data.SavedSignature
import app.folio.pdf.pdf.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

sealed interface Phase {
    data object Loading : Phase
    data class NeedsPassword(val wrong: Boolean) : Phase
    data class Failed(val message: String) : Phase
    data object Ready : Phase
}

enum class MarkTool { HIGHLIGHT, UNDERLINE, STRIKEOUT, PEN, TEXT, NOTE, ERASE }

/** Something being positioned before it is put on the page. */
sealed interface Placing {
    val page: Int
    data class Sign(override val page: Int, val box: Box, val signature: SavedSignature, val color: Int) : Placing
    data class Write(override val page: Int, val at: Pt, val text: String, val size: Float, val color: Int) : Placing

    fun mark(): Mark = when (this) {
        is Sign -> Mark.Signature(page, box, signature.points, color)
        is Write -> Mark.Text(page, at, text, size, color)
    }
}

data class Busy(val label: String, val progress: Float? = null, val cancellable: Boolean = false)
data class Facts(val annots: List<AnnotInfo> = emptyList(), val spots: List<FormSpot> = emptyList(), val signed: Boolean = false, val canCopy: Boolean = true, val encrypted: Boolean = false)

fun explain(e: Throwable): String = when (e) {
    is SourceException -> when (e.cause) {
        is LockedPdfException -> "“${e.source.name}” needs its password"
        is RestrictedPdfException -> "The author of “${e.source.name}” does not allow this"
        else -> "“${e.source.name}” can't be read"
    }
    is UnreadablePdfException, is LockedPdfException, is RestrictedPdfException -> e.message!!
    is OutOfMemoryError -> "This PDF is too large for that"
    is java.io.IOException -> if (e.message?.contains("ENOSPC") == true) "Your phone is out of storage" else "That didn't work: ${e.message}"
    else -> "That didn't work on this PDF"
}

class ViewerModel(app: Application, val id: String) : AndroidViewModel(app), CanvasActions {
    private val folio = app as FolioApp
    private val library = folio.library
    val settings = folio.settings
    private val session = library.session(id)
    private val writing = Mutex()

    var phase by mutableStateOf<Phase>(Phase.Loading); private set
    var reader by mutableStateOf<PdfReader?>(null); private set
    var version by mutableIntStateOf(0); private set
    var entry by mutableStateOf(library.get(id)); private set
    val state = ViewerState(entry?.page ?: 0)

    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set
    var edited by mutableStateOf(false); private set
    var canOverwrite by mutableStateOf(false); private set
    /** Made in Folio and not yet saved anywhere the user can see. */
    val unsavedNew get() = entry?.source == null
    val dirty get() = edited || unsavedNew || pending.isNotEmpty()

    var outline by mutableStateOf<List<OutlineItem>>(emptyList()); private set
    var facts by mutableStateOf(Facts()); private set
    var busy by mutableStateOf<Busy?>(null); private set
    var message by mutableStateOf<String?>(null)
    var pageText by mutableStateOf(""); private set
    var barsShown by mutableStateOf(true)

    var selection by mutableStateOf<Selection?>(null)
    var openLink by mutableStateOf<String?>(null)
    var openNote by mutableStateOf<AnnotInfo?>(null)
    var openSpot by mutableStateOf<FormSpot?>(null)
    var openText by mutableStateOf<Pair<Int, Pt>?>(null)
    var openNewNote by mutableStateOf<Pair<Int, Pt>?>(null)
    /** Waiting for the owner password before trying again. */
    var restricted by mutableStateOf<(() -> Unit)?>(null)

    var marking by mutableStateOf(false); private set
    var filling by mutableStateOf(false)
    var markTool by mutableStateOf(MarkTool.HIGHLIGHT)
    var lightColor by mutableIntStateOf(0xFFD84D)
    var inkColor by mutableIntStateOf(0x2536C9)
    var penWidth by mutableStateOf(2.5f)
    var placing by mutableStateOf<Placing?>(null)
    val pending = mutableStateListOf<Mark>()
    private val settling = mutableStateListOf<Pair<Int, Mark>>()
    private var stroke by mutableStateOf<Mark?>(null)
    val shownMarks get() = settling.map { it.second } + pending + listOfNotNull(stroke)

    private val links = HashMap<Int, List<PageLink>>()
    private var factsJob: Job? = null
    private var task: Job? = null

    init { open(null) }

    // --- opening ---

    fun open(password: String?) {
        viewModelScope.launch {
            try {
                val file = session.current
                val pw = password ?: Passwords[file]
                val r = withContext(Dispatchers.IO) { PdfReader.open(folio, file, pw) }
                Passwords[file] = pw
                show(r)
            } catch (e: LockedPdfException) {
                library.update(id) { it.copy(locked = true) }
                phase = Phase.NeedsPassword(password != null)
            } catch (e: Exception) {
                phase = Phase.Failed(explain(e))
                // Never opened, so there is nothing worth listing under Files.
                if (e is UnreadablePdfException && entry?.pages == 0) library.remove(id)
            }
        }
    }

    private suspend fun show(next: PdfReader) {
        val old = reader
        version++
        reader = next
        phase = Phase.Ready
        selection = null
        synchronized(links) { links.clear() }
        refreshFlags()
        withContext(Dispatchers.IO) { old?.close() }
        library.update(id) { it.copy(pages = next.pageCount, locked = Passwords[session.current] != null, bookmarks = it.bookmarks.filter { b -> b < next.pageCount }) }
        entry = library.get(id)
        inspect(next)
    }

    private fun refreshFlags() {
        canUndo = session.canUndo; canRedo = session.canRedo; edited = session.hasEdits
    }

    private fun inspect(r: PdfReader) {
        factsJob?.cancel()
        factsJob = viewModelScope.launch(Dispatchers.IO) {
            val file = session.current
            val pw = Passwords[file]
            runCatching { r.outline() }.onSuccess { outline = it }
            runCatching {
                if (pw == null) FileOutputStream(library.thumbnail(id)).use { r.renderPage(0, 360).compress(Bitmap.CompressFormat.PNG, 100, it) }
                else library.thumbnail(id).delete()
            }
            canOverwrite = entry?.let(library::canOverwrite) == true
            ensureActive()
            runCatching {
                PdfEdit.read(file, pw) { doc ->
                    Facts(
                        AnnotOps.list(doc), FormOps.list(doc), doc.signatureDictionaries.isNotEmpty(),
                        !doc.isEncrypted || doc.currentAccessPermission.run { isOwnerPermission || canExtractContent() }, doc.isEncrypted,
                    )
                }
            }.onSuccess { ensureActive(); facts = it }
        }
    }

    fun rememberPlace(page: Int) {
        library.update(id) { it.copy(page = page) }
        val r = reader ?: return
        viewModelScope.launch(Dispatchers.IO) { runCatching { r.text(page).take(1500) }.onSuccess { pageText = it } }
    }

    fun toggleBookmark(page: Int) {
        library.update(id) { it.copy(bookmarks = if (page in it.bookmarks) it.bookmarks - page else (it.bookmarks + page).sorted()) }
        entry = library.get(id)
    }

    // --- changing the document ---

    private fun run(label: String, cancellable: Boolean = false, block: suspend () -> Unit) {
        task = viewModelScope.launch {
            busy = Busy(label, cancellable = cancellable)
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                message = explain(e)
            } finally { busy = null }
        }
    }

    fun cancelTask() { task?.cancel() }
    private fun progress(p: Float) { busy = busy?.copy(progress = p) }

    /**
     * Makes a new version with [change]. The result is opened before it counts, so a failed edit
     * can never replace a good document.
     */
    private suspend fun apply(newPassword: ((String?) -> String?) = { it }, change: suspend (File, File, String?) -> Unit) {
        writing.withLock {
            val input = session.current
            val pw = Passwords[input]
            val draft = session.draft()
            val after = newPassword(pw)
            val next = withContext(Dispatchers.IO) {
                try {
                    change(input, draft, pw)
                    ensureActive()
                    PdfReader.open(folio, draft, after).close()
                } catch (e: Throwable) { draft.delete(); throw e }
                withContext(NonCancellable) {
                    session.commit(draft)
                    Passwords[session.current] = after
                    PdfReader.open(folio, session.current, after)
                }
            }
            withContext(NonCancellable) { show(next) }
        }
    }

    /** As [apply], with a busy card, and asking for the owner password when the author restricted this. */
    fun edit(label: String, done: String? = null, cancellable: Boolean = false, newPassword: (String?) -> String? = { it }, change: suspend (File, File, String?) -> Unit) {
        val again = { edit(label, done, cancellable, newPassword, change) }
        run(label, cancellable) {
            try {
                apply(newPassword, change)
                if (done != null) message = done
            } catch (e: RestrictedPdfException) { restricted = again }
        }
    }

    fun unlockEditing(ownerPassword: String) {
        val retry = restricted ?: return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { PdfEdit.read(session.current, ownerPassword, Need.OWNER) { } }.isSuccess
            }
            if (!ok) { message = "That isn't the owner password"; return@launch }
            Passwords[session.current] = ownerPassword
            restricted = null
            retry()
        }
    }

    fun undo() {
        if (pending.isNotEmpty()) { pending.removeAt(pending.lastIndex); return }
        step { undo() }
    }
    fun redo() = step { redo() }

    private fun step(move: app.folio.pdf.data.EditSession.() -> Unit) = run("One moment") {
        writing.withLock {
            settling.clear()
            session.move()
            show(withContext(Dispatchers.IO) { PdfReader.open(folio, session.current, Passwords[session.current]) })
        }
    }

    // --- marks ---

    fun startMarking(tool: MarkTool = markTool) { selection = null; filling = false; markTool = tool; marking = true; barsShown = true }

    fun stopMarking() { flush(); marking = false }

    /** Writes what was drawn into the document. */
    fun flush() {
        placing?.let { pending += it.mark(); placing = null }
        if (pending.isEmpty()) return
        val batch = pending.toList()
        add(batch) { pending.clear() }
    }

    private fun add(marks: List<Mark>, handedOver: () -> Unit = {}) {
        val again = { add(marks, handedOver) }
        viewModelScope.launch {
            // Kept on screen until the page has been redrawn with them in it.
            try {
                settling += marks.map { Int.MAX_VALUE to it }
                handedOver()
                apply { i, o, pw -> AnnotOps.add(i, o, pw, marks) }
                val now = version
                settling.replaceAll { if (it.second in marks) now to it.second else it }
            } catch (e: RestrictedPdfException) {
                settling.removeAll { it.second in marks }; restricted = again
            } catch (e: Throwable) {
                settling.removeAll { it.second in marks }
                if (e is CancellationException) throw e
                pending.addAll(0, marks)
                message = explain(e)
            }
        }
    }

    fun rendered(v: Int, page: Int) { settling.removeAll { it.first <= v && it.second.page == page } }

    fun markSelection(kind: MarkupKind) {
        val s = selection ?: return
        selection = null
        add(listOf(Mark.Markup(s.page, kind, s.boxes, if (kind == MarkupKind.HIGHLIGHT) lightColor else if (kind == MarkupKind.STRIKEOUT) 0xD92D20 else inkColor)))
    }

    fun addNote(page: Int, at: Pt, text: String) { if (text.isNotBlank()) add(listOf(Mark.Note(page, at, text.trim()))) }

    fun delete(a: AnnotInfo) = edit("Deleting") { i, o, pw -> AnnotOps.delete(i, o, pw, a) }

    fun place(sig: SavedSignature, color: Int) {
        val page = state.currentPage
        val size = reader?.sizes?.getOrNull(page) ?: return
        val centre = state.toPage(androidx.compose.ui.geometry.Offset(state.viewport.width / 2f, state.viewport.height * .45f), page)!!.second
        val w = (state.viewport.width * .5f / state.scale(page)).coerceAtMost(size.width * .6f)
        val h = (w / sig.aspect).coerceAtMost(size.height * .4f)
        placing = Placing.Sign(page, inside(Box(centre.x - w / 2, centre.y - h / 2, centre.x + w / 2, centre.y + h / 2), size), sig, color)
    }

    fun placeText(page: Int, at: Pt, text: String) {
        if (text.isBlank()) return
        val size = 15f / state.scale(page) * getApplication<Application>().resources.displayMetrics.density
        placing = Placing.Write(page, at, text.trimEnd(), size.coerceIn(6f, 60f), inkColor)
    }

    fun confirmPlacing() {
        val m = placing?.mark() ?: return
        placing = null
        if (marking) pending += m else add(listOf(m))
    }

    fun inside(b: Box, size: PageSize): Box {
        val dx = if (b.left < 0) -b.left else if (b.right > size.width) size.width - b.right else 0f
        val dy = if (b.top < 0) -b.top else if (b.bottom > size.height) size.height - b.bottom else 0f
        return Box(b.left + dx, b.top + dy, b.right + dx, b.bottom + dy)
    }

    // --- touches on the page ---

    override fun tapOutside() { if (selection != null) selection = null else if (!marking && !filling) barsShown = !barsShown }

    override fun tap(page: Int, at: Pt) {
        val r = reader ?: return
        val slop = 10f * getApplication<Application>().resources.displayMetrics.density / state.scale(page)
        if (marking) when (markTool) {
            MarkTool.TEXT -> { if (placing != null) confirmPlacing() else openText = page to at; return }
            MarkTool.NOTE -> { openNewNote = page to at; return }
            MarkTool.ERASE -> { erase(page, at, slop); return }
            else -> return
        }
        if (selection != null) { selection = null; return }
        facts.spots.firstOrNull { it.page == page && it.box.contains(at.x, at.y, slop / 3) }?.let { spot ->
            when {
                spot.kind == FieldKind.CHECK -> fill(spot, if (spot.value == FormOps.OFF) FormOps.ON else FormOps.OFF)
                spot.kind == FieldKind.RADIO -> spot.option?.let { fill(spot, it) }
                else -> openSpot = spot
            }
            return
        }
        facts.annots.lastOrNull { it.page == page && it.box.contains(at.x, at.y, slop / 3) }?.let { openNote = it; return }
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                val all = synchronized(links) { links[page] } ?: runCatching { r.links(page) }.getOrDefault(emptyList()).also { synchronized(links) { links[page] = it } }
                all.firstOrNull { it.box.contains(at.x, at.y, slop / 3) }
            }
            when {
                found?.page != null -> state.goToPage(found.page)
                found?.uri != null -> openLink = found.uri
                !filling -> barsShown = !barsShown
            }
        }
    }

    private fun erase(page: Int, at: Pt, slop: Float) {
        val own = pending.indexOfLast { it.page == page && it.near(at, slop) }
        if (own >= 0) { pending.removeAt(own); return }
        val a = facts.annots.lastOrNull { it.page == page && it.box.contains(at.x, at.y, slop) }
        if (a == null) { message = "Tap a mark to erase it"; return }
        delete(a)
    }

    private fun Mark.near(p: Pt, slop: Float): Boolean = when (this) {
        is Mark.Markup -> boxes.any { it.contains(p.x, p.y, slop) }
        is Mark.Ink -> strokes.any { s -> s.any { kotlin.math.hypot(it.x - p.x, it.y - p.y) < slop + width } }
        is Mark.Signature -> box.contains(p.x, p.y, slop)
        is Mark.Text -> Box(at.x, at.y, at.x + size * .55f * text.lines().maxOf { it.length }, at.y + size * 1.25f * text.lines().size).contains(p.x, p.y, slop)
        is Mark.Note -> Box(at.x, at.y, at.x + AnnotOps.NOTE_SIZE, at.y + AnnotOps.NOTE_SIZE).contains(p.x, p.y, slop)
    }

    // Text lookups for selection and highlighting run one at a time, always for the latest finger position.
    private var anchor: IntRange? = null
    private var lookup: Job? = null

    override fun longPress(page: Int, at: Pt) {
        if (marking || filling) return
        val r = reader ?: return
        viewModelScope.launch {
            val s = withContext(Dispatchers.IO) {
                runCatching {
                    val text = r.text(page)
                    val word = r.charAt(page, at.x, at.y, 8f)?.let { TextSearch.wordAt(text, it) } ?: return@runCatching null
                    Selection(page, word, r.boxes(page, word), text.substring(word))
                }.getOrNull()
            }
            if (s != null && s.boxes.isNotEmpty()) { selection = s; anchor = s.range }
            else if (pageText.isBlank()) message = "This page is a picture. Use Recognise text to select words."
        }
    }

    override fun dragSelection(start: Boolean, at: Pt) {
        val s = selection ?: return
        val r = reader ?: return
        if (lookup?.isActive == true) return
        lookup = viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val i = r.charAt(s.page, at.x, at.y, 14f) ?: return@launch
                val range = if (start) minOf(i, s.range.last)..s.range.last else s.range.first..maxOf(i, s.range.first)
                if (range == s.range) return@launch
                val next = Selection(s.page, range, r.boxes(s.page, range), r.text(s.page).substring(range))
                if (next.boxes.isNotEmpty()) selection = next
            }
        }
    }

    private var from: Pt? = null
    private var fromChar: Int? = null
    private var line: ArrayList<Pt> = ArrayList()

    override fun draw(phase: DrawPhase, page: Int, at: Pt) {
        val r = reader ?: return
        val kind = when (markTool) {
            MarkTool.HIGHLIGHT -> MarkupKind.HIGHLIGHT
            MarkTool.UNDERLINE -> MarkupKind.UNDERLINE
            MarkTool.STRIKEOUT -> MarkupKind.STRIKEOUT
            else -> null
        }
        if (phase == DrawPhase.CANCEL) { lookup?.cancel(); stroke = null; return }
        if (markTool == MarkTool.PEN) {
            if (phase == DrawPhase.START) line = arrayListOf(at)
            else line.lastOrNull()?.let { if (kotlin.math.hypot(it.x - at.x, it.y - at.y) > .4f) line += at }
            val ink = Mark.Ink(page, listOf(line.toList()), inkColor, penWidth)
            if (phase == DrawPhase.END) { stroke = null; pending += ink } else stroke = ink
            return
        }
        if (kind == null) return
        if (phase == DrawPhase.START) { from = at; fromChar = null; stroke = null }
        if (phase != DrawPhase.END && lookup?.isActive == true) return
        val before = lookup
        lookup = viewModelScope.launch {
            before?.join()
            val a = from ?: return@launch
            val m = withContext(Dispatchers.IO) {
                runCatching {
                    val first = fromChar ?: r.charAt(page, a.x, a.y, 12f)?.also { fromChar = it }
                    val color = if (kind == MarkupKind.HIGHLIGHT) lightColor else if (kind == MarkupKind.STRIKEOUT) 0xD92D20 else inkColor
                    if (first == null) {
                        // Nothing to follow here (a scan or a blank spot): mark the area itself.
                        val b = Box(minOf(a.x, at.x), minOf(a.y, at.y), maxOf(a.x, at.x), maxOf(a.y, at.y))
                        if (b.width < 3) null else Mark.Markup(page, kind, listOf(if (b.height < 8) Box(b.left, b.top - 7, b.right, b.bottom + 7) else b), color)
                    } else {
                        val i = r.charAt(page, at.x, at.y, 16f)
                        if (i == null) stroke as? Mark.Markup
                        else r.boxes(page, minOf(first, i)..maxOf(first, i)).takeIf { it.isNotEmpty() }?.let { Mark.Markup(page, kind, it, color) }
                    }
                }.getOrNull()
            }
            if (phase == DrawPhase.END) { stroke = null; if (m != null) pending += m } else if (m != null) stroke = m
        }
    }

    // --- forms ---

    fun fill(spot: FormSpot, value: String) {
        if (value != spot.value) edit("Filling in") { i, o, pw -> FormOps.fill(i, o, pw, spot.name, value) }
    }

    // --- search ---

    var query by mutableStateOf(""); private set
    var hits by mutableStateOf<List<SearchHit>>(emptyList()); private set
    var hit by mutableIntStateOf(0); private set
    var searching by mutableStateOf(false); private set
    /** Set when a finished search saw no text at all, which means the document is a scan. */
    var noText by mutableStateOf(false); private set
    private var searchJob: Job? = null

    fun search(q: String) {
        query = q
        searchJob?.cancel()
        hits = emptyList(); hit = 0; noText = false
        val r = reader
        if (q.isBlank() || r == null) { searching = false; return }
        searching = true
        val start = state.currentPage
        searchJob = viewModelScope.launch {
            kotlinx.coroutines.delay(250)
            val found = ArrayList<SearchHit>()
            var any = false
            for (p in 0 until r.pageCount) {
                val here = withContext(Dispatchers.IO) { runCatching { any = any || r.text(p).isNotBlank(); r.search(p, q) }.getOrDefault(emptyList()) }
                if (here.isNotEmpty()) {
                    val first = found.none { it.page >= start }
                    found += here
                    hits = found.toList()
                    if (first && p >= start) showHit(found.size - here.size)
                }
                if (found.size > 2000) break
            }
            if (found.isNotEmpty() && found.none { it.page >= start }) showHit(0)
            noText = !any
            searching = false
        }
    }

    fun showHit(i: Int) {
        if (hits.isEmpty()) return
        hit = (i + hits.size) % hits.size
        hits[hit].let { h -> h.boxes.firstOrNull()?.let { state.reveal(h.page, it) } ?: state.goToPage(h.page) }
    }

    // --- saving and sending ---

    val suggestedName: String
        get() = (entry?.name ?: "Document.pdf").let { n ->
            if (unsavedNew) Export.safe(n) else Export.safe(n.removeSuffix(".pdf").removeSuffix(".PDF") + " (edited)")
        }

    /** Runs after pending marks have landed. */
    private suspend fun settled() {
        flush()
        // The first lock is taken by the write that flush started.
        kotlinx.coroutines.yield()
        while (settling.any { it.first == Int.MAX_VALUE }) kotlinx.coroutines.delay(30)
    }

    /** Saves to [target]. A copy becomes a document of its own; [done] receives the one to show. */
    fun saveAs(target: Uri, done: (String) -> Unit) = run("Saving") {
        settled()
        if (pending.isNotEmpty()) return@run
        val newId = withContext(Dispatchers.IO) {
            val file = session.current
            library.write(file, target)
            if (unsavedNew) { val pw = Passwords[file]; library.saved(id, target); Passwords[session.current] = pw; id }
            else {
                val pw = Passwords[file]
                val copy = library.create(file, suggestedName, target.toString())
                library.saved(copy.id, target)
                library.update(copy.id) { it.copy(page = state.currentPage, bookmarks = entry?.bookmarks.orEmpty()) }
                Passwords[library.session(copy.id).current] = pw
                revert()
                copy.id
            }
        }
        entry = library.get(id)
        if (newId == id) reopenQuietly()
        message = "Saved"
        done(newId)
    }

    fun overwrite(done: () -> Unit = {}) = run("Saving") {
        settled()
        if (pending.isNotEmpty()) return@run
        withContext(Dispatchers.IO) {
            val target = Uri.parse(entry!!.source)
            val pw = Passwords[session.current]
            library.write(session.current, target)
            library.saved(id, target)
            Passwords[session.current] = pw
        }
        entry = library.get(id)
        reopenQuietly()
        message = "Saved"
        done()
    }

    /** The file moved from the edits folder to its place; point the reader at it. */
    private suspend fun reopenQuietly() = show(withContext(Dispatchers.IO) { PdfReader.open(folio, session.current, Passwords[session.current]) })

    /** Leaves the document in Folio, once everything drawn has been written into it. */
    fun keep(done: () -> Unit) = run("Saving") { settled(); if (pending.isEmpty()) done() }

    fun discard() { pending.clear(); placing = null; folio.scope.launch(Dispatchers.IO) { revert() } }

    /** Drops the edits and makes the file list describe the original again. */
    private fun revert() {
        session.discard()
        val file = session.current
        val pw = Passwords[file]
        library.update(id) { it.copy(locked = pw != null) }
        runCatching {
            PdfReader.open(folio, file, pw).use { r ->
                if (pw == null) FileOutputStream(library.thumbnail(id)).use { r.renderPage(0, 360).compress(Bitmap.CompressFormat.PNG, 100, it) }
                library.update(id) { it.copy(pages = r.pageCount, page = it.page.coerceAtMost(r.pageCount - 1)) }
            }
        }
    }
    fun deleteDocument() { library.remove(id) }

    fun share(go: (Uri) -> Unit) = run("Preparing") {
        settled()
        go(withContext(Dispatchers.IO) { Export.copyForSharing(folio, session.current, entry?.name ?: "Document.pdf") })
    }

    fun print(go: (File) -> Unit) {
        val again = { print(go) }
        run("Preparing") {
            settled()
            try { go(withContext(Dispatchers.IO) { Export.printable(folio, session.current, Passwords[session.current]) }) }
            catch (e: RestrictedPdfException) { restricted = again }
        }
    }

    // --- tools ---

    fun compress(level: Compression): Unit = run("Compressing", cancellable = true) {
        try {
            val before = session.current.length()
            apply { i, o, pw ->
                val ctx = kotlin.coroutines.coroutineContext
                CompressOps.compress(i, o, pw, level) { ctx.ensureActive(); progress(it) }
                if (o.length() >= before * 0.98) throw NothingToGain()
            }
            message = "Now ${size(session.current.length())}, was ${size(before)}"
        } catch (e: NothingToGain) { message = "This PDF is already as small as it gets"
        } catch (e: RestrictedPdfException) { restricted = { compress(level) } }
    }

    private class NothingToGain : Exception()

    fun recognise(): Unit = run("Reading the pages", cancellable = true) {
        val r = reader ?: return@run
        try {
            var count = 0
            apply { i, o, pw ->
                val job = kotlin.coroutines.coroutineContext[Job]!!
                count = OcrOps.recognise(r, i, o, pw, ::progress) { !job.isActive }
                job.ensureActive()
                if (count == 0) throw NothingToGain()
            }
            message = if (count == 1) "1 page is now searchable" else "$count pages are now searchable"
        } catch (e: NothingToGain) { message = "No pages needed it, or no text was found"
        } catch (e: RestrictedPdfException) { restricted = { recognise() } }
    }

    fun toImages(pages: List<Int>): Unit = run("Saving photos", cancellable = true) {
        val r = reader ?: return@run
        if (!facts.canCopy) { restricted = { toImages(pages) }; return@run }
        val name = (entry?.name ?: "Document").removeSuffix(".pdf").let { Export.safe(it).removeSuffix(".pdf") }
        withContext(Dispatchers.IO) {
            pages.forEachIndexed { n, p ->
                ensureActive()
                val bmp = ConvertOps.pageToImage(r, p)
                Export.saveImage(folio, bmp, name, "$name-${p + 1}.jpg")
                bmp.recycle()
                progress((n + 1f) / pages.size)
            }
        }
        message = "Saved to Gallery, in Pictures/Folio/$name"
    }

    fun split(parts: List<List<Int>>, folder: Uri) {
        val again = { split(parts, folder) }
        run("Splitting", cancellable = true) {
            settled()
            val name = (entry?.name ?: "Document").removeSuffix(".pdf")
            try {
                withContext(Dispatchers.IO) {
                    val file = session.current
                    parts.forEachIndexed { n, pages ->
                        ensureActive()
                        val temp = File.createTempFile("part", ".pdf", folio.cacheDir)
                        try {
                            PageOps.extract(file, temp, Passwords[file], pages)
                            val label = if (pages.size == 1) "${pages[0] + 1}" else "${pages.first() + 1}-${pages.last() + 1}"
                            Export.saveInFolder(folio, folder, temp, "$name ($label)")
                        } finally { temp.delete() }
                        progress((n + 1f) / parts.size)
                    }
                }
                message = "Saved ${parts.size} PDFs"
            } catch (e: RestrictedPdfException) { restricted = again }
        }
    }

    /** Puts [pages] in a new document and hands over its id. */
    fun extract(pages: List<Int>, open: (String) -> Unit) {
        val again = { extract(pages, open) }
        run("Extracting") {
            settled()
            try {
                val new = withContext(Dispatchers.IO) {
                    val temp = File.createTempFile("extract", ".pdf", folio.cacheDir)
                    try {
                        val pw = Passwords[session.current]
                        PageOps.extract(session.current, temp, pw, pages)
                        library.create(temp, Export.safe((entry?.name ?: "Document").removeSuffix(".pdf") + " (pages)"))
                            .also { Passwords[library.session(it.id).current] = pw }
                    } finally { temp.delete() }
                }
                open(new.id)
            } catch (e: RestrictedPdfException) { restricted = again }
        }
    }

    fun insert(uri: Uri, at: Int) = edit("Adding pages") { i, o, pw ->
        val temp = File.createTempFile("insert", ".pdf", folio.cacheDir)
        try {
            folio.contentResolver.openInputStream(uri)!!.use { s -> temp.outputStream().use { s.copyTo(it) } }
            PageOps.insert(i, o, pw, PdfSource(temp, null, "The chosen PDF"), at)
        } finally { temp.delete() }
    }

    override fun onCleared() { reader?.let { r -> Thread { r.close() }.start() } }

    companion object {
        fun size(bytes: Long): String = when {
            bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
            else -> "${(bytes / 1000).coerceAtLeast(1)} KB"
        }
    }
}
