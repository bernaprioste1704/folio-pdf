package app.folio.pdf.pdf

/** Page selections typed by a person, such as "1-3, 5, 8-". Results are zero-based. */
object PageRanges {
    /** One list per comma-separated part, or null if anything does not make sense for [pageCount]. */
    fun parse(input: String, pageCount: Int): List<List<Int>>? {
        val parts = input.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        return parts.map { part ->
            val m = Regex("""(\d*)\s*(?:([-–])\s*(\d*))?""").matchEntire(part) ?: return null
            val (a, dash, b) = m.destructured
            if (a.isEmpty() && b.isEmpty()) return null
            val from = if (a.isEmpty()) 1 else a.toIntOrNull() ?: return null
            val to = when {
                dash.isEmpty() -> from
                b.isEmpty() -> pageCount
                else -> b.toIntOrNull() ?: return null
            }
            if (from < 1 || to > pageCount || from > to) return null
            (from - 1 until to).toList()
        }
    }

    fun everyN(n: Int, pageCount: Int): List<List<Int>> = (0 until pageCount).chunked(n.coerceAtLeast(1))
}
