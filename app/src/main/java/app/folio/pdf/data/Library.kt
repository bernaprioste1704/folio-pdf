package app.folio.pdf.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

@Serializable
data class DocEntry(
    val id: String,
    val name: String,
    val hash: String,
    /** Where it came from, or null for a document made in Folio and not saved yet. */
    val source: String? = null,
    val size: Long = 0,
    val pages: Int = 0,
    val page: Int = 0,
    val opened: Long = 0,
    val bookmarks: List<Int> = emptyList(),
    val locked: Boolean = false,
)

/**
 * The documents Folio knows about. Each is copied in when opened, because permission to read a
 * file received from another app usually ends with the visit.
 */
class Library(private val context: Context, private val root: File = File(context.filesDir, "library")) {
    private val index = File(root, "index.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val _docs = MutableStateFlow(load())

    /** Most recently opened first. */
    val docs: StateFlow<List<DocEntry>> = _docs.asStateFlow()

    private fun load(): List<DocEntry> {
        root.mkdirs()
        File(root, "incoming").deleteRecursively()
        return runCatching { json.decodeFromString<List<DocEntry>>(index.readText()) }.getOrDefault(emptyList())
            .filter { File(dir(it.id), "doc.pdf").exists() }
    }

    @Synchronized
    private fun change(f: (List<DocEntry>) -> List<DocEntry>) {
        val next = f(_docs.value).sortedByDescending { it.opened }
        val part = File(root, "index.part")
        part.writeText(json.encodeToString(next))
        part.renameTo(index)
        _docs.value = next
    }

    fun dir(id: String) = File(root, id)
    fun thumbnail(id: String) = File(dir(id), "thumb.png")
    fun get(id: String) = _docs.value.firstOrNull { it.id == id }
    fun update(id: String, f: (DocEntry) -> DocEntry) = change { all -> all.map { if (it.id == id) f(it) else it } }
    fun session(id: String) = EditSession(dir(id))
    fun bytesUsed(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Copies in a file from another app or the file picker. The same document opens where it was left. */
    fun import(uri: Uri): DocEntry {
        val stream = try {
            context.contentResolver.openInputStream(uri)
        } catch (e: SecurityException) {
            throw IOException("No permission to open this file", e)
        } ?: throw FileNotFoundException("$uri")
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        return stream.use { add(it, nameOf(uri), uri.toString()) }
    }

    /** Takes in a document Folio made itself. */
    fun create(file: File, name: String, source: String? = null): DocEntry = file.inputStream().use { add(it, name, source) }

    private fun add(input: InputStream, name: String, source: String?): DocEntry {
        val incoming = File(root, "incoming").apply { mkdirs() }
        val temp = File.createTempFile("incoming", ".pdf", incoming)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            temp.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                    out.write(buf, 0, n)
                }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            val now = System.currentTimeMillis()
            _docs.value.firstOrNull { it.hash == hash }?.let { known ->
                update(known.id) { it.copy(name = name, source = source ?: it.source, opened = now) }
                return get(known.id)!!
            }
            val entry = DocEntry(UUID.randomUUID().toString(), name, hash, source, temp.length(), opened = now)
            dir(entry.id).mkdirs()
            if (!temp.renameTo(File(dir(entry.id), "doc.pdf"))) throw IOException("Could not store the file")
            change { listOf(entry) + it }
            trim()
            return entry
        } finally {
            temp.delete()
        }
    }

    private fun trim() {
        _docs.value.drop(KEEP).filter { it.source != null && !session(it.id).hasEdits }.forEach { remove(it.id) }
    }

    fun remove(id: String) {
        change { all -> all.filter { it.id != id } }
        dir(id).deleteRecursively()
    }

    private fun nameOf(uri: Uri): String {
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
        return name?.takeIf { it.isNotBlank() } ?: "Document.pdf"
    }

    /** Whether the file this came from can be written back to. */
    fun canOverwrite(entry: DocEntry): Boolean = entry.source != null && runCatching {
        // "rw" does not truncate, so asking is harmless.
        context.contentResolver.openFileDescriptor(Uri.parse(entry.source), "rw")!!.close()
    }.isSuccess

    fun write(file: File, target: Uri) {
        val out = context.contentResolver.openOutputStream(target, "wt") ?: throw IOException("Could not write there")
        out.use { o -> file.inputStream().use { it.copyTo(o) } }
    }

    /** After the current version has been written to [target], it becomes the document itself. */
    fun saved(id: String, target: Uri) {
        val file = session(id).apply { settle() }.current
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { s ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = s.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                target, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        update(id) {
            it.copy(
                source = target.toString(), name = nameOf(target), size = file.length(),
                hash = digest.digest().joinToString("") { b -> "%02x".format(b) },
            )
        }
    }

    companion object { const val KEEP = 60 }
}
