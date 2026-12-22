package app.folio.pdf.ui.pages

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.folio.pdf.pdf.PageOps
import app.folio.pdf.pdf.PagePlan
import app.folio.pdf.ui.viewer.ViewerModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState

private data class Tile(val key: Int, val plan: PagePlan)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PagesScreen(vm: ViewerModel, onClose: () -> Unit, onOpen: (String) -> Unit) {
    val reader = vm.reader ?: return
    val start = remember(reader) { List(reader.pageCount) { Tile(it, PagePlan(it)) } }
    var tiles by remember(reader) { mutableStateOf(start) }
    var picked by remember(reader) { mutableStateOf(emptySet<Int>()) }
    var nextKey by remember(reader) { mutableIntStateOf(reader.pageCount) }
    var asking by remember { mutableStateOf(false) }
    val changed = tiles != start
    val grid = rememberLazyGridState()
    val order = rememberReorderableLazyGridState(grid) { from, to -> tiles = tiles.toMutableList().apply { add(to.index, removeAt(from.index)) } }
    val thumbs = remember(reader) { mutableStateMapOf<Int, ImageBitmap>() }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(vm.message) { vm.message?.let { vm.message = null; scope.launch { snack.showSnackbar(it) } } }

    val adder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.insert(uri, tiles.indexOfLast { it.key in picked }.let { if (it < 0) tiles.size else it + 1 })
    }
    fun apply(then: () -> Unit = onClose) {
        val plan = tiles.map { it.plan }
        vm.edit("Updating pages") { i, o, pw -> PageOps.arrange(i, o, pw, plan) }
        then()
    }
    val leave = { if (changed) asking = true else onClose() }
    BackHandler { if (picked.isNotEmpty()) picked = emptySet() else leave() }

    Scaffold(
        topBar = {
            TopAppBar(
                { Text(if (picked.isEmpty()) "Pages" else "${picked.size} selected") },
                navigationIcon = { IconButton({ if (picked.isNotEmpty()) picked = emptySet() else leave() }) { Icon(Icons.Outlined.Close, "Close") } },
                actions = {
                    TextButton({ picked = if (picked.size == tiles.size) emptySet() else tiles.map { it.key }.toSet() }) { Text(if (picked.size == tiles.size) "None" else "All") }
                    Button({ apply() }, enabled = changed, modifier = Modifier.padding(end = 8.dp)) { Text("Apply") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 6.dp) {
                Row(Modifier.navigationBarsPadding().fillMaxWidth().height(72.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                    val some = picked.isNotEmpty()
                    Action(Icons.AutoMirrored.Outlined.RotateRight, "Turn", some) { tiles = tiles.map { if (it.key in picked) it.copy(plan = it.plan.copy(turn = (it.plan.turn + 90) % 360)) else it } }
                    Action(Icons.Outlined.Delete, "Delete", some && picked.size < tiles.size) { tiles = tiles.filter { it.key !in picked }; picked = emptySet() }
                    Action(Icons.Outlined.FileOpen, "Extract", some && !changed) { vm.extract(tiles.filter { it.key in picked }.map { it.plan.source }, onOpen) }
                    Action(Icons.Outlined.NoteAdd, "Blank", true) {
                        val at = tiles.indexOfLast { it.key in picked }.let { if (it < 0) tiles.size else it + 1 }
                        tiles = tiles.toMutableList().apply { add(at, Tile(nextKey, PagePlan(PagePlan.BLANK))) }; nextKey++
                    }
                    Action(Icons.Outlined.PostAdd, "Add PDF", !changed) { adder.launch(arrayOf("application/pdf")) }
                }
            }
        },
    ) { pad ->
        LazyVerticalGrid(
            GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), grid, PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, pad.calculateBottomPadding() + 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(tiles, key = { _, t -> t.key }) { i, t ->
                ReorderableItem(order, t.key) { dragging ->
                    val on = t.key in picked
                    val src = t.plan.source
                    LaunchedEffect(src) {
                        if (src >= 0 && src !in thumbs) withContext(Dispatchers.IO) { runCatching { reader.renderPage(src, 260).asImageBitmap() }.getOrNull() }?.let { thumbs[src] = it }
                    }
                    Column(
                        Modifier.longPressDraggableHandle().clip(MaterialTheme.shapes.small)
                            .background(if (on) MaterialTheme.colorScheme.primaryContainer else if (dragging) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
                            .clickable { picked = if (on) picked - t.key else picked + t.key }.padding(6.dp)
                            .semantics(mergeDescendants = true) { contentDescription = "Page ${i + 1}. Hold and drag to move"; selected = on },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(.75f), Alignment.Center) {
                            val img = thumbs[src]
                            if (img != null) Image(img, null, Modifier.fillMaxSize().rotate(t.plan.turn.toFloat()), contentScale = ContentScale.Fit)
                            else Box(Modifier.fillMaxHeight().aspectRatio(.707f).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outlineVariant))
                            if (on) Icon(Icons.Outlined.Check, null, Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp).background(MaterialTheme.colorScheme.primary, CircleShape).padding(3.dp), tint = MaterialTheme.colorScheme.onPrimary)
                        }
                        Text("${i + 1}", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
    if (asking) AlertDialog(
        { asking = false }, title = { Text("Apply your page changes?") },
        confirmButton = { TextButton({ asking = false; apply() }) { Text("Apply") } },
        dismissButton = { TextButton({ asking = false; onClose() }) { Text("Discard", color = MaterialTheme.colorScheme.error) } },
    )
}

@Composable
private fun Action(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .38f)
    Column(Modifier.clip(MaterialTheme.shapes.medium).clickable(enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = c); Spacer(Modifier.height(3.dp)); Text(label, style = MaterialTheme.typography.labelMedium, color = c)
    }
}
