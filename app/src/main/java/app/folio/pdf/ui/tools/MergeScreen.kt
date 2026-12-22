package app.folio.pdf.ui.tools

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MergeType
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.folio.pdf.data.DocEntry
import app.folio.pdf.ui.*
import app.folio.pdf.ui.home.HomeModel
import app.folio.pdf.ui.viewer.ViewerModel
import kotlinx.coroutines.launch
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MergeScreen(home: HomeModel, onOpen: (String) -> Unit, onExit: () -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) home.addToMerge(it) }
    val add = { picker.launch(arrayOf("application/pdf")) }
    val list = rememberLazyListState()
    val order = rememberReorderableLazyListState(list) { a, b -> home.merging = home.merging.toMutableList().apply { add(b.index, removeAt(a.index)) } }
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var locked by remember { mutableStateOf<DocEntry?>(null) }
    LaunchedEffect(home.message) { home.message?.let { home.message = null; scope.launch { snack.showSnackbar(it) } } }
    fun merge() { scope.launch { val l = home.firstLocked(); if (l != null) locked = l else home.merge(onOpen) } }

    Scaffold(
        topBar = {
            TopAppBar({ Text("Merge") }, navigationIcon = { IconButton(onExit) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") } },
                actions = { if (home.merging.isNotEmpty()) TextButton(add) { Icon(Icons.Outlined.Add, null); Spacer(Modifier.width(6.dp)); Text("Add") } })
        },
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            if (home.merging.isNotEmpty()) Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 6.dp) {
                Button(::merge, Modifier.navigationBarsPadding().fillMaxWidth().padding(16.dp).height(52.dp), enabled = home.merging.size > 1) {
                    Text(if (home.merging.size > 1) "Merge ${home.merging.size} PDFs" else "Add another PDF to merge")
                }
            }
        },
    ) { pad ->
        if (home.merging.isEmpty()) Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) {
            EmptyState(Icons.AutoMirrored.Outlined.MergeType, "Join PDFs into one", "Pick two or more, then drag them into order. The originals stay as they are.", "Choose PDFs", add)
        } else LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, pad.calculateBottomPadding() + 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(home.merging, { it.id }) { d ->
                ReorderableItem(order, d.id) { dragging ->
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(if (dragging) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainer),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.DragHandle, "Drag to reorder", Modifier.draggableHandle().padding(16.dp))
                        Column(Modifier.weight(1f).padding(vertical = 14.dp)) {
                            Text(d.name.removeSuffix(".pdf"), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(ViewerModel.size(d.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton({ home.merging = home.merging - d }) { Icon(Icons.Outlined.Close, "Leave out ${d.name}") }
                    }
                }
            }
        }
    }
    locked?.let { d ->
        var pw by remember(d) { mutableStateOf("") }
        var error by remember(d) { mutableStateOf<String?>(null) }
        AlertDialog(
            { locked = null }, title = { Text("“${d.name}” is protected") }, text = { PasswordField(pw, { pw = it; error = null }, "Password", error) },
            confirmButton = { TextButton({ scope.launch { error = home.unlock(d, pw); if (error == null) { locked = null; merge() } } }, enabled = pw.isNotEmpty()) { Text("Continue") } },
            dismissButton = { TextButton({ locked = null }) { Text("Cancel") } },
        )
    }
    home.busy?.let { BusyCard(it.label, it.progress, null) }
}
