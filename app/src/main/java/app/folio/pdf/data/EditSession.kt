package app.folio.pdf.data

import java.io.File
import java.io.IOException

/**
 * The unsaved versions of one document. Every edit is a whole file, numbered in order, so undo is
 * just looking at the previous one and nothing is lost if the app is closed.
 */
class EditSession(private val dir: File) {
    private val base = File(dir, "doc.pdf")
    private val edits = File(dir, "edits")
    private val cursorFile = File(edits, "cursor")

    private fun versions(): List<File> =
        edits.listFiles { f -> f.extension == "pdf" }.orEmpty().sortedBy { it.nameWithoutExtension.toInt() }

    private var cursor: Int
        get() = runCatching { cursorFile.readText().toInt() }.getOrDefault(0)
        set(v) { edits.mkdirs(); cursorFile.writeText("$v") }

    private fun position() = versions().indexOfFirst { it.nameWithoutExtension.toInt() == cursor }

    val current: File get() = versions().getOrNull(position()) ?: base
    val hasEdits get() = position() >= 0
    /** False once the oldest steps have been dropped, rather than leaping back to the original. */
    val canUndo get() = position() > 0 || (position() == 0 && cursor == 1)
    val canRedo get() = position() < versions().lastIndex

    /** A place to write the next version. It only counts once passed to [commit]. */
    fun draft(): File { edits.mkdirs(); return File(edits, "draft.tmp").also { it.delete() } }

    fun commit(draft: File) {
        val all = versions()
        val at = position()
        all.drop(at + 1).forEach { it.delete() }
        val next = (all.getOrNull(at)?.nameWithoutExtension?.toInt() ?: 0) + 1
        if (!draft.renameTo(File(edits, "$next.pdf"))) throw IOException("Could not keep the edit")
        cursor = next
        versions().dropLast(LIMIT).forEach { it.delete() }
    }

    fun undo() { if (canUndo) cursor = versions().getOrNull(position() - 1)?.nameWithoutExtension?.toInt() ?: 0 }
    fun redo() { if (canRedo) cursor = versions()[position() + 1].nameWithoutExtension.toInt() }
    fun discard() { edits.deleteRecursively() }

    /** Makes the current version the document and forgets the steps that led to it. */
    fun settle() {
        val now = current
        if (now != base) {
            val part = File(dir, "doc.part")
            now.copyTo(part, overwrite = true)
            if (!part.renameTo(base)) throw IOException("Could not save")
        }
        discard()
    }

    companion object { const val LIMIT = 25 }
}
