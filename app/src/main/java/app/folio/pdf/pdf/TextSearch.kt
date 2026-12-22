package app.folio.pdf.pdf

import java.text.Normalizer

/** Finds text the way people type it: ignoring case, accents, line breaks and ligatures. */
object TextSearch {
    private class Folded(val text: String, val source: IntArray)

    private fun fold(text: String): Folded {
        val out = StringBuilder(text.length)
        val source = ArrayList<Int>(text.length)
        for (i in text.indices) {
            val c = text[i]
            if (c.isWhitespace() || c == '\u0000') {
                if (out.isNotEmpty() && out.last() != ' ') { out.append(' '); source += i }
                continue
            }
            if (c.code < 128) { out.append(c.lowercaseChar()); source += i; continue }
            for (d in Normalizer.normalize(c.toString(), Normalizer.Form.NFKD)) {
                if (Character.getType(d) == Character.NON_SPACING_MARK.toInt()) continue
                out.append(d.lowercaseChar()); source += i
            }
        }
        return Folded(out.toString(), source.toIntArray())
    }

    /** Matches as inclusive index ranges into [text]. */
    fun find(text: String, query: String): List<IntRange> {
        val needle = fold(query).text.trim()
        if (needle.isEmpty()) return emptyList()
        val hay = fold(text)
        val hits = ArrayList<IntRange>()
        var at = hay.text.indexOf(needle)
        while (at >= 0) {
            hits += hay.source[at]..hay.source[at + needle.length - 1]
            at = hay.text.indexOf(needle, at + needle.length)
        }
        return hits
    }

    /** The word around [index], or null when there is only blank space there. */
    fun wordAt(text: String, index: Int): IntRange? {
        fun part(c: Char) = c.isLetterOrDigit() || c == '\'' || c == '’' || c == '-' || c == '_'
        if (index !in text.indices || text[index].isWhitespace()) return null
        if (!part(text[index])) return index..index
        var a = index
        var b = index
        while (a > 0 && part(text[a - 1])) a--
        while (b < text.lastIndex && part(text[b + 1])) b++
        return a..b
    }
}
