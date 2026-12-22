package app.folio.pdf.ui.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.folio.pdf.data.SavedSignature
import app.folio.pdf.data.Settings
import app.folio.pdf.ui.Choices
import app.folio.pdf.ui.Explain
import app.folio.pdf.ui.Sheet
import app.folio.pdf.ui.SheetButton

@Composable
fun SignatureSheet(settings: Settings, onClose: () -> Unit, onPlace: (SavedSignature, Int) -> Unit) {
    var drawing by remember { mutableStateOf(settings.signatures.isEmpty()) }
    var color by remember { mutableIntStateOf(0x1B2A9B) }
    Sheet(if (drawing) "Draw your signature" else "Your signatures", onClose) {
        Choices(listOf(0x1B2A9B to "Blue ink", 0x111111 to "Black ink"), color) { color = it }
        Spacer(Modifier.height(14.dp))
        if (drawing) {
            val lines = remember { mutableStateListOf<List<Offset>>() }
            Pad(lines, Color(0xFF000000 or color.toLong()))
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Explain("Stays on this phone")
                TextButton({ lines.clear() }, enabled = lines.isNotEmpty()) { Text("Clear") }
            }
            SheetButton("Use signature", lines.any { it.size > 2 }) {
                val s = tidy(lines)
                settings.keepSignatures((listOf(s) + settings.signatures).take(5))
                onPlace(s, color)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                settings.signatures.forEachIndexed { i, s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Canvas(
                            Modifier.weight(1f).height(92.dp).clip(MaterialTheme.shapes.medium).background(Color.White)
                                .clickable { onPlace(s, color) }.padding(16.dp).semantics { contentDescription = "Signature ${i + 1}" },
                        ) {
                            val h = minOf(size.height, size.width / s.aspect)
                            val w = h * s.aspect
                            val o = Offset((size.width - w) / 2, (size.height - h) / 2)
                            strokes(s.points.map { l -> l.map { Offset(o.x + it.x * w, o.y + it.y * h) } }, Color(0xFF000000 or color.toLong()), 2.dp.toPx())
                        }
                        IconButton({ settings.keepSignatures(settings.signatures - s); if (settings.signatures.isEmpty()) drawing = true }) {
                            Icon(Icons.Outlined.Delete, "Delete signature ${i + 1}")
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            OutlinedButton({ drawing = true }, Modifier.fillMaxWidth().height(52.dp)) { Text("Draw a new one") }
        }
    }
}

@Composable
private fun Pad(lines: SnapshotStateList<List<Offset>>, color: Color) {
    var live by remember { mutableStateOf<List<Offset>>(emptyList()) }
    Canvas(
        Modifier.fillMaxWidth().height(200.dp).clip(MaterialTheme.shapes.medium).background(Color.White)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium).clipToBounds()
            .semantics { contentDescription = "Signature area. Draw with your finger or pen." }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { live = listOf(it) },
                    onDragEnd = { if (live.isNotEmpty()) lines += live; live = emptyList() },
                    onDragCancel = { live = emptyList() },
                ) { change, _ -> change.consume(); live = live + (change.historical.map { it.position } + change.position).map { Offset(it.x.coerceIn(0f, size.width.toFloat()), it.y.coerceIn(0f, size.height.toFloat())) } }
            }
            .pointerInput(Unit) { detectTapGestures { lines += listOf(it, it) } },
    ) {
        drawLine(Color(0xFFD0D4E4), Offset(24.dp.toPx(), size.height * .75f), Offset(size.width - 24.dp.toPx(), size.height * .75f), 1.dp.toPx())
        strokes(lines + listOf(live), color, 3.dp.toPx())
    }
}

/** Cropped to the ink and scaled to 0..1. */
internal fun tidy(lines: List<List<Offset>>): SavedSignature {
    val all = lines.flatten()
    val l = all.minOf { it.x }
    val t = all.minOf { it.y }
    val w = (all.maxOf { it.x } - l).coerceAtLeast(1f)
    val h = (all.maxOf { it.y } - t).coerceAtLeast(w / 8)
    return SavedSignature(lines.map { s -> s.map { listOf((it.x - l) / w, (it.y - t) / h) } }, w / h)
}
