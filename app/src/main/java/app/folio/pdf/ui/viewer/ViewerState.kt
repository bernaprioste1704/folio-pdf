package app.folio.pdf.ui.viewer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.tween
import androidx.compose.animation.splineBasedDecay
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import app.folio.pdf.pdf.Box
import app.folio.pdf.pdf.PageSize
import app.folio.pdf.pdf.Pt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** A flick keeps gliding even when the phone's animations are turned off, as in every scrolling list. */
private object Gliding : androidx.compose.ui.MotionDurationScale { override val scaleFactor = 1f }

/** What part of the document is on screen, and the sums between screen and page positions. */
@Stable
class ViewerState(private var firstPage: Int) {
    var layout by mutableStateOf<PageLayout?>(null)
        private set
    var viewport by mutableStateOf(IntSize.Zero)
        private set
    var zoom by mutableFloatStateOf(1f)
        private set
    var x by mutableFloatStateOf(0f)
        private set
    var y by mutableFloatStateOf(0f)
        private set
    private var motion: Job? = null

    val currentPage by derivedStateOf { layout?.pageAt((y + viewport.height * 0.4f) / zoom) ?: firstPage }
    val visiblePages by derivedStateOf { layout?.visible(y / zoom, (y + viewport.height) / zoom) ?: IntRange.EMPTY }

    /** Lays pages out again, keeping the same spot of the same page in view. */
    fun arrange(sizes: List<PageSize>, viewport: IntSize, gap: Float, topPad: Float, bottomPad: Float) {
        if (viewport.width == 0 || sizes.isEmpty()) return
        val old = layout
        val page = currentPage
        val part = old?.let { (y / zoom - it.top(page)) / it.heightOf(page) }
        val next = PageLayout(sizes, viewport.width.toFloat(), gap, topPad, bottomPad)
        this.viewport = viewport
        layout = next
        val p = page.coerceIn(0, sizes.lastIndex)
        y = if (part == null) topOf(p) else (next.top(p) + part * next.heightOf(p)) * zoom
        clamp()
    }

    private fun topOf(p: Int) = layout!!.let { (it.top(p) - it.topPad) * zoom }

    private fun clamp() {
        val l = layout ?: return
        x = x.coerceIn(0f, l.width * zoom - viewport.width)
        y = y.coerceIn(0f, (l.height * zoom - viewport.height).coerceAtLeast(0f))
    }

    fun panBy(dx: Float, dy: Float): Boolean {
        val ox = x
        val oy = y
        x += dx; y += dy
        clamp()
        return x != ox || y != oy
    }

    fun zoomBy(factor: Float, around: Offset) = zoomTo(zoom * factor, around)

    fun zoomTo(target: Float, around: Offset) {
        val z = target.coerceIn(1f, 8f)
        val k = z / zoom
        x = (x + around.x) * k - around.x
        y = (y + around.y) * k - around.y
        zoom = z
        clamp()
    }

    fun stop() { motion?.cancel() }

    fun fling(scope: CoroutineScope, density: Density, vx: Float, vy: Float) {
        stop()
        val decay = splineBasedDecay<Float>(density)
        motion = scope.launch(Gliding) {
            coroutineScope {
                launch { var last = 0f; AnimationState(0f, vx).animateDecay(decay) { if (!panBy(value - last, 0f) && value != last) cancelAnimation(); last = value } }
                launch { var last = 0f; AnimationState(0f, vy).animateDecay(decay) { if (!panBy(0f, value - last) && value != last) cancelAnimation(); last = value } }
            }
        }
    }

    fun toggleZoom(scope: CoroutineScope, around: Offset) {
        stop()
        val to = if (zoom > 1.2f) 1f else 2.5f
        motion = scope.launch { Animatable(zoom).animateTo(to, tween(260)) { zoomTo(value, around) } }
    }

    fun goToPage(p: Int) {
        stop()
        val l = layout ?: run { firstPage = p; return }
        y = topOf(p.coerceIn(0, l.sizes.lastIndex))
        clamp()
    }

    fun scrollTo(fraction: Float) {
        stop()
        val l = layout ?: return
        y = (l.height * zoom - viewport.height).coerceAtLeast(0f) * fraction.coerceIn(0f, 1f)
        clamp()
    }

    val fraction: Float
        get() = layout?.let { l -> (l.height * zoom - viewport.height).let { if (it <= 0) 0f else y / it } } ?: 0f

    /** Brings [box] into the upper middle of the screen if it is not already comfortably in view. */
    fun reveal(page: Int, box: Box) {
        val r = toScreen(page, box)
        if (r.top > viewport.height * 0.15f && r.bottom < viewport.height * 0.7f && r.left >= 0 && r.right <= viewport.width) return
        stop()
        panBy(r.center.x - viewport.width / 2f, r.center.y - viewport.height * 0.35f)
    }

    // --- positions ---

    /** Pixels per point on [page] right now. */
    fun scale(page: Int) = layout!!.scale(page) * zoom

    fun pageRect(page: Int): Rect {
        val l = layout!!
        val top = l.top(page) * zoom - y
        return Rect(-x, top, l.width * zoom - x, top + l.heightOf(page) * zoom)
    }

    fun toScreen(page: Int, p: Pt): Offset = pageRect(page).let { r -> scale(page).let { Offset(r.left + p.x * it, r.top + p.y * it) } }
    fun toScreen(page: Int, b: Box): Rect = Rect(toScreen(page, Pt(b.left, b.top)), toScreen(page, Pt(b.right, b.bottom)))

    /** Page and point under a screen position. With [on], measured from that page even when outside it. */
    fun toPage(at: Offset, on: Int? = null): Pair<Int, Pt>? {
        val l = layout ?: return null
        val page = on ?: l.pageAt((at.y + y) / zoom)
        val r = pageRect(page)
        val s = scale(page)
        val pt = Pt((at.x - r.left) / s, (at.y - r.top) / s)
        val size = l.sizes[page]
        if (on == null && (pt.y > size.height || pt.y < 0 || pt.x < 0 || pt.x > size.width)) return null
        return page to Pt(pt.x.coerceIn(0f, size.width), pt.y.coerceIn(0f, size.height))
    }
}
