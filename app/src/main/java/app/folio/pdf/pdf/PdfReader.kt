package app.folio.pdf.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import android.util.LruCache
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfPage
import io.legere.pdfiumandroid.PdfiumCore
import io.legere.pdfiumandroid.api.Bookmark
import io.legere.pdfiumandroid.api.PdfPasswordException
import java.io.Closeable
import java.io.File
import java.io.IOException

/** The file needs a password, or the one given is wrong. */
class LockedPdfException : IOException("This PDF needs a password")

/** The file is damaged or is not a PDF at all. */
class UnreadablePdfException(cause: Throwable? = null) : IOException("This file can't be read as a PDF", cause)

data class PageSize(val width: Float, val height: Float)
data class OutlineItem(val title: String, val page: Int?, val depth: Int)
data class PageLink(val box: Box, val page: Int?, val uri: String?)
data class SearchHit(val page: Int, val range: IntRange, val boxes: List<Box>, val snippet: String, val snippetHit: IntRange)

/**
 * Shows a PDF: page images, text, contents and links. Calls block, so keep them off the main
 * thread. Calls are serialised: PDFium must never be entered twice at once or after [close].
 */
class PdfReader private constructor(
    private val fd: ParcelFileDescriptor,
    private val doc: PdfDocument,
) : Closeable {
    private var closed = false
    private val pages = object : LruCache<Int, PdfPage>(6) {
        override fun entryRemoved(evicted: Boolean, key: Int, old: PdfPage, new: PdfPage?) = old.close()
    }

    val pageCount: Int = doc.getPageCount()

    // Asked for in 1/100 pt because PDFium's wrapper rounds sizes to whole units.
    val sizes: List<PageSize> = doc.getPageSizes(7200).map {
        PageSize((it.width / 100f).coerceAtLeast(1f), (it.height / 100f).coerceAtLeast(1f))
    }

    private inline fun <T> use(block: () -> T): T = synchronized(this) {
        if (closed) throw IOException("Document closed")
        block()
    }

    private fun page(i: Int): PdfPage = pages.get(i) ?: doc.openPage(i)!!.also { pages.put(i, it) }

    fun geometry(i: Int): PageGeometry = use { geometryOf(page(i)) }

    private fun geometryOf(p: PdfPage): PageGeometry {
        val n = 100_000
        fun at(x: Int, y: Int) = p.mapDeviceCoordsToPage(0, 0, n, n, 0, x, y).let { Pt(it.x, it.y) }
        return PageGeometry.fromCorners(at(0, 0), at(n, 0), at(0, n))
    }

    /** Draws the part of page [i] at ([x], [y]) that fits [target], with the whole page [w] x [h] pixels. */
    fun render(i: Int, target: Bitmap, x: Int, y: Int, w: Int, h: Int) = use {
        page(i).renderPageBitmap(target, -x, -y, w, h, renderAnnot = true)
    }

    fun renderPage(i: Int, width: Int): Bitmap {
        val s = sizes[i]
        val scale = minOf(width / s.width, 4096 / s.height, 4096 / s.width)
        val w = (s.width * scale).toInt().coerceAtLeast(1)
        val h = (s.height * scale).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.WHITE)
        render(i, bmp, 0, 0, w, h)
        return bmp
    }

    /** Text of a page. Index n here is character n for [boxes] and [charAt]. */
    fun text(i: Int): String = use {
        page(i).openTextPage().use { t ->
            val n = t.textPageCountChars()
            if (n <= 0) return@use ""
            val quick = t.textPageGetText(0, n).orEmpty()
            if (quick.length == n) quick else buildString(n) { for (c in 0 until n) append(t.textPageGetUnicode(c)) }
        }
    }

    fun boxes(i: Int, range: IntRange): List<Box> = use {
        val p = page(i)
        val g = geometryOf(p)
        p.openTextPage().use { t -> boxes(t, g, range) }
    }

    private fun boxes(t: io.legere.pdfiumandroid.PdfTextPage, g: PageGeometry, range: IntRange): List<Box> =
        (0 until t.textPageCountRects(range.first, range.last - range.first + 1).coerceAtLeast(0)).mapNotNull { k ->
            t.textPageGetRect(k)?.let { g.toDisplay(it) }
        }

    private fun PageGeometry.toDisplay(r: RectF) = toDisplay(r.left, r.bottom, r.right, r.top)

    /** Index of the character at a display point, or null. */
    fun charAt(i: Int, x: Float, y: Float, slop: Float): Int? = use {
        val p = page(i)
        val at = geometryOf(p).toPdf(x, y)
        p.openTextPage().use { t ->
            t.textPageGetCharIndexAtPos(at.x.toDouble(), at.y.toDouble(), slop.toDouble(), slop.toDouble())
                .takeIf { it >= 0 }
        }
    }

    fun search(i: Int, query: String): List<SearchHit> {
        val text = text(i)
        val found = TextSearch.find(text, query)
        if (found.isEmpty()) return emptyList()
        return use {
            val p = page(i)
            val g = geometryOf(p)
            p.openTextPage().use { t ->
                found.map { r ->
                    val from = (r.first - 28).coerceAtLeast(0)
                    val to = (r.last + 48).coerceAtMost(text.lastIndex)
                    val snip = text.substring(from, to + 1).map { if (it.isWhitespace()) ' ' else it }.joinToString("")
                    SearchHit(i, r, boxes(t, g, r), snip, (r.first - from)..(r.last - from))
                }
            }
        }
    }

    fun outline(): List<OutlineItem> = use {
        val out = ArrayList<OutlineItem>()
        fun walk(items: List<Bookmark>, depth: Int) {
            for (b in items) {
                if (out.size > 5000 || depth > 20) return
                out += OutlineItem(b.title.orEmpty().trim(), b.pageIdx.toInt().takeIf { it in 0 until pageCount }, depth)
                walk(b.children, depth + 1)
            }
        }
        walk(doc.getTableOfContents(), 0)
        out
    }

    fun links(i: Int): List<PageLink> = use {
        val p = page(i)
        val g = geometryOf(p)
        val out = p.getPageLinks().map { PageLink(g.toDisplay(it.bounds), it.destPageIdx, it.uri) }.toMutableList()
        // Web addresses written as plain text.
        runCatching {
            p.openTextPage().use { t ->
                t.loadWebLink()?.use { w ->
                    for (k in 0 until w.countWebLinks()) {
                        val url = w.getURL(k, 2048)?.trimEnd('\u0000') ?: continue
                        for (r in 0 until w.countRects(k)) out += PageLink(g.toDisplay(w.getRect(k, r)), null, url)
                    }
                }
            }
        }
        out.filter { it.page != null || !it.uri.isNullOrBlank() }
    }

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
            pages.evictAll()
            doc.close()
            runCatching { fd.close() }
        }
    }

    companion object {
        @Volatile private var core: PdfiumCore? = null

        fun open(context: Context, file: File, password: String? = null): PdfReader {
            val engine = core ?: synchronized(this) { core ?: PdfiumCore(context.applicationContext).also { core = it } }
            val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            try {
                val doc = engine.newDocument(fd, password)
                if (doc.getPageCount() <= 0) { doc.close(); throw UnreadablePdfException() }
                return PdfReader(fd, doc)
            } catch (e: Throwable) {
                runCatching { fd.close() }
                throw when (e) {
                    is PdfPasswordException -> LockedPdfException()
                    is UnreadablePdfException -> e
                    else -> UnreadablePdfException(e)
                }
            }
        }
    }
}
