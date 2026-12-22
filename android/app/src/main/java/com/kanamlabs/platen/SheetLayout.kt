package com.kanamlabs.platen

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.kanamlabs.platen.core.Area
import com.kanamlabs.platen.core.Bounds
import com.kanamlabs.platen.core.Page
import com.kanamlabs.platen.core.PlatenException
import com.kanamlabs.platen.core.SheetFormat
import com.kanamlabs.platen.core.SheetItem
import com.kanamlabs.platen.core.SheetLayout
import com.kanamlabs.platen.core.SizeId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class SheetRequest(val format: SheetFormat, val pages: List<Page> = emptyList(), val at: Int? = null, val color: Boolean = true, val canAdd: Boolean = true) {
    val title get() = when (format) {
        SheetFormat.CARD -> "ID card"
        SheetFormat.PHOTO -> "Photo sheet"
        SheetFormat.PAGES -> "Combine pages"
    }
    val fileName get() = "${if (format == SheetFormat.PAGES) "Combined pages" else title} ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss"))}"
}

private data class Source(val item: SheetItem, val w: UInt, val h: UInt, val hint: String? = null)

private val WHOLE = Bounds(0f, 0f, 1f, 1f)

@Composable
fun SheetLayoutScreen(model: AppModel, state: AppState, request: SheetRequest, onPrint: (File) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val card = request.format == SheetFormat.CARD
    val photo = request.format == SheetFormat.PHOTO
    var sources by remember { mutableStateOf<List<Source>>(emptyList()) }
    var columns by remember { mutableIntStateOf(if (photo) 4 else 2) }
    var sets by remember { mutableIntStateOf(if (photo) 8 else 1) }
    var gap by remember { mutableIntStateOf(if (photo) 5 else 8) }
    var margin by remember { mutableIntStateOf(10) }
    var center by remember { mutableStateOf(true) }
    var marks by remember { mutableStateOf(photo) }
    var width by remember { mutableIntStateOf(35) }
    var height by remember { mutableIntStateOf(45) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var warning by remember { mutableStateOf<String?>(null) }
    var updating by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var cropping by remember { mutableStateOf<Int?>(null) }
    var menu by remember { mutableStateOf(false) }
    val ready = if (card) sources.size == 2 else sources.isNotEmpty() && sources.size == request.pages.size
    val layout = SheetLayout(request.format, sources.map { it.item }, columns.toUInt(), sets.toUInt(), gap.toFloat(), margin.toFloat(), center, marks, width.toFloat(), height.toFloat())
    val name = { i: Int -> if (card) (if (i == 0) "Front" else "Back") else "Page ${i + 1}" }
    val change = { i: Int, f: (Source) -> Source -> sources = sources.mapIndexed { k, s -> if (k == i) f(s) else s } }

    fun run(label: String, block: suspend () -> Unit) = scope.launch {
        busy = label
        error = null
        try {
            block()
        } catch (e: PlatenException) {
            if (e.message != "stopped") error = e.message
        } finally {
            busy = null
        }
    }

    suspend fun source(path: String, w: UInt, h: UInt, dpi: UInt): Source {
        if (!card) return Source(SheetItem(path, WHOLE, 0u, 0f), w, h)
        return withContext(Dispatchers.IO) { model.platen.cardSide(path, dpi) }.let { Source(it.item, it.w, it.h, it.hint) }
    }

    fun scan(i: Int) = run("Scanning ${name(i).lowercase()}") {
        val path = withContext(Dispatchers.IO) { model.platen.copyScan(Area.Size(SizeId.CARD), request.color) }
        val side = source(path, 0u, 0u, 300u)
        if (i < sources.size) change(i) { side } else sources = sources + side
    }

    fun pdf(then: (File) -> Unit) = run("Preparing sheet") {
        val path = withContext(Dispatchers.IO) { model.platen.sheetPdf(layout, request.fileName) }
        onDismiss()
        then(File(path))
    }

    LaunchedEffect(Unit) {
        if (request.pages.isNotEmpty()) run("Preparing pages") { sources = request.pages.map { source(it.path, it.w, it.h, it.dpi) } }
    }
    LaunchedEffect(layout) {
        if (!ready) return@LaunchedEffect
        updating = true
        delay(200)
        try {
            val jpeg = withContext(Dispatchers.IO) { model.platen.sheetPreview(layout) }
            preview = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
            warning = null
        } catch (e: PlatenException) {
            preview = null
            warning = e.message
        }
        updating = false
    }
    DisposableEffect(Unit) { onDispose { if (card) model.platen.copyReset() } }

    FullScreenTool(request.title, onDismiss = { if (busy == null) onDismiss() }, actions = {
        if (ready) Box {
            TextButton(onClick = { menu = true }, enabled = busy == null && !updating && preview != null, shapes = ButtonDefaults.shapes()) { Text("Use sheet") }
            DropdownMenu(menu, { menu = false }) {
                if (request.canAdd) DropdownMenuItem({ Text("Add to scan") }, {
                    menu = false
                    run("Preparing sheet") {
                        model.sheetAdded(withContext(Dispatchers.IO) { model.platen.addSheet(layout, request.at?.toUInt()) })
                        onDismiss()
                    }
                })
                DropdownMenuItem({ Text("Save PDF") }, { menu = false; pdf { model.saveFile(it, null) } })
                DropdownMenuItem({ Text("Open in Print") }, { menu = false; pdf(onPrint) })
            }
        }
    }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val label = busy
            val sheet = preview
            when {
                label != null -> BusyPill("$label…", Modifier.padding(vertical = 32.dp)) {
                    if (label.startsWith("Scanning")) TextButton(onClick = { scope.launch(Dispatchers.IO) { runCatching { model.platen.stopJob() } } }, shapes = ButtonDefaults.shapes()) {
                        Text("Stop", color = MaterialTheme.colorScheme.inverseOnSurface)
                    }
                }
                card && !ready -> GlassBed(Modifier.readable()) {
                    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        SheetGlyph(Glyph.IdCard, active = false, width = 72.dp)
                        Text(
                            "${if (sources.isEmpty()) "Place the card face down." else "Turn the card over."} Centre it in the 90 × 60 mm area at the marked corner of the glass, long edge across.",
                            textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        Button(onClick = { scan(sources.size) }, enabled = state.device != null, shapes = ButtonDefaults.shapes()) { Text("Scan ${name(sources.size).lowercase()}") }
                        if (state.device == null) Text("Waiting for a scanner.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                warning != null -> Text(warning!!, Modifier.padding(vertical = 32.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                sheet != null -> Paper(Modifier.height(360.dp).aspectRatio(210f / 297f)) {
                    Image(sheet.asImageBitmap(), "Final A4 sheet", Modifier.fillMaxSize(), alpha = if (updating) 0.6f else 1f)
                }
                error == null -> LoadingIndicator(Modifier.padding(vertical = 32.dp))
            }
            error?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
            if (sources.isNotEmpty()) Section(if (card) "Sides" else "Pages") {
                sources.forEachIndexed { i, s ->
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FileImage(s.item.path, 160, null, Modifier.size(52.dp))
                            Text(name(i), Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleMedium)
                            IconButton(onClick = { cropping = i }, enabled = busy == null, shapes = IconButtonDefaults.shapes()) { Icon(Icons.Outlined.Crop, "Crop ${name(i)}") }
                            IconButton(onClick = { change(i) { it.copy(item = it.item.copy(turns = ((it.item.turns.toInt() + 1) % 4).toUByte())) } }, enabled = busy == null, shapes = IconButtonDefaults.shapes()) {
                                Icon(Icons.AutoMirrored.Outlined.RotateRight, "Rotate ${name(i)}")
                            }
                            if (card) IconButton(onClick = { scan(i) }, enabled = busy == null && state.device != null, shapes = IconButtonDefaults.shapes()) { Icon(Icons.Outlined.Refresh, "Retake ${name(i)}") }
                        }
                        if (card) {
                            Text("Angle ${"%.1f".format(s.item.angle)}°", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Slider(s.item.angle, { v -> change(i) { it.copy(item = it.item.copy(angle = Math.round(v * 10) / 10f)) } }, enabled = busy == null, valueRange = -15f..15f, modifier = Modifier.semantics { contentDescription = "${name(i)} angle" })
                        }
                        s.hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            if (ready) Section("A4 sheet") {
                if (card) {
                    Choice(listOf(2 to "Side by side", 1 to "Stacked"), columns, { columns = it }, Modifier.fillMaxWidth())
                    TextButton(onClick = { sources = sources.reversed() }, enabled = busy == null, shapes = ButtonDefaults.shapes()) { Text("Swap sides") }
                } else Stepper("Columns", columns, 1..8) { columns = it }
                if (photo) {
                    Stepper("Photo width, mm", width, 5..202) { width = it }
                    Stepper("Photo height, mm", height, 5..289) { height = it }
                }
                Stepper(if (card) "Pairs per sheet" else "Sets per sheet", sets, 1..32) { sets = it }
                Stepper("Gap, mm", gap, 0..40) { gap = it }
                Stepper("Minimum margin, mm", margin, 4..60) { margin = it }
                Labeled("Vertical alignment") { Choice(listOf(false to "Top", true to "Centre"), center, { center = it }, Modifier.fillMaxWidth()) }
                Toggle("Cut marks", marks) { marks = it }
                if (card || photo) Text(
                    if (card) "Each side fits within 85.6 × 54 mm. Check the edges before printing." else "Photos are cropped from the centre to fill each frame.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    cropping?.let { i ->
        val s = sources[i]
        SourceCrop(s, "Crop ${name(i).lowercase()}", onDismiss = { cropping = null }) { crop ->
            change(i) { it.copy(item = it.item.copy(crop = crop), hint = null) }
            cropping = null
        }
    }
}

@Composable
private fun SourceCrop(source: Source, title: String, onDismiss: () -> Unit, onDone: (Bounds) -> Unit) {
    var rect by remember { mutableStateOf(source.item.crop.run { floatArrayOf(x, y, x + w, y + h) }) }
    FullScreenTool(title, onDismiss, actions = {
        TextButton(onClick = { rect = floatArrayOf(0f, 0f, 1f, 1f) }, shapes = ButtonDefaults.shapes()) { Text("Reset") }
        TextButton(onClick = { val (l, t, r, b) = rect; onDone(Bounds(l, t, r - l, b - t)) }, shapes = ButtonDefaults.shapes()) { Text("Apply") }
    }) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.aspectRatio(source.w.toFloat() / source.h.toFloat()).clipToBounds()) {
                FileImage(source.item.path, 1200, null, Modifier.fillMaxSize().rotate(source.item.angle))
                CropOverlay(rect) { rect = it }
            }
        }
    }
}
