package app.folio.pdf.ui.viewer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.folio.pdf.pdf.*
import app.folio.pdf.ui.*
import kotlin.math.roundToInt

/** The options for each tool that needs some. */
@Composable
fun ToolSheet(tool: Tool, vm: ViewerModel, onClose: () -> Unit) {
    val pages = vm.reader?.pageCount ?: return
    fun go(f: () -> Unit) { onClose(); f() }
    when (tool) {
        Tool.COMPRESS -> {
            var level by remember { mutableStateOf(Compression.BALANCED) }
            Sheet("Compress", onClose) {
                Choices(listOf(Compression.LIGHT to "Best quality", Compression.BALANCED to "Balanced", Compression.STRONG to "Smallest"), level) { level = it }
                Spacer(Modifier.height(12.dp))
                Explain(
                    when (level) {
                        Compression.LIGHT -> "Photos stay sharp when printed."
                        Compression.BALANCED -> "Photos look good on screen. Right for email."
                        Compression.STRONG -> "Photos get visibly softer. For tight upload limits."
                    } + " Text stays sharp.",
                )
                SheetButton("Compress") { go { vm.compress(level) } }
            }
        }
        Tool.WATERMARK -> {
            var text by remember { mutableStateOf("") }
            var strength by remember { mutableFloatStateOf(.18f) }
            Sheet("Watermark", onClose) {
                OutlinedTextField(text, { text = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("Text, for example COPY") }, singleLine = true)
                Spacer(Modifier.height(16.dp))
                Text("Strength ${(strength * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
                Slider(strength, { strength = it }, valueRange = .08f.. .6f)
                SheetButton("Add to all pages", text.isNotBlank()) {
                    go { vm.edit("Adding watermark", "Watermark added") { i, o, pw -> StampOps.watermark(i, o, pw, text, strength) } }
                }
            }
        }
        Tool.NUMBERS -> {
            var top by remember { mutableStateOf(false) }
            var side by remember { mutableIntStateOf(1) }
            var style by remember { mutableStateOf(NumberStyle.PLAIN) }
            var first by remember { mutableStateOf("1") }
            Sheet("Page numbers", onClose) {
                Choices(listOf(false to "Bottom", true to "Top"), top) { top = it }
                Spacer(Modifier.height(10.dp))
                Choices(listOf(0 to "Left", 1 to "Centre", 2 to "Right"), side) { side = it }
                Spacer(Modifier.height(10.dp))
                Choices(listOf(NumberStyle.PLAIN to "1", NumberStyle.OF_TOTAL to "1 / $pages"), style) { style = it }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(first, { v -> first = v.filter(Char::isDigit).take(5) }, Modifier.fillMaxWidth(), label = { Text("First number") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                SheetButton("Add numbers", first.isNotEmpty()) {
                    val place = NumberPlace.entries[(if (top) 0 else 3) + side]
                    go { vm.edit("Adding numbers", "Page numbers added") { i, o, pw -> StampOps.pageNumbers(i, o, pw, place, style, first.toInt()) } }
                }
            }
        }
        Tool.PASSWORD -> Sheet("Password", onClose) {
            if (vm.facts.encrypted) {
                Explain("This PDF is protected. Removing the password lets anyone who has the file open it.")
                SheetButton("Remove password") {
                    go { vm.edit("Removing password", "Password removed. Save to keep it that way.", newPassword = { null }) { i, o, pw -> PdfEdit.removePassword(i, o, pw) } }
                }
            } else {
                var a by remember { mutableStateOf("") }
                var b by remember { mutableStateOf("") }
                Explain("Anyone opening the file will need this password. Folio can't recover it if you forget it.")
                Spacer(Modifier.height(14.dp))
                PasswordField(a, { a = it }, "Password")
                Spacer(Modifier.height(8.dp))
                PasswordField(b, { b = it }, "Same password again", if (b.isNotEmpty() && !a.startsWith(b)) "These don't match" else null)
                SheetButton("Add password", a.isNotEmpty() && a == b) {
                    go { vm.edit("Adding password", "Password added. Save to keep it.", newPassword = { a }) { i, o, pw -> PdfEdit.setPassword(i, o, pw, a) } }
                }
            }
        }
        Tool.OCR -> Sheet("Recognise text", onClose) {
            Explain("Reads scanned pages so you can search, select and copy their words. Works in Portuguese, English and other languages with Latin letters. It happens on your phone.")
            SheetButton(if (pages == 1) "Read the page" else "Read $pages pages") { go(vm::recognise) }
        }
        Tool.TO_IMAGES -> {
            var which by remember { mutableIntStateOf(0) }
            var range by remember { mutableStateOf("") }
            val list = when (which) { 0 -> (0 until pages).toList(); 1 -> listOf(vm.state.currentPage); else -> PageRanges.parse(range, pages)?.flatten()?.distinct() }
            Sheet("PDF to photos", onClose) {
                Choices(listOf(0 to "All pages", 1 to "This page", 2 to "Choose"), which) { which = it }
                if (which == 2) { Spacer(Modifier.height(12.dp)); RangeField(range, pages, list != null) { range = it } }
                Spacer(Modifier.height(12.dp))
                Explain("Saved as JPG in your Gallery.")
                SheetButton(if (list?.size == 1) "Save 1 photo" else "Save ${list?.size ?: ""} photos", list != null) { go { vm.toImages(list!!) } }
            }
        }
        Tool.SPLIT -> {
            var every by remember { mutableStateOf(true) }
            var n by remember { mutableStateOf("1") }
            var range by remember { mutableStateOf("") }
            val parts = if (every) n.toIntOrNull()?.takeIf { it in 1..pages }?.let { PageRanges.everyN(it, pages) } else PageRanges.parse(range, pages)
            val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
                if (uri != null && parts != null) go { vm.split(parts, uri) }
            }
            Sheet("Split", onClose) {
                Choices(listOf(true to "Every few pages", false to "By range"), every) { every = it }
                Spacer(Modifier.height(12.dp))
                if (every) OutlinedTextField(n, { v -> n = v.filter(Char::isDigit).take(4) }, Modifier.fillMaxWidth(), label = { Text("Pages in each file") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                else RangeField(range, pages, parts != null) { range = it }
                Spacer(Modifier.height(8.dp))
                Explain("Each new PDF contains only its own pages. The original stays as it is.")
                SheetButton(if (parts == null) "Choose folder" else "Choose folder for ${parts.size} PDF${if (parts.size == 1) "" else "s"}", parts != null) { pick.launch(null) }
            }
        }
        else -> Unit
    }
}

@Composable
private fun RangeField(value: String, pages: Int, ok: Boolean, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text("Pages, for example 1-3, 5") }, singleLine = true,
        isError = value.isNotEmpty() && !ok, supportingText = { Text("From 1 to $pages") })
