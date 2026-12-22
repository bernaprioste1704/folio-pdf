package app.folio.pdf.ui.viewer

import app.folio.pdf.pdf.PageSize

/** Where each page sits in one long column, in pixels at zoom 1. Every page fills the width. */
class PageLayout(val sizes: List<PageSize>, val width: Float, gap: Float, val topPad: Float, bottomPad: Float) {
    private val tops = FloatArray(sizes.size)
    val height: Float

    init {
        var y = topPad
        for (i in sizes.indices) { tops[i] = y; y += heightOf(i) + gap }
        height = y - gap + bottomPad
    }

    fun top(i: Int) = tops[i]
    fun heightOf(i: Int) = sizes[i].height * scale(i)
    fun scale(i: Int) = width / sizes[i].width

    /** The page at [y], or the nearest one above it. */
    fun pageAt(y: Float): Int {
        val i = tops.binarySearch(y)
        return (if (i >= 0) i else -i - 2).coerceIn(0, sizes.lastIndex)
    }

    fun visible(from: Float, to: Float): IntRange = pageAt(from)..pageAt(to)
}
