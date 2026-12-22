package com.kanamlabs.platen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateLeft
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kanamlabs.platen.core.Edit
import com.kanamlabs.platen.core.Page
import com.kanamlabs.platen.core.PageAction
import com.kanamlabs.platen.core.Point
import com.kanamlabs.platen.core.SheetFormat

@Composable
fun SelectionBar(model: AppModel, state: AppState, onPrint: (String) -> Unit, onExport: (String) -> Unit) {
    val pages = state.session?.pages.orEmpty()
    val chosen = state.chosen
    val ready = chosen.isNotEmpty() && state.busy == null
    var menu by remember { mutableStateOf(false) }
    var splitting by remember { mutableStateOf(false) }
    val apply = { edit: Edit -> menu = false; model.change(PageAction.Apply(edit)) }
    Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.padding(horizontal = 12.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (chosen.isEmpty()) "Tap pages to select" else "${chosen.size} selected", Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { model.select(if (chosen.size == pages.size) emptySet() else pages.map { it.file }.toSet()) }, shapes = ButtonDefaults.shapes()) {
                    Text(if (chosen.size == pages.size) "None" else "All")
                }
                TextButton(onClick = { model.select(null) }, shapes = ButtonDefaults.shapes()) { Text("Done") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Tool(rememberVectorPainter(Icons.AutoMirrored.Outlined.RotateLeft), "Rotate left", ready) { apply(Edit.RotateLeft) }
                Tool(rememberVectorPainter(Icons.AutoMirrored.Outlined.RotateRight), "Rotate right", ready) { apply(Edit.RotateRight) }
                Tool(rememberVectorPainter(Icons.Outlined.AutoAwesome), "Auto clean", ready) { apply(Edit.Cleanup) }
                Tool(painterResource(R.drawable.ic_print), "Print selected", ready) { onPrint(state.chosenRange) }
                Tool(painterResource(R.drawable.ic_export), "Export selected", ready) { onExport(state.chosenRange) }
                Box {
                    Tool(rememberVectorPainter(Icons.Default.MoreVert), "More for the selected pages", ready) { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Straighten") }, { apply(Edit.Straighten) })
                        DropdownMenuItem({ Text("Split…") }, { menu = false; splitting = true })
                        DropdownMenuItem({ Text("Fill torn edges") }, { menu = false; model.change(PageAction.Fill) })
                        DropdownMenuItem({ Text("Remove specks") }, { apply(Edit.Despeckle(300u)) })
                        if (chosen.size == 2) DropdownMenuItem({ Text("ID card…") }, { menu = false; model.layOut(SheetFormat.CARD) })
                        if (chosen.size == 1) DropdownMenuItem({ Text("Photo sheet…") }, { menu = false; model.layOut(SheetFormat.PHOTO) })
                        if (chosen.size <= 16) DropdownMenuItem({ Text("Combine on A4…") }, { menu = false; model.layOut(SheetFormat.PAGES) })
                        DropdownMenuItem({ Text("Gray") }, { apply(Edit.Gray) })
                        DropdownMenuItem({ Text("Black and white") }, { apply(Edit.BlackWhite) })
                        if (chosen.any { pages[it].color != null }) DropdownMenuItem({ Text("Back to colour") }, { apply(Edit.Colour) })
                    }
                }
                Tool(rememberVectorPainter(Icons.Outlined.Delete), "Delete selected", ready) { model.change(PageAction.Delete) }
            }
        }
    }
    if (splitting && chosen.isNotEmpty()) SplitDialog(model, pages[chosen.first()], chosen, onDismiss = { splitting = false }, onDone = { splitting = false })
}

@Composable
private fun Tool(icon: Painter, description: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, shapes = IconButtonDefaults.shapes()) { Icon(icon, contentDescription = description) }
}

@Composable
fun SplitDialog(model: AppModel, page: Page, indices: List<Int>, onDismiss: () -> Unit, onDone: () -> Unit) {
    var vertical by remember { mutableStateOf(true) }
    var cut by remember { mutableFloatStateOf(0.5f) }
    val accent = MaterialTheme.colorScheme.primary
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (indices.size == 1) "Split page ${indices[0] + 1}" else "Split ${indices.size} pages") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Choice(listOf(true to "Left and right", false to "Top and bottom"), vertical, { vertical = it })
                Box(Modifier.weight(1f, fill = false).aspectRatio(page.w.toFloat() / page.h.toFloat()).align(Alignment.CenterHorizontally)) {
                    FileImage(page.path, 900, null, Modifier.fillMaxSize())
                    Canvas(Modifier.fillMaxSize()) {
                        if (vertical) drawLine(accent, Offset(size.width * cut, 0f), Offset(size.width * cut, size.height), 3.dp.toPx())
                        else drawLine(accent, Offset(0f, size.height * cut), Offset(size.width, size.height * cut), 3.dp.toPx())
                    }
                }
                Text("Split at ${Math.round(cut * 100)}%")
                Slider(cut, { cut = it }, valueRange = 0.05f..0.95f, modifier = Modifier.semantics { contentDescription = "Split position" })
            }
        },
        confirmButton = { TextButton(onClick = { model.change(PageAction.Split(vertical, cut), indices); onDone() }) { Text("Split") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private val WholePage = listOf(Offset(0f, 0f), Offset(1f, 0f), Offset(1f, 1f), Offset(0f, 1f))
private val CornerNames = listOf("top left", "top right", "bottom right", "bottom left")

@Composable
fun PerspectiveDialog(model: AppModel, page: Page, index: Int, onDismiss: () -> Unit, onDone: () -> Unit) {
    var corners by remember { mutableStateOf(WholePage) }
    var grabbed by remember { mutableIntStateOf(0) }
    val accent = MaterialTheme.colorScheme.primary
    fun move(i: Int, by: Offset) {
        corners = corners.mapIndexed { n, c -> if (n == i) Offset((c.x + by.x).coerceIn(0f, 1f), (c.y + by.y).coerceIn(0f, 1f)) else c }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Correct perspective") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Drag each handle to a corner of the document.")
                Box(Modifier.weight(1f, fill = false).aspectRatio(page.w.toFloat() / page.h.toFloat()).align(Alignment.CenterHorizontally)) {
                    FileImage(page.path, 1200, null, Modifier.fillMaxSize())
                    Canvas(
                        Modifier.fillMaxSize().semantics {
                            contentDescription = "Document corners"
                            customActions = CornerNames.flatMapIndexed { i, name ->
                                listOf("left" to Offset(-0.02f, 0f), "right" to Offset(0.02f, 0f), "up" to Offset(0f, -0.02f), "down" to Offset(0f, 0.02f))
                                    .map { (way, by) -> CustomAccessibilityAction("Move $name $way") { move(i, by); true } }
                            }
                        }.pointerInput(Unit) {
                            detectDragGestures(onDragStart = { at ->
                                grabbed = corners.indices.minBy { (Offset(corners[it].x * size.width, corners[it].y * size.height) - at).getDistance() }
                            }) { change, drag ->
                                change.consume()
                                move(grabbed, Offset(drag.x / size.width, drag.y / size.height))
                            }
                        },
                    ) {
                        val at = corners.map { Offset(it.x * size.width, it.y * size.height) }
                        val outline = Path().apply { moveTo(at[0].x, at[0].y); at.drop(1).forEach { lineTo(it.x, it.y) }; close() }
                        drawPath(outline, accent.copy(alpha = 0.18f))
                        drawPath(outline, accent, style = Stroke(2.dp.toPx()))
                        at.forEach { drawCircle(accent, 11.dp.toPx(), it) }
                    }
                }
                TextButton(onClick = { corners = WholePage }, enabled = corners != WholePage, shapes = ButtonDefaults.shapes()) { Text("Reset") }
            }
        },
        confirmButton = {
            TextButton(enabled = corners != WholePage, onClick = {
                val (a, b, c, d) = corners.map { Point(it.x, it.y) }
                model.edit(index, Edit.Perspective(a, b, c, d))
                onDone()
            }) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
