package app.folio.pdf.ui.viewer

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.folio.pdf.pdf.Box
import app.folio.pdf.pdf.Mark
import app.folio.pdf.pdf.MarkupKind
import app.folio.pdf.pdf.PageSize
import app.folio.pdf.pdf.PdfReader
import app.folio.pdf.pdf.Pt
import app.folio.pdf.ui.theme.Highlighter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

data class Selection(val page: Int, val range: IntRange, val boxes: List<Box>, val text: String)
enum class DrawPhase { START, MOVE, END, CANCEL }

interface CanvasActions {
    fun tap(page: Int, at: Pt)
    fun tapOutside()
    fun longPress(page: Int, at: Pt)
    fun dragSelection(start: Boolean, at: Pt)
    fun draw(phase: DrawPhase, page: Int, at: Pt)
}

/** Same hue, flipped lightness, and off-black/off-white so it is easy on the eyes at night. */
private val NightFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.488f, -1.216f, -0.122f, 0f, 235f,
            -0.362f, -0.366f, -0.122f, 0f, 235f,
            -0.362f, -1.216f, 0.728f, 0f, 235f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

private class Base(val image: ImageBitmap, val version: Int)
private class Sharp(val image: ImageBitmap, val part: Rect, val version: Int)

@Composable
fun PdfCanvas(
    state: ViewerState, reader: PdfReader, version: Int, night: Boolean,
    gap: Float, topPad: Float, bottomPad: Float,
    selection: Selection?, hits: Map<Int, List<Pair<Box, Boolean>>>, spots: Map<Int, List<Box>>,
    marks: List<Mark>, drawing: Boolean, pageText: String, actions: CanvasActions,
    onRendered: (version: Int, page: Int) -> Unit, modifier: Modifier = Modifier,
) {
    val base = remember { mutableStateMapOf<Int, Base>() }
    val sharp = remember { mutableStateMapOf<Int, Sharp>() }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val act by rememberUpdatedState(actions)
    val sel by rememberUpdatedState(selection)
    val draws by rememberUpdatedState(drawing)
    val size = remember { androidx.compose.runtime.mutableStateOf(IntSize.Zero) }

    LaunchedEffect(reader, size.value, topPad, bottomPad) { state.arrange(reader.sizes, size.value, gap, topPad, bottomPad) }

    // Whole pages at screen width.
    LaunchedEffect(reader, version) {
        snapshotFlow { state.visiblePages to state.viewport.width }.collectLatest { (pages, width) ->
            if (pages.isEmpty() || width == 0) return@collectLatest
            val near = (pages.first - 1..pages.last + 1).filter { it in 0 until reader.pageCount }
            for (p in near.sortedBy { if (it in pages) 0 else 1 }) {
                val have = base[p]
                if (have != null && have.version == version && kotlin.math.abs(have.image.width - width) < 2) continue
                val bmp = runCatching { withContext(Dispatchers.IO) { reader.renderPage(p, width) } }.getOrNull() ?: continue
                base[p] = Base(bmp.asImageBitmap(), version)
                sharp.remove(p)?.let { if (it.version == version) sharp[p] = it }
                onRendered(version, p)
            }
            base.keys.filter { it < pages.first - 3 || it > pages.last + 3 }.forEach(base::remove)
        }
    }

    // Just what is on screen, at full sharpness, once it stops moving.
    LaunchedEffect(reader, version) {
        snapshotFlow { listOf(state.zoom, state.x, state.y, state.viewport) }.collectLatest {
            delay(120)
            val shown = if (state.layout == null) emptyList() else state.visiblePages.toList()
            sharp.keys.filter { it !in shown }.forEach(sharp::remove)
            for (p in shown) {
                val r = state.pageRect(p)
                if (r.width <= (base[p]?.image?.width ?: 0) + 2) { sharp.remove(p); continue }
                val v = r.intersect(Rect(0f, 0f, state.viewport.width.toFloat(), state.viewport.height.toFloat()))
                if (v.width < 1 || v.height < 1) continue
                val x = (v.left - r.left).toInt()
                val y = (v.top - r.top).toInt()
                val w = v.width.roundToInt()
                val h = v.height.roundToInt()
                val bmp = runCatching {
                    withContext(Dispatchers.IO) {
                        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                            it.eraseColor(android.graphics.Color.WHITE)
                            reader.render(p, it, x, y, r.width.roundToInt(), r.height.roundToInt())
                        }
                    }
                }.getOrNull() ?: continue
                sharp[p] = Sharp(bmp.asImageBitmap(), Rect(x / r.width, y / r.height, (x + w) / r.width, (y + h) / r.height), version)
            }
        }
    }

    val handleRadius = with(density) { 8.dp.toPx() }
    val handleReach = with(density) { 26.dp.toPx() }

    /** Where the two selection handles are drawn: start, then end. */
    fun handles(s: Selection): Pair<Offset, Offset>? {
        if (s.boxes.isEmpty() || state.layout == null) return null
        val a = state.toScreen(s.page, s.boxes.first())
        val b = state.toScreen(s.page, s.boxes.last())
        return Offset(a.left - handleRadius * .7f, a.bottom + handleRadius * .7f) to Offset(b.right + handleRadius * .7f, b.bottom + handleRadius * .7f)
    }

    Canvas(
        modifier.fillMaxSize().onSizeChanged { size.value = it }
            .semantics { contentDescription = "Page ${state.currentPage + 1} of ${reader.pageCount}. $pageText" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (state.layout == null) return@awaitEachGesture
                    state.stop()
                    val tracker = VelocityTracker().apply { addPointerInputChange(down) }
                    val s = sel
                    val grip = s?.let(::handles)?.let { (a, b) ->
                        val da = (a - down.position).getDistance()
                        val db = (b - down.position).getDistance()
                        if (minOf(da, db) > handleReach) null else da < db
                    }
                    val start = state.toPage(down.position)
                    val drawPage = start?.first
                    val pen = draws && drawPage != null
                    var mode = if (grip != null) Mode.HANDLE else if (pen) Mode.PEN_WAITING else Mode.WAITING
                    val deadline = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
                    var last = down.uptimeMillis

                    while (true) {
                        val event = if (mode == Mode.WAITING) {
                            try {
                                withTimeout((deadline - last).coerceAtLeast(1)) { awaitPointerEvent() }
                            } catch (_: PointerEventTimeoutCancellationException) {
                                if (start != null) {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    act.longPress(start.first, start.second)
                                }
                                mode = Mode.SELECTING
                                continue
                            }
                        } else awaitPointerEvent()
                        val fingers = event.changes.filter { it.pressed }
                        event.changes.firstOrNull()?.let { last = it.uptimeMillis }

                        if (fingers.size >= 2) {
                            if (mode == Mode.PEN) act.draw(DrawPhase.CANCEL, drawPage!!, start.second)
                            mode = Mode.PINCH
                            val pan = event.calculatePan()
                            state.panBy(-pan.x, -pan.y)
                            state.zoomBy(event.calculateZoom(), event.calculateCentroid())
                            event.changes.forEach { it.consume() }
                            continue
                        }
                        val c = fingers.firstOrNull()
                        if (c == null) {
                            val up = event.changes.first()
                            when (mode) {
                                Mode.PAN -> { val v = tracker.calculateVelocity(); state.fling(scope, density, -v.x, -v.y) }
                                Mode.PEN -> act.draw(DrawPhase.END, drawPage!!, state.toPage(up.position, drawPage)!!.second)
                                Mode.PEN_WAITING -> act.tap(start!!.first, start.second)
                                Mode.WAITING -> {
                                    val second = try {
                                        withTimeout(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown() }
                                    } catch (_: PointerEventTimeoutCancellationException) { null }
                                    if (second != null) {
                                        second.consume()
                                        waitForUpOrCancellation()?.consume()
                                        state.toggleZoom(scope, second.position)
                                    } else if (start != null) act.tap(start.first, start.second) else act.tapOutside()
                                }
                                else -> Unit
                            }
                            break
                        }
                        tracker.addPointerInputChange(c)
                        val moved = (c.position - down.position).getDistance() > viewConfiguration.touchSlop
                        when (mode) {
                            Mode.WAITING -> if (moved) mode = Mode.PAN
                            Mode.PEN_WAITING -> if (moved) {
                                mode = Mode.PEN
                                act.draw(DrawPhase.START, drawPage!!, start.second)
                                act.draw(DrawPhase.MOVE, drawPage, state.toPage(c.position, drawPage)!!.second)
                            }
                            Mode.PAN -> { val d = c.position - c.previousPosition; state.panBy(-d.x, -d.y) }
                            Mode.PEN -> for (p in c.historical.map { it.position } + c.position)
                                act.draw(DrawPhase.MOVE, drawPage!!, state.toPage(p, drawPage)!!.second)
                            Mode.HANDLE -> sel?.let { act.dragSelection(grip!!, state.toPage(c.position - Offset(0f, handleRadius * 2), it.page)!!.second) }
                            Mode.SELECTING -> if (moved) sel?.let { act.dragSelection(false, state.toPage(c.position, it.page)!!.second) }
                            Mode.PINCH -> if (!draws) mode = Mode.PAN
                        }
                        if (c.positionChanged()) c.consume()
                    }
                }
            },
    ) {
        if (state.layout == null) return@Canvas
        for (p in state.visiblePages) {
            val r = state.pageRect(p)
            drawRect(if (night) Color(0xFF121212) else Color.White, r.topLeft, r.size)
            val filter = if (night) NightFilter else null
            base[p]?.let { image(it.image, r, filter) }
            sharp[p]?.let {
                val part = Rect(r.left + it.part.left * r.width, r.top + it.part.top * r.height, r.left + it.part.right * r.width, r.top + it.part.bottom * r.height)
                image(it.image, part, filter)
            }
            spots[p]?.forEach { b ->
                val q = state.toScreen(p, b)
                drawRect(Color(0xFF3547D6).copy(alpha = .12f), q.topLeft, q.size)
                drawRect(Color(0xFF3547D6).copy(alpha = .55f), q.topLeft, q.size, style = Stroke(1.dp.toPx()))
            }
            hits[p]?.forEach { (b, active) ->
                val q = state.toScreen(p, b).inflate(1.dp.toPx())
                drawRect(if (active) Color(0xFFFF9F1C) else Highlighter, q.topLeft, q.size, alpha = if (active) .55f else .45f)
            }
            for (m in marks) if (m.page == p) mark(state, m, night)
        }
        selection?.let { s ->
            for (b in s.boxes) state.toScreen(s.page, b).let { drawRect(Color(0xFF5B6CFF), it.topLeft, it.size, alpha = .28f) }
            handles(s)?.let { (a, b) -> drawCircle(Color(0xFF3547D6), handleRadius, a); drawCircle(Color(0xFF3547D6), handleRadius, b) }
        }
    }
}

private enum class Mode { WAITING, PAN, PINCH, HANDLE, SELECTING, PEN_WAITING, PEN }

private fun DrawScope.image(img: ImageBitmap, to: Rect, filter: ColorFilter?) = withTransform({
    translate(to.left, to.top)
    scale(to.width / img.width, to.height / img.height, Offset.Zero)
}) { drawImage(img, IntOffset.Zero, IntSize(img.width, img.height), colorFilter = filter) }

/** Draws a mark the way it will look once it is in the file. */
fun DrawScope.mark(state: ViewerState, m: Mark, night: Boolean) {
    val s = state.scale(m.page)
    when (m) {
        is Mark.Markup -> for (b in m.boxes) {
            val r = state.toScreen(m.page, b)
            val c = Color(0xFF000000 or m.color.toLong())
            when (m.kind) {
                MarkupKind.HIGHLIGHT -> drawRect(c, r.topLeft, r.size, alpha = if (night) .35f else 1f, blendMode = if (night) BlendMode.SrcOver else BlendMode.Multiply)
                else -> {
                    val y = if (m.kind == MarkupKind.UNDERLINE) r.bottom else r.center.y
                    drawLine(c, Offset(r.left, y), Offset(r.right, y), (b.height / 14).coerceIn(.8f, 3f) * s)
                }
            }
        }
        is Mark.Ink -> strokes(m.strokes.map { l -> l.map { state.toScreen(m.page, it) } }, Color(0xFF000000 or m.color.toLong()), m.width * s)
        is Mark.Signature -> {
            val r = state.toScreen(m.page, m.box)
            strokes(m.strokes.map { l -> l.map { Offset(r.left + it.x * r.width, r.top + it.y * r.height) } },
                Color(0xFF000000 or m.color.toLong()), (m.box.height / 40).coerceIn(.8f, 4f) * s)
        }
        is Mark.Note -> drawRoundRect(Highlighter, state.toScreen(m.page, m.at), Size(20 * s, 18 * s), androidx.compose.ui.geometry.CornerRadius(3 * s))
        is Mark.Text -> {
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF000000.toInt() or m.color; textSize = m.size * s; typeface = android.graphics.Typeface.SANS_SERIF
            }
            val at = state.toScreen(m.page, m.at)
            m.text.split('\n').forEachIndexed { i, line ->
                drawContext.canvas.nativeCanvas.drawText(line, at.x, at.y + m.size * s * (.95f + i * app.folio.pdf.pdf.AnnotOps.LINE_HEIGHT), paint)
            }
        }
    }
}

fun DrawScope.strokes(lines: List<List<Offset>>, color: Color, width: Float) {
    val path = Path()
    for (l in lines) {
        if (l.isEmpty()) continue
        path.moveTo(l[0].x, l[0].y)
        if (l.size < 3) { path.lineTo(l.last().x + .01f, l.last().y); continue }
        for (i in 1 until l.lastIndex) path.quadraticTo(l[i].x, l[i].y, (l[i].x + l[i + 1].x) / 2, (l[i].y + l[i + 1].y) / 2)
        path.lineTo(l.last().x, l.last().y)
    }
    drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
