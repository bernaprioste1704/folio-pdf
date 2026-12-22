package app.folio.pdf.pdf

import kotlin.math.hypot

/** A rectangle in points, y growing downwards, as the page is seen on screen. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    fun contains(x: Float, y: Float, slop: Float = 0f) =
        x >= left - slop && x <= right + slop && y >= top - slop && y <= bottom + slop
    fun union(o: Box) = Box(minOf(left, o.left), minOf(top, o.top), maxOf(right, o.right), maxOf(bottom, o.bottom))
    fun inset(d: Float) = Box(left + d, top + d, right - d, bottom - d)
}

data class Pt(val x: Float, val y: Float)

/**
 * Converts between what the reader sees ("display": points, origin top-left, after rotation and
 * cropping) and the page's own coordinates ("pdf": origin wherever the file says, y upwards).
 * Everything in the app works in display points, so rotated and cropped pages need no special care.
 */
class PageGeometry(
    private val origin: Pt,
    /** Unit vectors of the display x and y axes, in pdf space. */
    val ux: Float, val uy: Float,
    val vx: Float, val vy: Float,
    val width: Float, val height: Float,
) {
    fun toPdf(x: Float, y: Float) = Pt(origin.x + ux * x + vx * y, origin.y + uy * x + vy * y)

    fun toDisplay(x: Float, y: Float): Pt {
        val dx = x - origin.x
        val dy = y - origin.y
        return Pt(dx * ux + dy * uy, dx * vx + dy * vy)
    }

    /** Any two opposite corners in pdf space, as a display box. */
    fun toDisplay(x1: Float, y1: Float, x2: Float, y2: Float): Box {
        val a = toDisplay(x1, y1)
        val b = toDisplay(x2, y2)
        return Box(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))
    }

    companion object {
        fun of(left: Float, bottom: Float, right: Float, top: Float, rotation: Int): PageGeometry {
            val w = right - left
            val h = top - bottom
            return when (((rotation % 360) + 360) % 360) {
                90 -> PageGeometry(Pt(left, bottom), 0f, 1f, 1f, 0f, h, w)
                180 -> PageGeometry(Pt(right, bottom), -1f, 0f, 0f, 1f, w, h)
                270 -> PageGeometry(Pt(right, top), 0f, -1f, -1f, 0f, h, w)
                else -> PageGeometry(Pt(left, top), 1f, 0f, 0f, -1f, w, h)
            }
        }

        /** From where the display's top-left, top-right and bottom-left corners fall in pdf space. */
        fun fromCorners(topLeft: Pt, topRight: Pt, bottomLeft: Pt): PageGeometry {
            val w = hypot(topRight.x - topLeft.x, topRight.y - topLeft.y)
            val h = hypot(bottomLeft.x - topLeft.x, bottomLeft.y - topLeft.y)
            return PageGeometry(
                topLeft,
                (topRight.x - topLeft.x) / w, (topRight.y - topLeft.y) / w,
                (bottomLeft.x - topLeft.x) / h, (bottomLeft.y - topLeft.y) / h,
                w, h,
            )
        }
    }
}
