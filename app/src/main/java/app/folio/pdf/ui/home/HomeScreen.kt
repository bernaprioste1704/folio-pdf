package app.folio.pdf.ui.home

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Handyman
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.folio.pdf.BuildConfig
import app.folio.pdf.data.DocEntry
import app.folio.pdf.data.Export
import app.folio.pdf.data.Library
import app.folio.pdf.data.Look
import app.folio.pdf.data.Settings
import app.folio.pdf.pdf.TextSearch
import app.folio.pdf.ui.*
import app.folio.pdf.ui.viewer.ViewerModel
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(home: HomeModel, onOpen: (String, Tool?) -> Unit, onMerge: () -> Unit) {
    val docs by home.library.docs.collectAsState()
    val activity = LocalActivity.current
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var tools by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf<Tool?>(null) }
    var settings by remember { mutableStateOf(false) }
    var photos by remember { mutableStateOf<List<Uri>>(emptyList()) }
    LaunchedEffect(home.message) { home.message?.let { home.message = null; scope.launch { snack.showSnackbar(it) } } }

    val open = { id: String -> val t = choosing; choosing = null; onOpen(id, t) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) home.open(uri, open) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(100)) { photos = it }
    val scanner = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pdf?.uri?.let { home.fromScan(it) { id -> onOpen(id, null) } }
    }
    fun scan() {
        val options = GmsDocumentScannerOptions.Builder().setGalleryImportAllowed(true)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF).setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL).build()
        GmsDocumentScanning.getClient(options).getStartScanIntent(activity ?: return)
            .addOnSuccessListener { scanner.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { home.message = "The scanner isn't ready. It is set up by Google Play services the first time, so check your connection and try again." }
    }
    fun start(t: Tool) = when (t) {
        Tool.MERGE -> onMerge()
        Tool.SCAN -> scan()
        Tool.FROM_IMAGES -> photoPicker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
        else -> choosing = t
    }
    BackHandler(tools) { tools = false }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                NavigationBarItem(!tools, { tools = false }, { Icon(if (tools) Icons.Outlined.Folder else Icons.Filled.Folder, null) }, label = { Text("Files") })
                NavigationBarItem(tools, { tools = true }, { Icon(if (tools) Icons.Filled.Handyman else Icons.Outlined.Handyman, null) }, label = { Text("Tools") })
                NavigationBarItem(false, ::scan, { Icon(Icons.Outlined.DocumentScanner, null) }, label = { Text("Scan") })
            }
        },
        floatingActionButton = {
            if (!tools && docs.isNotEmpty()) ExtendedFloatingActionButton({ picker.launch(arrayOf("application/pdf")) }, containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
                Icon(Icons.Outlined.FolderOpen, null); Spacer(Modifier.width(10.dp)); Text("Open PDF")
            }
        },
    ) { pad ->
        if (tools) LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, pad.calculateTopPadding() + 20.dp, 20.dp, pad.calculateBottomPadding() + 24.dp)) {
            item { Text("Tools", style = MaterialTheme.typography.headlineLarge) }
            for (g in Tool.Group.entries) item {
                Text(g.label, Modifier.padding(top = 26.dp, bottom = 12.dp), style = MaterialTheme.typography.titleMedium)
                ToolGrid(Tool.entries.filter { it.group == g }, ::start)
            }
        } else Files(home, docs, pad, { onOpen(it, null) }, { settings = true }) { picker.launch(arrayOf("application/pdf")) }
    }

    choosing?.let { t ->
        Sheet("${t.label}: choose a PDF", { choosing = null }) {
            Button({ picker.launch(arrayOf("application/pdf")) }, Modifier.fillMaxWidth().height(52.dp)) { Icon(Icons.Outlined.FolderOpen, null); Spacer(Modifier.width(10.dp)); Text("Browse files") }
            if (docs.isNotEmpty()) Text("Recent", Modifier.padding(top = 22.dp, bottom = 6.dp), style = MaterialTheme.typography.titleMedium)
            for (d in docs.take(12)) DocRow(home.library, d, null) { open(d.id) }
        }
    }
    if (photos.isNotEmpty()) {
        var a4 by remember { mutableStateOf(true) }
        Sheet(if (photos.size == 1) "1 photo to PDF" else "${photos.size} photos to PDF", { photos = emptyList() }) {
            Choices(listOf(true to "A4 pages", false to "Fit each photo"), a4) { a4 = it }
            SheetButton("Make PDF") { val p = photos; photos = emptyList(); home.fromImages(p, a4) { onOpen(it, null) } }
        }
    }
    if (settings) SettingsSheet(home) { settings = false }
    home.busy?.let { BusyCard(it.label, it.progress, if (it.cancellable) home::cancel else null) }
}

@Composable
private fun Files(home: HomeModel, docs: List<DocEntry>, pad: PaddingValues, onOpen: (String) -> Unit, onSettings: () -> Unit, onBrowse: () -> Unit) {
    var filter by rememberSaveable { mutableStateOf("") }
    val shown = remember(docs, filter) { if (filter.isBlank()) docs else docs.filter { TextSearch.find(it.name, filter).isNotEmpty() } }
    val resume = docs.firstOrNull()?.takeIf { filter.isBlank() && it.page > 0 && it.pages > 1 }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, pad.calculateTopPadding() + 12.dp, 20.dp, pad.calculateBottomPadding() + 96.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Folio", Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge)
                IconButton(onSettings) { Icon(Icons.Outlined.Settings, "Settings") }
            }
        }
        item { DefaultHint(home) }
        if (docs.isEmpty()) {
            item { EmptyState(Icons.Outlined.PictureAsPdf, "Open your first PDF", "Browse for one here, or tap a PDF in WhatsApp, Gmail or My Files and choose Folio.", "Browse files", onBrowse) }
            return@LazyColumn
        }
        if (resume != null) item { Resume(home.library, resume) { onOpen(resume.id) } }
        if (docs.size > 6) item {
            OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth().padding(top = 18.dp), placeholder = { Text("Find a file") }, singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, null) }, shape = CircleShape,
                trailingIcon = if (filter.isEmpty()) null else { { IconButton({ filter = "" }) { Icon(Icons.Outlined.Close, "Clear") } } })
        }
        item { Text(if (shown.isEmpty()) "No file with that name" else "Recent", Modifier.padding(top = 24.dp, bottom = 6.dp), style = MaterialTheme.typography.titleMedium) }
        items(shown, { it.id }) { d -> DocRow(home.library, d, home) { onOpen(d.id) } }
    }
}

@Composable
private fun Resume(library: Library, d: DocEntry, onClick: () -> Unit) {
    Row(
        Modifier.padding(top = 16.dp).fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.primaryContainer).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(library, d, 64.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text("Continue reading", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = .75f))
            Text(d.name.removeSuffix(".pdf"), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(10.dp))
            // The highlighter marks how far you got.
            Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = .12f))) {
                Box(Modifier.fillMaxWidth((d.page + 1f) / d.pages).fillMaxHeight().background(app.folio.pdf.ui.theme.Highlighter, CircleShape))
            }
            Text("Page ${d.page + 1} of ${d.pages}", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

@Composable
private fun Thumb(library: Library, d: DocEntry, width: Dp) {
    val file = library.thumbnail(d.id)
    val image by produceState<ImageBitmap?>(null, d.id, d.opened, d.pages) {
        value = withContext(Dispatchers.IO) { android.graphics.BitmapFactory.decodeFile(file.path)?.asImageBitmap() }
    }
    Box(Modifier.size(width, width * 1.3f).clip(RoundedCornerShape(8.dp)).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)), Alignment.Center) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter) }
            ?: Icon(if (d.locked) Icons.Outlined.Lock else Icons.Outlined.Description, null, tint = Color(0xFF858BA3))
    }
}

@Composable
private fun DocRow(library: Library, d: DocEntry, home: HomeModel?, onClick: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Thumb(library, d, 44.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(d.name.removeSuffix(".pdf"), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val parts = listOfNotNull(
                if (d.source == null) "Only in Folio" else null, d.pages.takeIf { it > 0 }?.let { if (it == 1) "1 page" else "$it pages" }, ViewerModel.size(d.size),
                if (System.currentTimeMillis() - d.opened < 60_000) "Just now" else DateUtils.getRelativeTimeSpanString(d.opened, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString(),
            )
            Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (home != null) Box {
            IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "Options for ${d.name}") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Share") }, {
                    menu = false
                    scope.launch { val uri = withContext(Dispatchers.IO) { runCatching { Export.copyForSharing(context, library.session(d.id).current, d.name) }.getOrNull() }; if (uri != null) Export.share(context, uri) else home.message = "Could not share this file" }
                }, leadingIcon = { Icon(Icons.Outlined.Share, null) })
                DropdownMenuItem({ Text("Remove from Folio") }, { menu = false; removing = true }, leadingIcon = { Icon(Icons.Outlined.Delete, null) })
            }
        }
    }
    if (removing) AlertDialog(
        { removing = false }, title = { Text("Remove from Folio?") },
        text = { Text(if (d.source == null) "This PDF was never saved to your phone, so removing it deletes it for good." else "The file on your phone stays where it is. Changes you haven't saved are lost.") },
        confirmButton = { TextButton({ removing = false; library.remove(d.id) }) { Text("Remove", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ removing = false }) { Text("Cancel") } },
    )
}

/** Which app opens PDFs without asking: null when Android asks each time. */
private fun defaultApp(pm: PackageManager): String? {
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://app.folio.pdf.files/x.pdf"), "application/pdf")
    val name = pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName ?: return null
    // Otherwise the answer is Android's own chooser, which is not one of the apps offered.
    return name.takeIf { n -> pm.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY).any { it.activityInfo.packageName == n } }
}

@Composable
private fun DefaultHint(home: HomeModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf(defaultApp(context.packageManager)) }
    LifecycleResumeEffect(Unit) { current = defaultApp(context.packageManager); onPauseOrDispose { } }
    if (home.settings.defaultHintHidden || current == context.packageName) return
    Column(Modifier.padding(top = 12.dp).fillMaxWidth().clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainer).padding(18.dp)) {
        Text("Open every PDF with Folio", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Explain(if (current == null) "On the next screen pick Folio, then Always." else "Another app opens PDFs now. In its settings, tap Set as default and clear it, then come back.")
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({
                val other = current
                scope.launch {
                    try {
                        if (other == null) context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(home.samplePdf(), "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        else context.startActivity(Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", other, null)))
                    } catch (e: ActivityNotFoundException) { home.message = "Open any PDF on your phone and choose Folio, then Always" }
                }
            }) { Text(if (current == null) "Choose Folio" else "Open its settings") }
            TextButton({ home.settings.hideDefaultHint() }) { Text("Not now") }
        }
    }
}

@Composable
private fun SettingsSheet(home: HomeModel, onClose: () -> Unit) {
    val s: Settings = home.settings
    val docs by home.library.docs.collectAsState()
    val used by produceState(0L, docs) { value = withContext(Dispatchers.IO) { home.library.bytesUsed() } }
    var clearing by remember { mutableStateOf(false) }
    Sheet("Settings", onClose) {
        Text("Appearance", style = MaterialTheme.typography.titleMedium); Spacer(Modifier.height(8.dp))
        Choices(listOf(Look.SYSTEM to "Phone", Look.LIGHT to "Light", Look.DARK to "Dark"), s.look, s::chooseLook)
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Night pages", style = MaterialTheme.typography.titleMedium); Explain("Light text on dark pages while reading") }
            Switch(s.nightPages, s::chooseNightPages)
        }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Recent files", style = MaterialTheme.typography.titleMedium); Explain("Folio keeps a private copy so they always reopen. Using ${ViewerModel.size(used)}.") }
            TextButton({ clearing = true }, enabled = docs.any { it.source != null }) { Text("Clear") }
        }
        HorizontalDivider(Modifier.padding(vertical = 18.dp))
        Explain("Folio ${BuildConfig.VERSION_NAME}. No ads, no account, no internet access. Built with PDFium, PDFBox and ML Kit. The scanner is part of Google Play services.")
    }
    if (clearing) AlertDialog(
        { clearing = false }, title = { Text("Clear recent files?") }, text = { Text("Files on your phone stay where they are. PDFs that exist only in Folio, or have unsaved changes, are kept.") },
        confirmButton = { TextButton({ clearing = false; docs.filter { it.source != null && !home.library.session(it.id).hasEdits }.forEach { home.library.remove(it.id) } }) { Text("Clear") } },
        dismissButton = { TextButton({ clearing = false }) { Text("Cancel") } },
    )
}
