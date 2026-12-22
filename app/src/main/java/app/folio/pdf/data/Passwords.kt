package app.folio.pdf.data

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Passwords typed this session, by file. Never written to disk. */
object Passwords {
    private val known = ConcurrentHashMap<String, String>()
    operator fun get(file: File): String? = known[file.absolutePath]
    operator fun set(file: File, password: String?) {
        if (password == null) known.remove(file.absolutePath) else known[file.absolutePath] = password
    }
}
