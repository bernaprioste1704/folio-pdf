package app.folio.pdf.ui.viewer

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.folio.pdf.data.Export
import app.folio.pdf.pdf.*
import app.folio.pdf.ui.*
import app.folio.pdf.ui.pages.PagesScreen
import app.folio.pdf.ui.theme.Highlighter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun ViewerScreen(vm: ViewerModel, startWith: Tool?, onOpen: (String) -> Unit, onExit: () -> Unit) {
    when (val p = vm.phase) {
        Phase.Loading -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), Alignment.Center) { CircularProgressIndicator() }
        is Phase.NeedsPassword -> Unlock(vm, p.wrong, onExit)
        is Phase.Failed -> Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), Arrangement.Center) {
            EmptyState(Icons.Outlined.ErrorOutline, p.message, "It may be damaged, or not finished downloading.", "Back", onExit)
        }
        Phase.Ready -> Ready(vm, startWith, onOpen, onExit)
    }
}

@Composable
private fun Unlock(vm: ViewerModel, wrong: Boolean, onExit: () -> Unit) {
    var text by remember { mutableStateOf("") }
    BackHandler(onBack = onExit)
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().imePadding().padding(28.dp),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.Lock, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text(vm.entry?.name.orEmpty(), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(20.dp))
        PasswordField(text, { text = it }, "Password for this PDF", if (wrong) "That password doesn't open it" else null) { vm.open(text) }
        SheetButton("Open", text.isNotEmpty()) { vm.open(text) }
        TextButton(onExit) { Text("Cancel") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Ready(vm: ViewerModel, startWith: Tool?, onOpen: (String) -> Unit, onExit: () -> Unit) {
    val reader = vm.reader ?: return
    val state = vm.state
    val density = LocalDensity.current
    val context = LocalContext.current
    val activity = LocalActivity.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val insets = WindowInsets.systemBars
    val topInset = insets.getTop(density)
    val bottomInset = insets.getBottom(density)

    var searching by rememberSaveableBool()
    var showTools by remember { mutableStateOf(false) }
    var tool by remember { mutableStateOf<Tool?>(null) }
    var showContents by remember { mutableStateOf(false) }
    var showGoTo by remember { mutableStateOf(false) }
    var showSign by remember { mutableStateOf(false) }
    var showPages by rememberSaveableBool()
    var showDetails by remember { mutableStateOf(false) }
    var showSave by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) vm.saveAs(uri) { id -> if (leaving) onExit() else if (id != vm.id) onOpen(id) } else leaving = false
    }

    fun start(t: Tool) {
        showTools = false
        when (t) {
            Tool.MARK -> vm.startMarking()
            Tool.SIGN -> { vm.stopMarking(); showSign = true }
            Tool.FORM -> if (vm.facts.spots.isEmpty()) vm.message = "This PDF has no fillable fields. Use Mark up, then Text, to write on it." else { vm.stopMarking(); vm.filling = true }
            Tool.PAGES -> { vm.stopMarking(); showPages = true }
            Tool.PRINT -> vm.print { file -> activity?.let { Export.print(it, file, vm.entry?.name ?: "Document", reader.pageCount) } }
            else -> { vm.stopMarking(); tool = t }
        }
    }

    var started by rememberSaveableBool()
    LaunchedEffect(Unit) {
        if (!started && startWith != null) {
            started = true
            // Form fields are found in the background just after opening.
            if (startWith == Tool.FORM) { var n = 0; while (vm.facts.spots.isEmpty() && n++ < 20) delay(100) }
            start(startWith)
        }
    }
    LaunchedEffect(Unit) { snapshotFlow { state.currentPage to vm.version }.collectLatest { delay(300); vm.rememberPlace(it.first) } }
    LaunchedEffect(vm.message) { vm.message?.let { vm.message = null; snack.currentSnackbarData?.dismiss(); scope.launch { snack.showSnackbar(it) } } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.flush() }

    val inMode = vm.marking || vm.filling || vm.placing != null
    val bars = vm.barsShown || inMode || searching
    BackHandler {
        when {
            vm.placing != null -> vm.placing = null
            vm.selection != null -> vm.selection = null
            vm.marking -> vm.stopMarking()
            vm.filling -> vm.filling = false
            searching -> { searching = false; vm.search("") }
            vm.dirty -> leaving = true
            else -> onExit()
        }
    }
    val hits = remember(vm.hits, vm.hit) {
        vm.hits.withIndex().flatMap { (i, h) -> h.boxes.map { Triple(h.page, it, i == vm.hit) } }.groupBy({ it.first }, { it.second to it.third })
    }
    val spots = remember(vm.facts, vm.filling) { if (vm.filling) vm.facts.spots.groupBy({ it.page }, { it.box }) else emptyMap() }

    if (showPages) { PagesScreen(vm, { showPages = false }, onOpen); Overlays(vm); return }

    Box(Modifier.fillMaxSize().background(if (vm.settings.nightPages) MaterialTheme.colorScheme.surfaceContainerLowest else MaterialTheme.colorScheme.surfaceVariant)) {
        PdfCanvas(
            state, reader, vm.version, vm.settings.nightPages,
            gap = with(density) { 8.dp.toPx() }, topPad = with(density) { 64.dp.toPx() } + topInset, bottomPad = with(density) { 96.dp.toPx() } + bottomInset,
            vm.selection, hits, spots, vm.shownMarks, vm.marking, vm.pageText, vm, vm::rendered,
        )
        vm.placing?.let { PlacingFrame(vm, it) }
        vm.selection?.let { s ->
            SelectionBar(
                vm, s,
                onCopy = {
                    if (vm.facts.canCopy) { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Text", clean(s.text)))) }; vm.selection = null }
                    else vm.message = "The author does not allow copying from this PDF"
                },
            )
        }

        AnimatedVisibility(bars && !searching && reader.pageCount > 1, Modifier.align(Alignment.CenterEnd), enter = fadeIn(), exit = fadeOut()) {
            Scrubber(state, reader.pageCount, topInset, bottomInset)
        }

        // Top
        AnimatedVisibility(bars, Modifier.align(Alignment.TopCenter), enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 3.dp) {
                Column(Modifier.statusBarsPadding()) {
                    if (searching) SearchBar(vm, { searching = false; vm.search("") }) { searching = false; vm.search(""); tool = Tool.OCR }
                    else Row(Modifier.height(60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ if (vm.dirty) leaving = true else onExit() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                            Text(vm.entry?.name.orEmpty().removeSuffix(".pdf"), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (vm.dirty) Text(if (vm.unsavedNew) "Not saved to your phone yet" else "Unsaved changes", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (vm.canUndo || vm.pending.isNotEmpty() || vm.canRedo) {
                            IconButton(vm::undo, enabled = vm.canUndo || vm.pending.isNotEmpty()) { Icon(Icons.AutoMirrored.Outlined.Undo, "Undo") }
                            if (vm.canRedo && vm.pending.isEmpty()) IconButton(vm::redo) { Icon(Icons.AutoMirrored.Outlined.Redo, "Redo") }
                        }
                        if (vm.dirty) FilledTonalButton({ vm.flush(); if (vm.unsavedNew || !vm.canOverwrite) saver.launch(vm.suggestedName) else showSave = true }, contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Save") }
                        else if (!vm.marking) IconButton({ searching = true }) { Icon(Icons.Outlined.Search, "Search") }
                        MoreMenu(
                            vm, state.currentPage,
                            onSearch = { searching = true }.takeIf { vm.dirty }, onContents = { showContents = true }, onGoTo = { showGoTo = true },
                            onShare = { vm.share { Export.share(context, it) } }, onDetails = { showDetails = true },
                        )
                    }
                }
            }
        }

        // Bottom
        Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
            SnackbarHost(snack, Modifier.padding(bottom = 4.dp))
            AnimatedVisibility(bars && !inMode && !searching, enter = fadeIn(), exit = fadeOut()) {
                Surface({ showGoTo = true }, shape = CircleShape, color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = .85f)) {
                    Text("${state.currentPage + 1} / ${reader.pageCount}", Modifier.padding(horizontal = 14.dp, vertical = 6.dp).semantics { contentDescription = "Page ${state.currentPage + 1} of ${reader.pageCount}. Go to page" },
                        color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.labelLarge)
                }
            }
            AnimatedVisibility(bars && !searching, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
                Surface(
                    Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp).widthIn(max = 560.dp).fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 6.dp,
                ) {
                    val placing = vm.placing
                    when {
                        placing != null -> PlacingBar(vm, placing)
                        vm.marking -> MarkBar(vm) { showSign = true }
                        vm.filling -> Row(Modifier.padding(start = 20.dp, end = 10.dp).height(64.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Tap a field to fill it in", Modifier.weight(1f)); Button({ vm.filling = false }) { Text("Done") }
                        }
                        else -> Row(Modifier.fillMaxWidth().height(68.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                            BarItem(Icons.Outlined.BorderColor, "Mark up") { start(Tool.MARK) }
                            BarItem(Icons.Outlined.Draw, "Sign") { start(Tool.SIGN) }
                            if (vm.facts.spots.isNotEmpty()) BarItem(Icons.Outlined.EditNote, "Fill in") { start(Tool.FORM) }
                            BarItem(Icons.Outlined.GridView, "Pages") { start(Tool.PAGES) }
                            BarItem(Icons.Outlined.Handyman, "Tools") { showTools = true }
                        }
                    }
                }
            }
        }
    }

    // Sheets and dialogs
    if (showTools) Sheet("Tools", { showTools = false }) { ToolGrid(Tool.entries.filter { it.group == Tool.Group.FINISH }, ::start) }
    tool?.let { ToolSheet(it, vm) { tool = null } }
    if (showSign) SignatureSheet(vm.settings, { showSign = false }) { s, c -> showSign = false; vm.place(s, c) }
    if (showContents) ContentsSheet(vm) { showContents = false }
    if (showGoTo) AskText("Go to page", "Go", number = true, hint = "1 to ${reader.pageCount}", onClose = { showGoTo = false }) { t ->
        t.trim().toIntOrNull()?.let { state.goToPage(it - 1) }; showGoTo = false
    }
    if (showDetails) Details(vm) { showDetails = false }
    if (showSave) Sheet("Save changes", { showSave = false }) {
        Explain("A copy leaves the original as it was.")
        SheetButton("Save a copy") { showSave = false; saver.launch(vm.suggestedName) }
        Spacer(Modifier.height(10.dp))
        OutlinedButton({ showSave = false; vm.overwrite() }, Modifier.fillMaxWidth().height(52.dp)) { Text("Overwrite the original") }
    }
    if (leaving) LeaveSheet(vm, { leaving = false }, { saver.launch(vm.suggestedName) }, onExit)
    vm.openText?.let { (page, at) -> AskText("Write on the page", "Place", multiline = true, onClose = { vm.openText = null }) { vm.openText = null; vm.placeText(page, at, it) } }
    vm.openNewNote?.let { (page, at) -> AskText("Add a note", "Add", multiline = true, onClose = { vm.openNewNote = null }) { vm.openNewNote = null; vm.addNote(page, at, it) } }
    vm.openSpot?.let { FieldEditor(vm, it) }
    vm.openNote?.let { a ->
        AlertDialog(
            { vm.openNote = null },
            title = { Text(when (a.type) { "Text" -> "Note"; "FreeText" -> "Text"; "Stamp" -> if (a.contents == "Signature") "Signature" else "Stamp"; "Ink" -> "Drawing"; "StrikeOut" -> "Strike-through"; else -> a.type }) },
            text = a.contents.takeIf { it.isNotBlank() && a.type != "Stamp" }?.let { { Text(it) } },
            confirmButton = { TextButton({ vm.openNote = null }) { Text("Close") } },
            dismissButton = { TextButton({ vm.openNote = null; vm.delete(a) }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        )
    }
    vm.openLink?.let { uri ->
        AlertDialog(
            { vm.openLink = null }, title = { Text("Open this link?") }, text = { Text(uri) },
            confirmButton = {
                TextButton({
                    vm.openLink = null
                    val u = Uri.parse(uri.trim())
                    val ok = u.scheme?.lowercase() in setOf("http", "https", "mailto", "tel")
                    if (!ok || runCatching { context.startActivity(Intent(if (u.scheme == "tel") Intent.ACTION_DIAL else Intent.ACTION_VIEW, u)) }.isFailure) vm.message = "No app can open that link"
                }) { Text("Open") }
            },
            dismissButton = { TextButton({ vm.openLink = null }) { Text("Cancel") } },
        )
    }
    Overlays(vm)
}

@Composable
private fun rememberSaveableBool() = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

/** Shown over the viewer and the page organiser alike. */
@Composable
private fun Overlays(vm: ViewerModel) {
    vm.busy?.let { b ->
        // Quick jobs finish before this would be anything but a flicker.
        var late by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { delay(250); late = true }
        if (late) BusyCard(b.label, b.progress, if (b.cancellable) vm::cancelTask else null)
    }
    if (vm.restricted != null) {
        var pw by remember { mutableStateOf("") }
        AlertDialog(
            { vm.restricted = null }, title = { Text("The author restricted this PDF") },
            text = { Column { Explain("To make this change, enter the owner password."); Spacer(Modifier.height(12.dp)); PasswordField(pw, { pw = it }, "Owner password") } },
            confirmButton = { TextButton({ vm.unlockEditing(pw) }, enabled = pw.isNotEmpty()) { Text("Continue") } },
            dismissButton = { TextButton({ vm.restricted = null }) { Text("Cancel") } },
        )
    }
}

private fun clean(s: String) = s.replace("\r\n", "\n").replace('\r', '\n').filter { it == '\n' || it == '\t' || !it.isISOControl() }

@Composable
private fun BarItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(Modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp).widthIn(min = 44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null); Spacer(Modifier.height(3.dp)); Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
private fun MoreMenu(vm: ViewerModel, page: Int, onSearch: (() -> Unit)?, onContents: () -> Unit, onGoTo: () -> Unit, onShare: () -> Unit, onDetails: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val marked = page in vm.entry?.bookmarks.orEmpty()
    Box {
        IconButton({ open = true }) { Icon(Icons.Outlined.MoreVert, "More") }
        DropdownMenu(open, { open = false }) {
            @Composable fun item(label: String, icon: ImageVector, f: () -> Unit) = DropdownMenuItem({ Text(label) }, { open = false; f() }, leadingIcon = { Icon(icon, null) })
            if (onSearch != null) item("Search", Icons.Outlined.Search, onSearch)
            item("Share", Icons.Outlined.Share, onShare)
            item("Contents and bookmarks", Icons.AutoMirrored.Outlined.List, onContents)
            item(if (marked) "Remove bookmark" else "Bookmark this page", if (marked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder) { vm.toggleBookmark(page) }
            item("Go to page", Icons.Outlined.Pin, onGoTo)
            item(if (vm.settings.nightPages) "Day pages" else "Night pages", if (vm.settings.nightPages) Icons.Outlined.LightMode else Icons.Outlined.DarkMode) { vm.settings.chooseNightPages(!vm.settings.nightPages) }
            item("Details", Icons.Outlined.Info, onDetails)
        }
    }
}

@Composable
private fun SearchBar(vm: ViewerModel, onClose: () -> Unit, onRecognise: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(Modifier.height(60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClose) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Close search") }
        Box(Modifier.weight(1f)) {
            if (vm.query.isEmpty()) Text("Search in this PDF", color = MaterialTheme.colorScheme.onSurfaceVariant)
            BasicTextField(
                vm.query, vm::search, Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Search in this PDF" }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); vm.showHit(vm.hit) }),
            )
        }
        when {
            vm.hits.isNotEmpty() -> {
                Text("${vm.hit + 1} of ${vm.hits.size}", style = MaterialTheme.typography.labelLarge)
                IconButton({ keyboard?.hide(); vm.showHit(vm.hit - 1) }) { Icon(Icons.Outlined.KeyboardArrowUp, "Previous result") }
                IconButton({ keyboard?.hide(); vm.showHit(vm.hit + 1) }) { Icon(Icons.Outlined.KeyboardArrowDown, "Next result") }
            }
            vm.searching -> CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp), strokeWidth = 2.dp)
            vm.query.isNotBlank() && vm.noText -> TextButton(onRecognise) { Text("Recognise text") }
            vm.query.isNotBlank() -> Text("Not found", Modifier.padding(end = 14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (vm.query.isNotBlank() && vm.noText && !vm.searching) Text("These pages are pictures, so there is no text to search yet.", Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Scrubber(state: ViewerState, pages: Int, topInset: Int, bottomInset: Int) {
    var dragging by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxHeight().padding(vertical = 80.dp).width(140.dp), Alignment.TopEnd) {
        val density = LocalDensity.current
        val track = with(density) { maxHeight.toPx() - 48.dp.toPx() } - topInset - bottomInset
        val at = topInset + track * state.fraction
        if (dragging) Surface(Modifier.offset { IntOffset(-with(density) { 44.dp.roundToPx() }, at.roundToInt()) }, shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
            Text("${state.currentPage + 1} / $pages", Modifier.padding(horizontal = 14.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleSmall)
        }
        Box(
            Modifier.offset { IntOffset(0, at.roundToInt()) }.size(32.dp, 48.dp).pointerInput(track) {
                var y = 0f
                detectVerticalDragGestures(
                    onDragStart = { dragging = true; y = state.fraction * track }, onDragEnd = { dragging = false }, onDragCancel = { dragging = false },
                ) { c, d -> c.consume(); y = (y + d).coerceIn(0f, track); state.scrollTo(y / track) }
            }.semantics { contentDescription = "Drag to scroll through the pages" },
            Alignment.CenterEnd,
        ) { Box(Modifier.padding(end = 4.dp).size(5.dp, 40.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (dragging) 1f else .55f), CircleShape)) }
    }
}

@Composable
private fun BoxScope.SelectionBar(vm: ViewerModel, s: Selection, onCopy: () -> Unit) {
    val density = LocalDensity.current
    val area = s.boxes.map { vm.state.toScreen(s.page, it) }
    val top = area.minOf { it.top }
    val bottom = area.maxOf { it.bottom }
    val h = with(density) { 56.dp.toPx() }
    val bar = with(density) { 110.dp.toPx() }
    val y = when {
        top - h - 30 > bar -> top - h - 30
        bottom + h + 90 < vm.state.viewport.height - bar -> bottom + 90
        else -> vm.state.viewport.height / 2f
    }
    Surface(Modifier.align(Alignment.TopCenter).offset { IntOffset(0, y.roundToInt()) }, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 6.dp) {
        Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onCopy) { Icon(Icons.Outlined.ContentCopy, "Copy") }
            IconButton({ vm.markSelection(MarkupKind.HIGHLIGHT) }) { Icon(Icons.Outlined.BorderColor, "Highlight") }
            IconButton({ vm.markSelection(MarkupKind.UNDERLINE) }) { Icon(Icons.Outlined.FormatUnderlined, "Underline") }
            IconButton({ vm.markSelection(MarkupKind.STRIKEOUT) }) { Icon(Icons.Outlined.FormatStrikethrough, "Strike through") }
        }
    }
}

private val lights = listOf(0xFFD84D to "Yellow", 0x8CE3A1 to "Green", 0x8FC7FF to "Blue", 0xFFA6C9 to "Pink")
private val inks = listOf(0x2536C9 to "Blue", 0x111111 to "Black", 0xD92D20 to "Red", 0x178A4C to "Green")

@Composable
private fun MarkBar(vm: ViewerModel, onSign: () -> Unit) {
    Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
        val t = vm.markTool
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                when (t) {
                    MarkTool.HIGHLIGHT -> lights.forEach { (c, n) -> Swatch(c, n, vm.lightColor == c) { vm.lightColor = c } }
                    MarkTool.UNDERLINE, MarkTool.PEN, MarkTool.TEXT -> inks.forEach { (c, n) -> Swatch(c, n, vm.inkColor == c) { vm.inkColor = c } }
                    MarkTool.NOTE -> Text("Tap where the note goes", Modifier.padding(12.dp))
                    MarkTool.ERASE -> Text("Tap a mark to erase it", Modifier.padding(12.dp))
                    MarkTool.STRIKEOUT -> Text("Drag across the words", Modifier.padding(12.dp))
                }
                if (t == MarkTool.PEN) {
                    val widths = listOf(1.2f, 2.5f, 5f)
                    IconButton({ vm.penWidth = widths[(widths.indexOf(vm.penWidth) + 1) % 3] }, Modifier.semantics { contentDescription = "Pen thickness" }) {
                        Box(Modifier.size(24.dp, (vm.penWidth * 1.6f).dp).background(MaterialTheme.colorScheme.onSurface, CircleShape))
                    }
                }
            }
            Button({ vm.stopMarking() }, contentPadding = PaddingValues(horizontal = 18.dp)) { Text("Done") }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            @Composable fun item(v: MarkTool, icon: ImageVector, label: String) = FilledIconToggleButton(
                t == v, { vm.markTool = v }, Modifier.size(44.dp),
                colors = IconButtonDefaults.filledIconToggleButtonColors(containerColor = androidx.compose.ui.graphics.Color.Transparent, checkedContainerColor = MaterialTheme.colorScheme.primaryContainer, checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer),
            ) { Icon(icon, label) }
            item(MarkTool.HIGHLIGHT, Icons.Outlined.BorderColor, "Highlight")
            item(MarkTool.UNDERLINE, Icons.Outlined.FormatUnderlined, "Underline")
            item(MarkTool.STRIKEOUT, Icons.Outlined.FormatStrikethrough, "Strike through")
            item(MarkTool.PEN, Icons.Outlined.Gesture, "Pen")
            item(MarkTool.TEXT, Icons.Outlined.TextFields, "Text")
            item(MarkTool.NOTE, Icons.AutoMirrored.Outlined.StickyNote2, "Note")
            item(MarkTool.ERASE, Icons.Outlined.CleaningServices, "Eraser")
        }
    }
}

@Composable
private fun PlacingFrame(vm: ViewerModel, p: Placing) {
    val state = vm.state
    val density = LocalDensity.current
    val now by rememberUpdatedState(p)
    val size = vm.reader?.sizes?.getOrNull(p.page) ?: return
    val ink = MaterialTheme.colorScheme.primary
    val box = when (p) {
        is Placing.Sign -> p.box
        is Placing.Write -> {
            val paint = remember { android.graphics.Paint().apply { typeface = android.graphics.Typeface.SANS_SERIF; textSize = 100f } }
            val lines = p.text.split('\n')
            Box(p.at.x, p.at.y, p.at.x + lines.maxOf { paint.measureText(it) } / 100 * p.size, p.at.y + lines.size * p.size * AnnotOps.LINE_HEIGHT)
        }
    }
    val r = state.toScreen(p.page, box)
    Canvas(Modifier.fillMaxSize()) { mark(state, p.mark(), vm.settings.nightPages) }
    val pad = with(density) { 10.dp.toPx() }
    Box(
        Modifier.offset { IntOffset((r.left - pad).roundToInt(), (r.top - pad).roundToInt()) }
            .size(with(density) { (r.width + 2 * pad).toDp() }, with(density) { (r.height + 2 * pad).toDp() })
            .border(1.5.dp, ink, RoundedCornerShape(6.dp))
            .semantics { contentDescription = "Drag to move" }
            .pointerInput(Unit) {
                detectDragGestures { c, d ->
                    c.consume()
                    val s = state.scale(now.page)
                    vm.placing = when (val n = now) {
                        is Placing.Sign -> n.copy(box = vm.inside(Box(n.box.left + d.x / s, n.box.top + d.y / s, n.box.right + d.x / s, n.box.bottom + d.y / s), size))
                        is Placing.Write -> n.copy(at = Pt((n.at.x + d.x / s).coerceIn(0f, size.width - 8), (n.at.y + d.y / s).coerceIn(0f, size.height - 8)))
                    }
                }
            },
    ) {
        if (p is Placing.Sign) Box(
            Modifier.align(Alignment.BottomEnd).offset(16.dp, 16.dp).size(44.dp).semantics { contentDescription = "Drag to resize" }.pointerInput(Unit) {
                detectDragGestures { c, d ->
                    c.consume()
                    (now as? Placing.Sign)?.let { n ->
                        val w = (n.box.width + d.x / state.scale(n.page)).coerceIn(24f, size.width - n.box.left)
                        val h = w * n.box.height / n.box.width
                        if (n.box.top + h <= size.height) vm.placing = n.copy(box = Box(n.box.left, n.box.top, n.box.left + w, n.box.top + h))
                    }
                }
            }, Alignment.Center,
        ) { Box(Modifier.size(20.dp).shadow(2.dp, CircleShape).background(ink, CircleShape)) }
    }
}

@Composable
private fun PlacingBar(vm: ViewerModel, p: Placing) {
    Row(Modifier.height(64.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton({ vm.placing = null }) { Text("Cancel") }
        Row(Modifier.weight(1f), Arrangement.Center, Alignment.CenterVertically) {
            if (p is Placing.Write) {
                IconButton({ vm.placing = p.copy(size = (p.size / 1.15f).coerceAtLeast(4f)) }) { Icon(Icons.Outlined.TextDecrease, "Smaller text") }
                IconButton({ vm.placing = p.copy(size = (p.size * 1.15f).coerceAtMost(120f)) }) { Icon(Icons.Outlined.TextIncrease, "Larger text") }
            } else Text("Drag to move or resize", style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
        Button(vm::confirmPlacing) { Text("Place") }
    }
}

@Composable
private fun FieldEditor(vm: ViewerModel, spot: FormSpot) {
    val close = { vm.openSpot = null }
    if (spot.kind == FieldKind.TEXT) AskText(spot.label.ifBlank { "Fill in" }, "Done", spot.value, spot.multiline, maxLength = spot.maxLength, onClose = close) { close(); vm.fill(spot, it) }
    else Sheet(spot.label.ifBlank { "Choose" }, close) {
        for (o in spot.options) Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { close(); vm.fill(spot, o) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(o == spot.value, null, Modifier.padding(12.dp)); Text(o)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContentsSheet(vm: ViewerModel, onClose: () -> Unit) {
    var marks by remember { mutableStateOf(vm.outline.isEmpty()) }
    val bookmarks = vm.entry?.bookmarks.orEmpty()
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Choices(listOf(false to "Contents", true to "Bookmarks"), marks) { marks = it }
            Spacer(Modifier.height(12.dp))
            if (!marks && vm.outline.isEmpty()) EmptyState(Icons.AutoMirrored.Outlined.List, "No contents list", "This PDF was made without one.")
            if (marks && bookmarks.isEmpty()) EmptyState(Icons.Outlined.BookmarkBorder, "No bookmarks yet", "Use “Bookmark this page” in the menu to find a page again.")
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 560.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                @Composable fun row(title: String, page: Int?, depth: Int) = Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable(page != null) { vm.state.goToPage(page!!); onClose() }.padding(start = (12 + 16 * depth.coerceAtMost(5)).dp, end = 12.dp, top = 13.dp, bottom = 13.dp),
                ) {
                    Text(title.ifBlank { "Untitled" }, Modifier.weight(1f), fontWeight = if (depth == 0) FontWeight.Medium else FontWeight.Normal)
                    if (page != null) Text("${page + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (marks) itemsIndexed(bookmarks) { _, p -> row("Page ${p + 1}", p, 0) }
                else itemsIndexed(vm.outline) { _, o -> row(o.title, o.page, o.depth) }
            }
        }
    }
}

@Composable
private fun Details(vm: ViewerModel, onClose: () -> Unit) = Sheet("Details", onClose) {
    val e = vm.entry ?: return@Sheet
    val s = vm.reader?.sizes?.firstOrNull()
    @Composable fun line(k: String, v: String) = Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(k, Modifier.width(110.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(v, Modifier.weight(1f))
    }
    line("Name", e.name)
    line("Pages", "${e.pages}")
    line("Size", ViewerModel.size(e.size))
    if (s != null) line("Page size", "%.0f × %.0f mm".format(s.width * .3528f, s.height * .3528f))
    line("Password", if (vm.facts.encrypted) "Protected" else "None")
    if (vm.facts.signed) line("Signature", "Digitally signed. Editing will make that signature invalid.")
}

@Composable
private fun LeaveSheet(vm: ViewerModel, onStay: () -> Unit, onSaveCopy: () -> Unit, onExit: () -> Unit) {
    val new = vm.unsavedNew
    Sheet(if (new) "Save this PDF?" else "Save your changes?", onStay) {
        if (new) Explain("You can also keep it in Folio only, and find it under Files.")
        SheetButton(if (new) "Save to phone" else "Save a copy", onClick = onSaveCopy)
        Spacer(Modifier.height(10.dp))
        val wide = Modifier.fillMaxWidth().height(52.dp)
        if (new) OutlinedButton({ onStay(); vm.keep(onExit) }, wide) { Text("Keep in Folio only") }
        else if (vm.canOverwrite) OutlinedButton({ onStay(); vm.overwrite(onExit) }, wide) { Text("Overwrite the original") }
        Spacer(Modifier.height(6.dp))
        TextButton({ if (new) vm.deleteDocument() else vm.discard(); onExit() }, wide) { Text(if (new) "Delete" else "Discard changes", color = MaterialTheme.colorScheme.error) }
    }
}
