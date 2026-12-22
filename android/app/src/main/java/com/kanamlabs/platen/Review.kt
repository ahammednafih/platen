package com.kanamlabs.platen

import androidx.core.view.WindowCompat
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kanamlabs.platen.core.Bounds
import com.kanamlabs.platen.core.Page
import com.kanamlabs.platen.core.PageAction
import com.kanamlabs.platen.core.PageFlag

@Composable
fun FullScreenTool(title: String, onDismiss: () -> Unit, actions: @Composable RowScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        val light = !isSystemInDarkTheme()
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { WindowCompat.getInsetsController(it, view).isAppearanceLightStatusBars = light }
        }
        Scaffold(topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, style = MaterialTheme.typography.titleLarge) },
                navigationIcon = { IconButton(onClick = onDismiss, shapes = IconButtonDefaults.shapes()) { Icon(Icons.Outlined.Close, contentDescription = "Cancel") } },
                actions = actions,
            )
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        }
    }
}

@Composable
fun ReviewScreen(model: AppModel, pages: List<Page>, onDismiss: () -> Unit) {
    var flags by remember { mutableStateOf<List<PageFlag>?>(null) }
    var picked by remember { mutableStateOf<Set<UInt>>(emptySet()) }
    LaunchedEffect(Unit) { model.work(null, { model.platen.reviewPages() }) { flags = it } }
    FullScreenTool("Review pages", onDismiss, actions = {
        if (!flags.isNullOrEmpty()) TextButton(
            onClick = { model.change(PageAction.Delete, picked.map { it.toInt() }.sorted()); onDismiss() },
            enabled = picked.isNotEmpty(), shapes = ButtonDefaults.shapes(),
        ) { Text("Remove ${picked.size}") }
    }) {
        val found = flags
        Text(
            when {
                found == null -> "Checking all pages…"
                found.isEmpty() -> "No likely blanks or duplicates found."
                else -> "Tap the pages you want to remove. You can undo the whole change."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyVerticalGrid(GridCells.Adaptive(140.dp), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            items(found.orEmpty().filter { it.index.toInt() < pages.size }, key = { it.index.toInt() }) { f ->
                val on = f.index in picked
                val p = pages[f.index.toInt()]
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        onClick = { picked = if (on) picked - f.index else picked + f.index },
                        shape = RoundedCornerShape(6.dp),
                        border = if (on) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null,
                        modifier = Modifier.semantics { selected = on },
                    ) { Paper(Modifier.fillMaxWidth().aspectRatio(p.w.toFloat() / p.h.toFloat())) { FileImage(p.path, 420, "Page ${f.index + 1u}", Modifier.fillMaxSize()) } }
                    Text("Page ${f.index + 1u}", style = MaterialTheme.typography.titleSmall)
                    Text(f.sameAs?.let { "Looks like page ${it + 1u}" } ?: "Possibly blank", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun ExtractScreen(model: AppModel, page: Page, index: Int, onDismiss: () -> Unit, onDone: () -> Unit) {
    var boxes by remember { mutableStateOf<List<FloatArray>?>(null) }
    var active by remember { mutableIntStateOf(0) }
    val accent = MaterialTheme.colorScheme.primary
    LaunchedEffect(page.path) {
        model.work(null, { model.platen.detectItems(page.path) }) { found -> boxes = found.map { floatArrayOf(it.x, it.y, it.x + it.w, it.y + it.h) } }
    }
    val found = boxes
    FullScreenTool("Extract items", onDismiss, actions = {
        TextButton(
            onClick = { model.change(PageAction.Extract(found.orEmpty().map { (l, t, r, b) -> Bounds(l, t, r - l, b - t) }), listOf(index)); onDone() },
            enabled = !found.isNullOrEmpty(), shapes = ButtonDefaults.shapes(),
        ) { Text("Extract ${found?.size ?: 0}") }
    }) {
        Text(
            when {
                found == null -> "Checking the scan…"
                found.isEmpty() -> "No clear edges found. Add a box for each item."
                else -> "Each box becomes its own page in place of this one. Undo restores the full scan."
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (found != null) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            found.indices.forEach { i -> FilterChip(selected = active == i, onClick = { active = i }, label = { Text("Item ${i + 1}") }) }
            AssistChip(onClick = { boxes = found + floatArrayOf(0.2f, 0.2f, 0.8f, 0.5f); active = found.size }, enabled = found.size < 32, label = { Text("Add box") })
            if (active in found.indices) AssistChip(onClick = { boxes = found.filterIndexed { i, _ -> i != active }; active = maxOf(0, active - 1) }, label = { Text("Remove item ${active + 1}") })
        }
        Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.aspectRatio(page.w.toFloat() / page.h.toFloat())) {
                FileImage(page.path, 1200, null, Modifier.fillMaxSize())
                if (found != null) {
                    Canvas(Modifier.fillMaxSize()) {
                        found.forEachIndexed { i, (l, t, r, b) ->
                            if (i == active) return@forEachIndexed
                            val (at, area) = Offset(l * size.width, t * size.height) to Size((r - l) * size.width, (b - t) * size.height)
                            drawRect(accent.copy(alpha = 0.3f), at, area)
                            drawRect(Color.White, at, area, style = Stroke(3.dp.toPx()))
                            drawRect(accent, at, area, style = Stroke(1.5.dp.toPx()))
                        }
                    }
                    if (active in found.indices) CropOverlay(found[active]) { r -> boxes = boxes?.mapIndexed { i, b -> if (i == active) r else b } }
                }
            }
        }
    }
}
