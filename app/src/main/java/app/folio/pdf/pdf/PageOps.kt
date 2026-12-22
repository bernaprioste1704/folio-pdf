package app.folio.pdf.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNull
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap

/** One page of the result: which page it was ([BLANK] for a new one) and how far to turn it clockwise. */
data class PagePlan(val source: Int, val turn: Int = 0) {
    companion object { const val BLANK = -1 }
}

data class PdfSource(val file: File, val password: String?, val name: String)

/** Names the file that stopped a merge. */
class SourceException(val source: PdfSource, cause: Throwable) : java.io.IOException(source.name, cause)

object PageOps {
    /** Rebuilds the document with exactly the pages in [plan], in that order. */
    fun arrange(input: File, output: File, password: String?, plan: List<PagePlan>) {
        require(plan.isNotEmpty())
        PdfEdit.edit(input, output, password, Need.PAGES) { doc -> arrange(doc, plan) }
    }

    /** Writes [pages] to a file of their own. Nothing from the other pages is left inside it. */
    fun extract(input: File, output: File, password: String?, pages: List<Int>) {
        require(pages.isNotEmpty())
        PdfEdit.edit(input, output, password, Need.PAGES) { doc -> arrange(doc, pages.map { PagePlan(it) }) }
    }

    private fun arrange(doc: PDDocument, plan: List<PagePlan>) {
        val old = doc.pages.toList()
        // Pages may inherit these from the tree they are about to leave.
        for (p in old) {
            p.mediaBox = p.mediaBox
            p.cropBox = p.cropBox
            p.rotation = p.rotation
            p.resources?.let { p.resources = it }
        }
        val used = plan.map { it.source }.toSet()
        val dropped = old.filterIndexed { i, _ -> i !in used }
        val template = old[plan.firstOrNull { it.source >= 0 }?.source ?: 0]
        for (i in old.indices.reversed()) doc.removePage(i)
        for (item in plan) {
            val page = if (item.source == PagePlan.BLANK) {
                val g = template.geometry
                PDPage(PDRectangle(g.width, g.height))
            } else old[item.source]
            page.rotation = (((page.rotation + item.turn) % 360) + 360) % 360
            doc.addPage(page)
        }
        if (dropped.isNotEmpty()) forget(doc, dropped)
    }

    /**
     * Removes every remaining reference to [dropped] pages. Contents entries, links and form fields
     * would otherwise keep a "deleted" page inside the file, where others could recover it.
     */
    private fun forget(doc: PDDocument, dropped: List<PDPage>) {
        fun identitySet() = Collections.newSetFromMap(IdentityHashMap<COSBase, Boolean>())
        fun COSBase?.real(): COSBase? = if (this is COSObject) this.`object` else this

        val pages = identitySet()
        val marks = identitySet()
        for (p in dropped) {
            pages += p.cosObject
            (p.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray)?.forEach { a -> a.real()?.let { marks += it } }
        }
        val catalog = doc.documentCatalog.cosObject
        catalog.removeItem(COSName.STRUCT_TREE_ROOT)
        catalog.removeItem(COSName.getPDFName("MarkInfo"))
        catalog.removeItem(COSName.THREADS)

        val seen = identitySet()
        val queue = ArrayDeque<COSBase>()
        fun visit(b: COSBase?) {
            val r = b.real() ?: return
            if ((r is COSDictionary || r is COSArray) && seen.add(r)) queue += r
        }
        visit(catalog)
        while (queue.isNotEmpty()) {
            when (val node = queue.removeLast()) {
                is COSDictionary -> for (key in node.keySet().toList()) {
                    val value = node.getItem(key)
                    val r = value.real()
                    if (r != null && (r in pages || r in marks)) node.removeItem(key) else visit(value)
                }
                is COSArray -> for (i in node.size() - 1 downTo 0) {
                    val r = node.get(i).real()
                    when {
                        r == null -> Unit
                        r in marks -> node.remove(i)
                        r in pages -> node.set(i, COSNull.NULL)
                        else -> visit(r)
                    }
                }
            }
        }
        pruneOutline(catalog)
    }

    /** Drops contents entries that no longer lead anywhere. */
    private fun pruneOutline(catalog: COSDictionary) {
        fun dead(dest: COSBase?) = dest is COSArray && (dest.size() == 0 || dest.getObject(0).let { it == null || it is COSNull })
        fun prune(parent: COSDictionary, depth: Int): Int {
            val kept = ArrayList<COSDictionary>()
            val seen = Collections.newSetFromMap(IdentityHashMap<COSBase, Boolean>())
            var item = parent.getDictionaryObject(COSName.FIRST) as? COSDictionary
            while (item != null && seen.add(item) && depth < 50) {
                val next = item.getDictionaryObject(COSName.NEXT) as? COSDictionary
                val children = prune(item, depth + 1)
                val action = item.getDictionaryObject(COSName.A) as? COSDictionary
                val gone = dead(item.getDictionaryObject(COSName.DEST)) || dead(action?.getDictionaryObject(COSName.D))
                if (gone) { item.removeItem(COSName.DEST); item.removeItem(COSName.A) }
                if (!gone || children > 0) kept += item
                item = next
            }
            for (k in listOf(COSName.FIRST, COSName.LAST, COSName.COUNT)) parent.removeItem(k)
            kept.forEachIndexed { i, d ->
                if (i > 0) d.setItem(COSName.PREV, kept[i - 1]) else d.removeItem(COSName.PREV)
                if (i < kept.lastIndex) d.setItem(COSName.NEXT, kept[i + 1]) else d.removeItem(COSName.NEXT)
            }
            if (kept.isNotEmpty()) {
                parent.setItem(COSName.FIRST, kept.first())
                parent.setItem(COSName.LAST, kept.last())
                parent.setInt(COSName.COUNT, kept.size)
            }
            return kept.size
        }
        (catalog.getDictionaryObject(COSName.OUTLINES) as? COSDictionary)?.let {
            if (prune(it, 0) == 0) catalog.removeItem(COSName.OUTLINES)
        }
    }

    fun merge(sources: List<PdfSource>, output: File) {
        require(sources.isNotEmpty())
        val open = ArrayList<PDDocument>()
        try {
            PDDocument(PdfEdit.memory(output)).use { result ->
                val merger = PDFMergerUtility()
                for (s in sources) append(merger, result, s, open)
                PdfEdit.save(result, output)
            }
        } finally {
            open.forEach { runCatching { it.close() } }
        }
    }

    /** Puts all pages of [source] into the document, starting at position [at]. */
    fun insert(input: File, output: File, password: String?, source: PdfSource, at: Int) {
        val open = ArrayList<PDDocument>()
        try {
            PdfEdit.edit(input, output, password, Need.PAGES) { doc ->
                val before = doc.numberOfPages
                append(PDFMergerUtility(), doc, source, open)
                val added = before until doc.numberOfPages
                arrange(doc, ((0 until at) + added + (at until before)).map { PagePlan(it) })
            }
        } finally {
            open.forEach { runCatching { it.close() } }
        }
    }

    private fun append(merger: PDFMergerUtility, target: PDDocument, s: PdfSource, open: MutableList<PDDocument>) {
        try {
            val doc = PdfEdit.load(s.file, s.password).also { open += it }
            val p = doc.currentAccessPermission
            if (doc.isEncrypted && !p.isOwnerPermission && !p.canAssembleDocument()) throw RestrictedPdfException()
            merger.appendDocument(target, doc)
        } catch (e: Exception) {
            throw SourceException(s, e)
        }
    }
}
