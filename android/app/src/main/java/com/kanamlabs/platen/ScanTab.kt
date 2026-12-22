package com.kanamlabs.platen

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.FindInPage
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kanamlabs.platen.core.ColorMode
import com.kanamlabs.platen.core.ExportOpts
import com.kanamlabs.platen.core.Draft
import com.kanamlabs.platen.core.Fill
import com.kanamlabs.platen.core.Output
import com.kanamlabs.platen.core.Page
import com.kanamlabs.platen.core.PassportLayout
import com.kanamlabs.platen.core.PassportPart
import com.kanamlabs.platen.core.SheetFormat
import com.kanamlabs.platen.core.SizeId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@Composable
fun ScanActions(model: AppModel, state: AppState) {
    val s = state.session ?: return
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var reviewing by remember { mutableStateOf(false) }
    var ending by remember { mutableStateOf(false) }
    IconButton(onClick = model::undo, enabled = s.canUndo && state.busy == null, shapes = IconButtonDefaults.shapes()) {
        Icon(painterResource(R.drawable.ic_undo), contentDescription = "Undo")
    }
    IconButton(onClick = model::redo, enabled = s.canRedo && state.busy == null, shapes = IconButtonDefaults.shapes()) {
        Icon(painterResource(R.drawable.ic_redo), contentDescription = "Redo")
    }
    Box {
        IconButton(onClick = { menu = true }, shapes = IconButtonDefaults.shapes()) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
        DropdownMenu(menu, { menu = false }) {
            if (s.pages.isNotEmpty()) DropdownMenuItem({ Text("Select pages") }, { menu = false; model.select(emptySet()) }, leadingIcon = { Icon(Icons.Outlined.CheckCircle, null) })
            DropdownMenuItem({ Text("ID card…") }, { menu = false; model.layOut(SheetRequest(SheetFormat.CARD)) }, enabled = state.busy == null, leadingIcon = { Icon(Icons.Outlined.Badge, null) })
            if (s.pages.isNotEmpty()) DropdownMenuItem({ Text("Review blanks and duplicates") }, { menu = false; reviewing = true }, leadingIcon = { Icon(Icons.Outlined.FindInPage, null) })
            DropdownMenuItem({ Text("Rename") }, { menu = false; renaming = true }, leadingIcon = { Icon(Icons.Outlined.Edit, null) })
            DropdownMenuItem({ Text(if (s.temporary) "End temporary scan" else "Close scan") }, { menu = false; if (!s.temporary) model.closeScan() else if (model.readyToPrint()) ending = true }, enabled = !s.temporary || state.busy == null, leadingIcon = { Icon(Icons.Outlined.Close, null) })
        }
    }
    if (ending) AlertDialog(
        onDismissRequest = { ending = false },
        title = { Text("End temporary scan?") },
        text = { Text("This removes all working pages, previews and undo history for this scan. Exported files are kept.") },
        confirmButton = { TextButton(onClick = { ending = false; model.closeScan() }) { Text("End scan", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { ending = false }) { Text("Cancel") } },
    )
    if (reviewing) ReviewScreen(model, s.pages, onDismiss = { reviewing = false })
    if (renaming) NameDialog("Rename scan", s.name, onDismiss = { renaming = false }) { model.rename(it); renaming = false }
}

@Composable
fun ScanTab(model: AppModel, state: AppState, padding: PaddingValues) {
    if (state.session == null) StartPane(model, state, padding) else SessionPane(model, state, padding)
}

@Composable
private fun StartPane(model: AppModel, state: AppState, padding: PaddingValues) {
    var name by rememberSaveable { mutableStateOf("") }
    var temporary by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var picked by remember { mutableStateOf<Set<String>?>(null) }
    var deleting by remember { mutableStateOf<List<String>>(emptyList()) }
    val prompt: @Composable () -> Unit = {
        SheetGlyph(Glyph.Empty, active = false, width = 88.dp, modifier = Modifier.padding(top = 8.dp))
        Text("Put a page on the glass", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    }
    val start: @Composable () -> Unit = {
        OutlinedTextField(name, { name = it }, label = { Text("Name this scan (optional)") }, singleLine = true, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth())
        Toggle("Temporary scan", temporary) { temporary = it }
        if (temporary) Text("Closing this scan or the app removes its working files. Exports are kept.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(
            onClick = { model.newScan(name.ifBlank { null }, temporary); name = ""; temporary = false },
            shapes = ButtonDefaults.shapes(),
            contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MediumContainerHeight),
            modifier = Modifier.fillMaxWidth().heightIn(ButtonDefaults.MediumContainerHeight),
        ) {
            Icon(painterResource(R.drawable.ic_scan), contentDescription = null, Modifier.size(ButtonDefaults.iconSizeFor(ButtonDefaults.MediumContainerHeight)))
            Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(ButtonDefaults.MediumContainerHeight)))
            Text("Start a scan", style = ButtonDefaults.textStyleFor(ButtonDefaults.MediumContainerHeight))
        }
    }
    val drafts: LazyListScope.() -> Unit = {
        if (state.drafts.isNotEmpty()) {
            item { Text("Pick up where you left off", style = MaterialTheme.typography.titleMedium, modifier = Modifier.readable().padding(start = 4.dp, top = 8.dp).semantics { heading() }) }
            val shown = state.drafts.filter { it.name.contains(query.trim(), ignoreCase = true) }
            item {
                Column(Modifier.readable(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.drafts.size > 4 || query.isNotEmpty()) {
                        OutlinedTextField(query, { query = it; if (picked != null) picked = emptySet() }, label = { Text("Search drafts") }, singleLine = true, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth())
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val on = picked
                        if (on == null) TextButton(onClick = { picked = emptySet() }, shapes = ButtonDefaults.shapes()) { Text("Select") }
                        else {
                            TextButton(onClick = { picked = if (on.size == shown.size) emptySet() else shown.map { it.name }.toSet() }, shapes = ButtonDefaults.shapes()) { Text(if (on.size == shown.size) "None" else "All") }
                            TextButton(onClick = { deleting = shown.map { it.name }.filter { it in on } }, enabled = on.isNotEmpty(), shapes = ButtonDefaults.shapes()) { Text("Delete ${on.size}") }
                            TextButton(onClick = { picked = null }, shapes = ButtonDefaults.shapes()) { Text("Done") }
                        }
                    }
                    if (shown.isEmpty()) Text("No matching drafts.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(shown, key = { it.name }) { d ->
                DraftRow(
                    d, picked?.contains(d.name),
                    onOpen = { picked?.let { p -> picked = if (d.name in p) p - d.name else p + d.name } ?: model.newScan(d.name) },
                    onDelete = { deleting = listOf(d.name) }, Modifier.readable(),
                )
            }
        }
    }
    if (deleting.isNotEmpty()) AlertDialog(
        onDismissRequest = { deleting = emptyList() },
        title = { Text(if (deleting.size == 1) "Delete this draft?" else "Delete ${deleting.size} drafts?") },
        text = { Text("${if (deleting.size == 1) "${deleting[0]}: " else ""}Working scans will be permanently deleted. Exported files will be kept.") },
        confirmButton = { TextButton(onClick = { model.deleteDrafts(deleting); deleting = emptyList(); picked = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { deleting = emptyList() }) { Text("Cancel") } },
    )
    if (isTabletop()) {
        TabletopSplit(
            Modifier.fillMaxSize().padding(padding),
            top = {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) { prompt() }
            },
            bottom = {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    item { Column(Modifier.readable(), verticalArrangement = Arrangement.spacedBy(12.dp)) { start() } }
                    drafts()
                }
            },
        )
        return
    }
    LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        item {
            GlassBed(Modifier.readable().padding(bottom = 8.dp)) {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    prompt()
                    start()
                }
            }
        }
        drafts()
    }
}

@Composable
private fun DraftRow(draft: Draft, picked: Boolean?, onOpen: () -> Unit, onDelete: () -> Unit, modifier: Modifier = Modifier) {
    val (name, pages, modified, cover) = draft
    Surface(
        onClick = onOpen, modifier = modifier.semantics { if (picked != null) selected = picked }, shape = MaterialTheme.shapes.large,
        border = if (picked == true) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null, color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(52.dp, 70.dp), contentAlignment = Alignment.Center) {
                if (cover != null) Paper(Modifier.fillMaxSize()) { FileImage(cover, 160, null, Modifier.fillMaxSize()) }
                else SheetGlyph(Glyph.Empty, active = false, width = 52.dp)
            }
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(
                    "${plural(pages.toInt(), "page")}, ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(modified.toLong() * 1000))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (picked == null) IconButton(onClick = onDelete, shapes = IconButtonDefaults.shapes()) {
                Icon(Icons.Default.Delete, contentDescription = "Delete draft $name", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SessionPane(model: AppModel, state: AppState, padding: PaddingValues) {
    val session = state.session ?: return
    val click = rememberClick()
    var viewing by remember { mutableStateOf<Int?>(null) }
    var tools by remember { mutableStateOf<Int?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) model.importFiles(uris) }

    val pages: @Composable ColumnScope.() -> Unit = {
        SettingsChips(state, onClick = { showSettings = true })
        GlassBed(Modifier.weight(1f).fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
            if (session.pages.isEmpty()) {
                Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SheetGlyph(Glyph.Empty, active = false, width = 72.dp)
                    Text("Put a page face down on the glass, then tap Scan. PDFs and images from the phone can go in too.", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                val grid = rememberLazyGridState()
                var dragFrom by remember { mutableStateOf<Int?>(null) }
                var dragTo by remember { mutableStateOf<Int?>(null) }
                var dragOffset by remember { mutableStateOf(Offset.Zero) }
                val tick = rememberTick()
                fun target(from: Int): Int? {
                    val items = grid.layoutInfo.visibleItemsInfo
                    val start = items.firstOrNull { it.index == from } ?: return null
                    val point = Offset(start.offset.x + start.size.width / 2f, start.offset.y + start.size.height / 2f) + dragOffset
                    return items.firstOrNull { point.x >= it.offset.x && point.x <= it.offset.x + it.size.width && point.y >= it.offset.y && point.y <= it.offset.y + it.size.height }?.index
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(if (isWide()) 200.dp else 140.dp),
                    state = grid,
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = if (isTabletop()) 20.dp else 120.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    itemsIndexed(session.pages, key = { _, p -> p.file }) { i, p ->
                        val lifted = dragFrom == i
                        PageSheet(
                            i, p, fresh = p.file == state.fresh, dropHere = dragTo == i && dragFrom != i,
                            picked = state.selection?.contains(p.file),
                            onOpen = { if (state.selection != null) { click(); model.toggle(p.file) } else viewing = i }, onTools = { click(); tools = i },
                            onMove = { to -> if (to in session.pages.indices) { model.movePage(i, to); click() } },
                            last = session.pages.lastIndex,
                            modifier = (if (lifted) Modifier.zIndex(1f) else Modifier.animateItem())
                                .graphicsLayer {
                                    if (lifted) {
                                        translationX = dragOffset.x
                                        translationY = dragOffset.y
                                        scaleX = 1.06f
                                        scaleY = 1.06f
                                    }
                                }
                                .pointerInput(p.file) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { dragFrom = i; dragTo = i; dragOffset = Offset.Zero; tick() },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            dragOffset += amount
                                            val t = dragFrom?.let(::target)
                                            if (t != null && t != dragTo) { dragTo = t; tick() }
                                        },
                                        onDragEnd = {
                                            val from = dragFrom
                                            val to = dragTo
                                            if (from != null && to != null && from != to) { model.movePage(from, to); click() }
                                            dragFrom = null; dragTo = null; dragOffset = Offset.Zero
                                        },
                                        onDragCancel = { dragFrom = null; dragTo = null; dragOffset = Offset.Zero },
                                    )
                                },
                        )
                    }
                }
            }
        }
    }
    val controls: @Composable ColumnScope.() -> Unit = {
        AnimatedVisibility(state.busy != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            BusyPill("${state.busy ?: ""}…", Modifier.padding(horizontal = 16.dp)) {
                if (state.busy?.startsWith("Scanning") == true) {
                    TextButton(onClick = { model.cancelScan() }, shapes = ButtonDefaults.shapes()) { Text("Cancel", color = MaterialTheme.colorScheme.inverseOnSurface) }
                }
            }
        }
        AnimatedVisibility(state.top != null && state.busy == null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Top half done", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text("Turn the page around so the bottom is on the glass, bottom edge against the far edge. Leave a few centimetres of overlap.", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = model::scanBottom, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) { Text("Scan bottom half") }
                        TextButton(onClick = model::cancelLong, shapes = ButtonDefaults.shapes()) { Text("Cancel") }
                    }
                }
            }
        }
        val passport = state.passport
        AnimatedVisibility(passport != null && state.busy == null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            if (passport != null) PassportCard(passport, model)
        }
        val idle = state.busy == null && state.top == null && state.passport == null
        if (state.selection != null && state.busy == null) SelectionBar(model, state, onPrint = { model.print(it) }, onExport = { model.exporting(ExportRequest(it)) })
        else HorizontalFloatingToolbar(
            expanded = true,
            floatingActionButton = {
                FloatingToolbarDefaults.VibrantFloatingActionButton(
                    onClick = { if (idle && state.device != null) model.scan() },
                    modifier = Modifier.semantics { if (!idle || state.device == null) disabled() },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(painterResource(R.drawable.ic_scan), contentDescription = "Scan a page")
                }
            },
            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(toolbarContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            ToolbarButton(R.drawable.ic_tune, "Scan settings") { showSettings = true }
            ToolbarButton(R.drawable.ic_long_page, "Scan a long page", enabled = idle && state.device != null) { model.scanTop() }
            ToolbarButton(R.drawable.ic_passport, "Scan a passport", enabled = idle && state.device != null) { model.startPassport() }
            ToolbarButton(R.drawable.ic_add_file, "Add a PDF or image", enabled = idle) { pick.launch(arrayOf("application/pdf", "image/jpeg", "image/png")) }
            ToolbarButton(R.drawable.ic_export, "Export", enabled = session.pages.isNotEmpty()) { model.exporting(ExportRequest("")) }
            ToolbarButton(R.drawable.ic_print, "Print", enabled = session.pages.isNotEmpty() && idle) { model.print("") }
        }
    }
    if (isTabletop()) {
        TabletopSplit(
            Modifier.fillMaxSize().padding(padding),
            top = { Column(Modifier.fillMaxSize(), content = pages) },
            bottom = { Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp), content = controls) },
        )
    } else {
        Box(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.fillMaxSize(), content = pages)
            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp), content = controls)
        }
    }

    viewing?.takeIf { it < session.pages.size }?.let { i -> PageViewer(session.pages.map { it.path }, i, onClose = { viewing = null }) }
    tools?.takeIf { it < session.pages.size }?.let { i ->
        PageTools(model, session.pages[i], i, session.pages.size, onView = { tools = null; viewing = i }, onDismiss = { tools = null })
    }
    if (showSettings) ScanSettingsSheet(model, state, onDismiss = { showSettings = false })
    state.exporting?.let { ExportSheet(model, it, onDismiss = { model.exporting(null) }) }
}

@Composable
private fun ToolbarButton(icon: Int, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, shapes = IconButtonDefaults.shapes()) { Icon(painterResource(icon), contentDescription = description) }
}

@Composable
private fun SettingsChips(state: AppState, onClick: () -> Unit) {
    val s = state.settings
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.workflow.output != Output.EDIT) AssistChip(onClick = onClick, label = { Text(outputLabel(state.workflow.output)) })
        if (state.workflow.clean && state.workflow.output != Output.ID_CARD) AssistChip(onClick = onClick, label = { Text("Auto clean") })
        AssistChip(onClick = onClick, label = { Text("${s.dpi} dpi") })
        AssistChip(onClick = onClick, label = { Text(modeLabel(s.mode)) })
        AssistChip(onClick = onClick, label = { Text(sizeName(state, s.size)) })
        if (s.fill != Fill.OFF) AssistChip(onClick = onClick, label = { Text(if (s.fill == Fill.WHITE) "Fill edges white" else "Fill edges paper colour") })
    }
}

@Composable
private fun PageSheet(index: Int, p: Page, fresh: Boolean, dropHere: Boolean, picked: Boolean?, onOpen: () -> Unit, onTools: () -> Unit, onMove: (Int) -> Unit, last: Int, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            onClick = onOpen,
            modifier = Modifier.semantics {
                if (picked != null) selected = picked
                customActions = listOfNotNull(
                    CustomAccessibilityAction("Move earlier") { onMove(index - 1); true }.takeIf { index > 0 },
                    CustomAccessibilityAction("Move later") { onMove(index + 1); true }.takeIf { index < last },
                )
            },
            color = androidx.compose.ui.graphics.Color.Transparent,
            border = if (dropHere || picked == true) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null,
            shape = RoundedCornerShape(6.dp),
        ) {
            Paper(Modifier.fillMaxWidth().aspectRatio(p.w.toFloat() / p.h.toFloat()), fresh = fresh) {
                FileImage(p.path, 420, "Page ${index + 1}", Modifier.fillMaxSize())
                if (picked != null) Icon(
                    if (picked) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked, null,
                    Modifier.padding(8.dp), tint = if (picked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${index + 1}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 2.dp))
            Text(
                if (p.secs >= 0.5f) "  ${p.dpi} dpi, ${dur(p.secs)}" else "  ${p.dpi} dpi",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            IconButton(onClick = onTools, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.MoreVert, contentDescription = "Edit page ${index + 1}", Modifier.size(20.dp))
            }
        }
    }
}

private fun outputLabel(o: Output) = when (o) {
    Output.EDIT -> "Add to draft"
    Output.PRINT -> "Open page in Print"
    Output.PDF500 -> "PDF under 500 KB"
    Output.RECEIPT -> "Long receipt"
    Output.ID_CARD -> "ID card copy"
}

fun modeLabel(m: ColorMode) = when (m) {
    ColorMode.COLOR -> "Colour"
    ColorMode.GRAY -> "Gray"
    ColorMode.BLACK_WHITE -> "Black and white"
}

fun sizeName(state: AppState, id: SizeId) = state.caps?.sizes?.firstOrNull { it.id == id }?.name ?: id.name.lowercase().replaceFirstChar { it.uppercase() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScanSettingsSheet(model: AppModel, state: AppState, onDismiss: () -> Unit) {
    val s = state.settings
    val tick = rememberTick()
    var saving by remember { mutableStateOf(false) }
    val resolutions = state.caps?.resolutions?.takeIf { it.isNotEmpty() } ?: listOf(150u, 300u, 600u)
    val modes = state.caps?.modes?.takeIf { it.isNotEmpty() } ?: ColorMode.entries
    Sheet(onDismiss) {
        run {
            Text("Scan settings", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            Labeled("Presets") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    state.presets.forEach { p ->
                        val on = p.settings == s && p.workflow == state.workflow
                        if (p.builtin) {
                            FilterChip(selected = on, onClick = { tick(); model.usePreset(p) }, label = { Text(p.name) })
                        } else {
                            InputChip(selected = on, onClick = { tick(); model.usePreset(p) }, label = { Text(p.name) })
                        }
                    }
                    AssistChip(onClick = { saving = true }, label = { Text("Save these settings…") })
                }
                val own = state.presets.filter { !it.builtin }
                if (own.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        own.forEach { p -> TextButton(onClick = { model.deletePreset(p.name) }, shapes = ButtonDefaults.shapes()) { Text("Delete ${p.name}") } }
                    }
                }
            }
            Labeled("After scanning") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Output.entries.forEach { o -> FilterChip(selected = state.workflow.output == o, onClick = { tick(); model.setWorkflow(state.workflow.copy(output = o)) }, label = { Text(outputLabel(o)) }) }
                }
                if (state.workflow.output == Output.ID_CARD) Text("Scans both sides in colour at 300 dpi. Review the A4 sheet before printing.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else Toggle("Auto clean new scans", state.workflow.clean) { model.setWorkflow(state.workflow.copy(clean = it)) }
            }
            Labeled("Resolution") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    resolutions.forEach { r -> FilterChip(selected = s.dpi == r, onClick = { tick(); model.setSettings(s.copy(dpi = r)) }, label = { Text("$r dpi") }) }
                }
                if (s.dpi >= 1200u) Text("A full page at 1200 dpi takes over two minutes.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Labeled("Colour") { Choice(modes.map { it to modeLabel(it) }, s.mode, { model.setSettings(s.copy(mode = it)) }) }
            Labeled("Original size") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (state.caps?.sizes?.map { it.id to it.name } ?: listOf(SizeId.A4 to "A4", SizeId.LETTER to "Letter", SizeId.A5 to "A5", SizeId.A6 to "A6")).forEach { (id, name) ->
                        FilterChip(selected = s.size == id, onClick = { tick(); model.setSettings(s.copy(size = id)) }, label = { Text(name) })
                    }
                }
            }
            Labeled("Torn edges and punch holes") {
                Choice(listOf(Fill.OFF to "Leave", Fill.WHITE to "White", Fill.PAPER to "Paper colour"), s.fill, { model.setSettings(s.copy(fill = it)) })
            }
        }
    }
    if (saving) NameDialog("Save preset", "", onDismiss = { saving = false }) { model.savePreset(it); saving = false }
}

@Composable
private fun ExportSheet(model: AppModel, request: ExportRequest, onDismiss: () -> Unit) {
    val saved = remember { if (request.compact) ExportOpts(false, true, false, false, false, 0.5f) else model.platen.exportOpts() }
    var opts by remember { mutableStateOf(saved) }
    var limit by remember { mutableStateOf(saved.maxMb?.toString() ?: "") }
    var pages by remember { mutableStateOf(request.pages) }
    val partial = pages.isNotBlank()
    var sizes by remember { mutableStateOf<List<ULong>>(emptyList()) }
    LaunchedEffect(opts, pages) {
        sizes = emptyList()
        if (!opts.color && !opts.share && !opts.print) return@LaunchedEffect
        delay(450)
        sizes = withContext(Dispatchers.IO) { runCatching { model.platen.estimateExport(opts, pages) }.getOrDefault(emptyList()) }
    }
    val detail = { text: String, slot: Int ->
        val bytes = sizes.getOrElse(slot) { 0u }.toLong()
        val over = limit.toFloatOrNull()?.let { bytes > it * 1_000_000 } == true
        if (bytes == 0L) text else "$text. About ${size(bytes)}${if (over) " before shrinking" else ""}"
    }
    Sheet(onDismiss) {
        run {
            Text("Export", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            Text("Saves to ${model.saveFolder.label}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Section {
                Check("Colour PDF", detail("Full quality, as scanned", 0), opts.color) { opts = opts.copy(color = it) }
                Check("Share-size PDF", detail("Smaller, for email and messages", 1), opts.share) { opts = opts.copy(share = it) }
                Check("Print-ready PDF", detail("Clean black on white", 2), opts.print) { opts = opts.copy(print = it) }
                Check("Images", "One JPEG or PNG per page", opts.images) { opts = opts.copy(images = it) }
            }
            OutlinedTextField(
                pages, { pages = it.filter { c -> c.isDigit() || c == '-' || c == ',' || c == ' ' } },
                label = { Text("Pages") },
                placeholder = { Text("All, or e.g. 1-3, 7") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                limit, { limit = it.filter { c -> c.isDigit() || c == '.' } },
                label = { Text("Keep each PDF under this many MB") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            Toggle("Close the scan afterwards", opts.cleanup && !partial, enabled = !partial) { opts = opts.copy(cleanup = it) }
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = {
                    model.export(ExportOpts(opts.color, opts.share, opts.print, opts.images, opts.cleanup && !partial, limit.toFloatOrNull()), pages, remember = !request.compact)
                    onDismiss()
                },
                enabled = opts.color || opts.share || opts.print || opts.images,
                shapes = ButtonDefaults.shapes(),
                contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MediumContainerHeight),
                modifier = Modifier.fillMaxWidth().heightIn(ButtonDefaults.MediumContainerHeight),
            ) { Text("Export", style = ButtonDefaults.textStyleFor(ButtonDefaults.MediumContainerHeight)) }
        }
    }
}

@Composable
fun Check(label: String, detail: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    val tick = rememberTick()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).toggleable(checked, role = Role.Checkbox) { tick(); onChange(it) }.padding(vertical = 4.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Checkbox(checked, null)
    }
}

@Composable
fun Toggle(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val tick = rememberTick()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).toggleable(checked, enabled = enabled, role = Role.Switch) { tick(); onChange(it) }.padding(vertical = 4.dp),
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        Switch(checked, null, enabled = enabled)
    }
}

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                name, { name = it },
                label = { Text("Name") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (name.text.isNotBlank()) onDone(name.text.trim()) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { onDone(name.text.trim()) }, enabled = name.text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PassportCard(passport: Passport, model: AppModel) {
    val parts = PassportPart.entries
    val part = parts[minOf(passport.scans.size, 2)]
    val name = passportName(part).lowercase()
    val text = when {
        part == PassportPart.COVER -> "Close the passport and put the front cover face down in the corner of the glass marked with the arrow."
        passport.layout == PassportLayout.ONE_PAGE -> "Open the passport at the $name and put that page face down in the corner of the glass. The facing page can lie past it."
        else -> "Open the passport at the $name and put it face down in the corner of the glass, both pages flat."
    }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Passport · ${minOf(passport.scans.size + 1, 3)} of 3", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            val layouts = listOf(PassportLayout.ONE_PAGE to "One page", PassportLayout.TWO_PAGES to "Two pages", PassportLayout.SHRUNK to "Smaller")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                layouts.forEachIndexed { i, (layout, label) ->
                    SegmentedButton(
                        selected = passport.layout == layout,
                        onClick = { model.passportLayout(layout) },
                        enabled = passport.scans.isEmpty() || passport.layout == layout,
                        shape = SegmentedButtonDefaults.itemShape(i, layouts.size),
                    ) { Text(label) }
                }
            }
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { model.passportScan() }, shapes = ButtonDefaults.shapes(), modifier = Modifier.weight(1f)) { Text("Scan $name") }
                if (passport.scans.isNotEmpty()) TextButton(onClick = { model.passportScan(redo = true) }, shapes = ButtonDefaults.shapes()) { Text("Rescan") }
                TextButton(onClick = model::cancelPassport, shapes = ButtonDefaults.shapes()) { Text("Cancel") }
            }
        }
    }
}
