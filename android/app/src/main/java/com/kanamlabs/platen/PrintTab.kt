package com.kanamlabs.platen

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.kanamlabs.platen.core.Plan
import com.kanamlabs.platen.core.PlatenException
import com.kanamlabs.platen.core.PrintJob
import com.kanamlabs.platen.core.PrintOpts
import com.kanamlabs.platen.core.PrintProgress
import com.kanamlabs.platen.core.Quality
import com.kanamlabs.platen.core.Scale
import com.kanamlabs.platen.core.Subset
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal enum class Tone(val label: String) { Colour("Colour"), Gray("Gray"), Clean("B&W") }

internal data class SrcPage(val file: File, val index: Int)

class Backs(val job: PrintJob, val count: Int, val base: String?)

class Recovery(val job: PrintJob, val label: String, val count: Int, val accepted: Int, val base: String?)

/** The print being set up or sent. It outlives the Print tab, so switching tabs doesn't lose it. */
class PrintState {
    internal var pages by mutableStateOf<List<SrcPage>>(emptyList())
    var sel by mutableStateOf<List<Boolean>>(emptyList())
    var ranges by mutableStateOf("")
    var nup by mutableIntStateOf(1)
    var scaleMode by mutableStateOf(ScaleMode.Fit)
    var percent by mutableIntStateOf(100)
    var reverse by mutableStateOf(false)
    var copies by mutableIntStateOf(1)
    var collate by mutableStateOf(true)
    internal var tone by mutableStateOf(Tone.Colour)
    var media by mutableStateOf("iso_a4_210x297mm")
    var quality by mutableStateOf(Quality.NORMAL)
    var mediaType by mutableStateOf<String?>(null)
    var borderless by mutableStateOf(false)
    var twoSided by mutableStateOf(false)
    var plan by mutableStateOf<Plan?>(null)
    var planning by mutableStateOf(false)
    var planError by mutableStateOf<String?>(null)
    var sheets by mutableStateOf<List<Bitmap?>>(emptyList())
    var busy by mutableStateOf<String?>(null)
    var backs by mutableStateOf<Backs?>(null)
    var recovery by mutableStateOf<Recovery?>(null)
    var resumeAt by mutableIntStateOf(1)
    var log by mutableStateOf<String?>(null)
    var loaded: List<File> = emptyList()
    var actual by mutableStateOf(false)
    var defaultsFor: String? = null

    val waiting get() = backs != null || recovery != null
    val locked get() = busy != null || waiting

    fun send(model: AppModel, j: PrintJob, label: String, count: Int, skip: Int = 0) {
        val base = model.state.value.current
        var accepted = skip
        busy = label
        log = null
        recovery = null
        backs = null
        model.viewModelScope.launch {
            try {
                val n = withContext(Dispatchers.IO) {
                    model.platen.printFiles(j, skip.toUInt(), object : PrintProgress {
                        override fun progress(done: UInt, total: UInt) {
                            accepted = done.toInt()
                            busy = "$label $done of $total"
                        }
                    })
                }
                log = "Printer accepted ${plural(n.toInt(), "job")}."
                model.outcomes.tryEmit(true)
                if (j.subset == Subset.ODD) backs = Backs(j.copy(subset = Subset.EVEN, reverse = !j.reverse), count, base)
            } catch (e: PlatenException) {
                val stopped = e.message == "stopped"
                log = if (stopped) "Stopped sending. The printer may have started some sheets." else e.message
                if (!stopped) model.outcomes.tryEmit(false)
                recovery = Recovery(j, label, count, accepted, base)
                resumeAt = (accepted + 1).coerceAtMost(count)
            } finally {
                busy = null
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrintTab(model: AppModel, state: AppState, padding: PaddingValues, files: List<File>, actualSize: Boolean, onFiles: (List<File>) -> Unit) {
    val st = model.printing
    val scope = rememberCoroutineScope()
    var pages by st::pages
    var sel by st::sel
    var ranges by st::ranges
    var nup by st::nup
    var scaleMode by st::scaleMode
    var percent by st::percent
    var reverse by st::reverse
    var copies by st::copies
    var collate by st::collate
    var tone by st::tone
    var media by st::media
    var quality by st::quality
    var mediaType by st::mediaType
    var borderless by st::borderless
    var twoSided by st::twoSided
    var plan by st::plan
    var sheets by st::sheets
    var cropping by remember { mutableStateOf<File?>(null) }
    var viewing by remember { mutableStateOf<Int?>(null) }
    var viewingSheet by remember { mutableStateOf<Int?>(null) }
    val click = rememberClick()
    val scale = if (nup > 1) Scale.Fit else scaleOf(scaleMode, percent)
    val edgeless = borderless && state.printCaps?.borderless == true
    val online = state.device != null && !state.offline
    val sides = plan?.sheets?.toInt() ?: 0
    val duplex = twoSided && sides > 1
    val sheetsOut = (if (duplex) (sides + 1) / 2 else sides) * copies
    val maxCopies = (state.printCaps?.maxCopies ?: 99).coerceAtLeast(1)
    val wrongPaper = st.actual && scaleMode == ScaleMode.Actual && nup == 1 && paperSize(media)?.let { (w, h) -> w < 209.9 || h < 296.9 } == true

    fun caption(i: Int): String {
        val side = plan?.order?.getOrNull(i)?.toInt()
        return if (!duplex || side == null) "Sheet ${i + 1}" else "Sheet ${side / 2 + 1}, ${if (side % 2 == 0) "front" else "back"}"
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) model.work("Opening", { uris.map { model.saveFolder.copyToCache(it) } }) { onFiles(files + it) }
    }

    fun job(subset: Subset = Subset.ALL) = PrintJob(
        files.map { it.path }, ranges, subset, reverse, nup.toUInt(), scale, collate, tone == Tone.Clean,
        PrintOpts(copies.toUInt(), tone == Tone.Colour, media, "fit", quality, mediaType, edgeless),
    )

    LaunchedEffect(state.current, state.printCaps) {
        val caps = state.printCaps ?: return@LaunchedEffect
        if (st.defaultsFor != state.current) {
            val d = withContext(Dispatchers.IO) { model.platen.printDefaults() }
            st.defaultsFor = state.current
            if (d != null) {
                if (!st.actual) media = d.media
                mediaType = d.mediaType
                tone = if (d.color) Tone.Colour else if (d.clean) Tone.Clean else Tone.Gray
                quality = d.quality
            }
        }
        if (media !in caps.media) media = caps.mediaDefault
        if (mediaType != null && mediaType !in caps.mediaTypes) mediaType = null
        if (!caps.color && tone == Tone.Colour) tone = Tone.Gray
        if (caps.qualities.isNotEmpty() && quality !in caps.qualities) quality = caps.qualities.first()
        copies = copies.coerceAtMost(maxCopies)
    }
    LaunchedEffect(actualSize) {
        if (st.actual == actualSize) return@LaunchedEffect
        st.actual = actualSize
        scaleMode = if (actualSize) ScaleMode.Actual else ScaleMode.Fit
        if (!actualSize) return@LaunchedEffect
        nup = 1
        val a4 = "iso_a4_210x297mm"
        if (state.printCaps?.media?.contains(a4) != false) media = a4
    }
    LaunchedEffect(files) {
        if (st.loaded == files) return@LaunchedEffect
        pages = withContext(Dispatchers.IO) {
            files.flatMap { f -> (0 until runCatching { model.platen.pageCount(f.path).toInt() }.getOrDefault(1)).map { SrcPage(f, it) } }
        }
        sel = pages.map { true }
        ranges = ""
        st.loaded = files
    }
    LaunchedEffect(files, ranges, nup, scale, reverse, tone, media, edgeless) {
        if (files.isEmpty()) {
            plan = null
            sheets = emptyList()
            st.planError = null
            st.planning = false
            return@LaunchedEffect
        }
        st.planning = true
        delay(250)
        val j = job()
        val planned = withContext(Dispatchers.IO) { runCatching { model.platen.printPlan(j) } }
        plan = planned.getOrNull()
        st.planError = planned.exceptionOrNull()?.message?.takeIf { sel.any { it } }
        st.planning = false
        val count = plan?.order?.size?.coerceAtMost(8) ?: 0
        sheets = withContext(Dispatchers.IO) {
            (0 until count).map { i ->
                runCatching { model.platen.printPreview(j, i.toUInt(), 40u) }.getOrNull()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            }
        }
    }

    fun setSel(s: List<Boolean>) {
        sel = s
        ranges = if (s.all { it }) "" else toRanges(s)
    }

    val tick = rememberTick()
    if (files.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.readable()) { LowInk(state) }
            GlassBed(Modifier.readable()) {
                Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SheetGlyph(Glyph.Empty, active = false, width = 72.dp)
                    Text("Print PDFs and photos", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                    Text("Pick pages by tapping them, put several on a sheet, or print both sides by hand.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Button(
                        onClick = { pick.launch(arrayOf("application/pdf", "image/jpeg", "image/png")) },
                        shapes = ButtonDefaults.shapes(),
                        contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MediumContainerHeight),
                        modifier = Modifier.heightIn(ButtonDefaults.MediumContainerHeight),
                    ) { Text("Choose files", style = ButtonDefaults.textStyleFor(ButtonDefaults.MediumContainerHeight)) }
                }
            }
        }
    } else {
        val source: @Composable ColumnScope.() -> Unit = {
            Section("Files") {
                files.forEachIndexed { i, f ->
                    val view = { pages.indexOfFirst { it.file == f }.takeIf { it >= 0 }?.let { viewing = it } }
                    var menu by remember { mutableStateOf(false) }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            Modifier.weight(1f).clip(MaterialTheme.shapes.small).clickable(onClickLabel = "View ${f.name}") { view() }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Paper(Modifier.size(36.dp, 48.dp)) { FileImage(f.path, 120, null, Modifier.fillMaxSize()) }
                            Text(f.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        }
                        Box {
                            IconButton(onClick = { menu = true }, shapes = IconButtonDefaults.shapes()) { Icon(Icons.Default.MoreVert, contentDescription = "More for ${f.name}") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem({ Text("View") }, { menu = false; view() }, leadingIcon = { Icon(Icons.Outlined.Visibility, null) })
                                if (i > 0) DropdownMenuItem({ Text("Move up") }, { menu = false; onFiles(files.move(i, i - 1)) }, leadingIcon = { Icon(Icons.Default.ArrowUpward, null) })
                                if (i < files.size - 1) DropdownMenuItem({ Text("Move down") }, { menu = false; onFiles(files.move(i, i + 1)) }, leadingIcon = { Icon(Icons.Default.ArrowDownward, null) })
                                if (!f.extension.equals("pdf", true)) DropdownMenuItem({ Text("Crop") }, { menu = false; cropping = f }, leadingIcon = { Icon(Icons.Default.Crop, null) })
                            }
                        }
                        IconButton(onClick = { onFiles(files - f) }, shapes = IconButtonDefaults.shapes()) { Icon(Icons.Default.Close, contentDescription = "Remove ${f.name}") }
                    }
                }
                TextButton(onClick = { pick.launch(arrayOf("application/pdf", "image/jpeg", "image/png")) }, shapes = ButtonDefaults.shapes()) { Text("Add more") }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Pages, ${sel.count { it }} of ${pages.size}. Tap to pick, hold to view", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
                GlassBed(Modifier.fillMaxWidth()) {
                    LazyRow(contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        itemsIndexed(pages) { i, p ->
                            val on = sel.getOrElse(i) { true }
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(
                                    Modifier.combinedClickable(
                                        onClick = { tick(); setSel(sel.toMutableList().also { it[i] = !on }) },
                                        onClickLabel = if (on) "Leave out" else "Print",
                                        onLongClick = { click(); viewing = i },
                                        onLongClickLabel = "View page ${i + 1}",
                                    ).semantics { role = Role.Checkbox; toggleableState = ToggleableState(on); stateDescription = if (on) "Will print" else "Left out" },
                                ) {
                                    Paper(Modifier.size(84.dp, 116.dp).graphicsLayer { alpha = if (on) 1f else 0.35f }) {
                                        FileImage(p.file.path, 200, "Page ${i + 1}", Modifier.fillMaxSize(), page = p.index)
                                    }
                                }
                                Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = sel.all { it }, onClick = { tick(); setSel(pages.map { true }) }, label = { Text("All") })
                    FilterChip(selected = sel == pages.indices.map { it % 2 == 0 }, onClick = { tick(); setSel(pages.indices.map { it % 2 == 0 }) }, label = { Text("Odd") })
                    FilterChip(selected = sel == pages.indices.map { it % 2 == 1 }, onClick = { tick(); setSel(pages.indices.map { it % 2 == 1 }) }, label = { Text("Even") })
                }
                OutlinedTextField(ranges, { text ->
                    ranges = text
                    fromRanges(text, pages.size)?.let { sel = it }
                }, label = { Text("Pages, like 1-3, 6") }, singleLine = true, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth())
            }

            if (plan != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${plural(sheetsOut, "sheet")}${if (duplex) ", both sides" else ""}${if (copies > 1) ", $copies copies" else ""}. Tap one to see it bigger",
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp),
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)) {
                        itemsIndexed(sheets) { i, b ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) { Paper(
                                Modifier.size(80.dp, 113.dp).combinedClickable(
                                    onClick = { click(); viewingSheet = i },
                                    onLongClick = { click(); viewingSheet = i },
                                    onClickLabel = "View ${caption(i)}",
                                ).semantics { contentDescription = caption(i) },
                            ) {
                                b?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
                            }
                                Text(caption(i), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        val settings: @Composable ColumnScope.() -> Unit = {
            Section("Layout") {
                Labeled("Pages per sheet") { Choice(listOf(1, 2, 4, 6, 9, 16).map { it to "$it" }, nup, { nup = it }) }
                ScalePicker(scaleMode, percent, { scaleMode = it }, { percent = it }, nup)
                Toggle("Reverse order", reverse) { reverse = it }
                Toggle("Two-sided by hand", twoSided, enabled = sides != 1) { twoSided = it }
                when {
                    wrongPaper -> "This sheet needs A4 or larger at actual size. Choose larger paper or Fit to sheet."
                    edgeless -> "Borderless printing enlarges the page and trims its edges."
                    scale != Scale.Fit -> "At this size, content near the edges may be cut off."
                    sides == 1 -> "Everything fits on one side."
                    else -> null
                }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (wrongPaper) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Section("Copies and colour") {
                Stepper("Copies", copies, 1..maxCopies) { copies = it }
                Toggle("Whole sets (1 2 3, 1 2 3)", collate, enabled = copies > 1) { collate = it }
                Labeled("Colour") { Choice(Tone.entries.map { it to it.label }, tone, { tone = it }) }
            }
            Section("Paper") {
                PaperAndQuality(state, media, { media = it }, quality, { quality = it }, mediaType, { mediaType = it })
                if (state.printCaps?.borderless == true) Toggle("Borderless (to the edges of the paper)", borderless) { borderless = it }
            }
            st.planError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            st.log?.takeIf { !st.waiting }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        }
        val printBar: @Composable () -> Unit = {
            AnimatedContent(st.busy, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "print") { b ->
                if (b != null) {
                    BusyPill("$b…", Modifier.fillMaxWidth()) {
                        TextButton(onClick = { scope.launch(Dispatchers.IO) { runCatching { model.platen.stopJob() } } }, shapes = ButtonDefaults.shapes()) {
                            Text("Stop", color = MaterialTheme.colorScheme.inverseOnSurface)
                        }
                    }
                } else if (st.recovery != null) {
                    st.recovery?.let { r ->
                        PassCard(
                            "${r.label} stopped", "${st.log?.plus("\n").orEmpty()}${r.accepted} of ${plural(r.count, "sheet")} accepted so far. Check what came out before resuming. Count from the start of this pass, including all copies.",
                            "Resume", enabled = online && r.base == state.current, onCancel = { st.recovery = null }, onAction = { st.send(model, r.job, r.label, r.count, st.resumeAt - 1) },
                        ) { Stepper("Resume at sheet", st.resumeAt, 1..r.count.coerceAtLeast(1)) { st.resumeAt = it } }
                    }
                } else if (st.backs != null) {
                    st.backs?.let { p ->
                        PassCard(
                            "Fronts accepted", "Wait for all sheets to finish. Put the printed stack back in the paper tray, blank side up as the printer feeds it, top edge first.",
                            "Print backs", enabled = online && p.base == state.current, onCancel = { st.backs = null }, onAction = { st.send(model, p.job, "Printing backs", p.count) },
                        )
                    }
                } else {
                    Button(
                        onClick = { st.send(model, job(if (duplex) Subset.ODD else Subset.ALL), if (duplex) "Printing fronts" else "Printing", sheetsOut) },
                        enabled = online && !st.planning && plan != null && !wrongPaper && sel.any { it },
                        shapes = ButtonDefaults.shapes(),
                        contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MediumContainerHeight),
                        modifier = Modifier.fillMaxWidth().heightIn(ButtonDefaults.MediumContainerHeight),
                    ) {
                        Icon(painterResource(R.drawable.ic_print), contentDescription = null, Modifier.size(ButtonDefaults.iconSizeFor(ButtonDefaults.MediumContainerHeight)))
                        Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(ButtonDefaults.MediumContainerHeight)))
                        Text(
                            when {
                                duplex -> "Print fronts"
                                copies > 1 -> "Print $copies copies"
                                else -> "Print"
                            },
                            style = ButtonDefaults.textStyleFor(ButtonDefaults.MediumContainerHeight),
                        )
                    }
                }
            }
        }
        if (isTabletop()) {
            TabletopSplit(
                Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
                top = {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        LowInk(state)
                        source()
                    }
                },
                bottom = {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) { settings() }
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) { printBar() }
                    }
                },
            )
        } else if (isWide()) {
            Row(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    LowInk(state)
                    source()
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) { settings() }
                    Box(Modifier.padding(vertical = 12.dp)) { printBar() }
                }
            }
        } else {
            Box(Modifier.fillMaxSize().padding(padding)) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = if (st.waiting) 320.dp else 104.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    LowInk(state)
                    source()
                    settings()
                }
                Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) { printBar() }
                }
            }
        }
    }

    viewing?.takeIf { it < pages.size }?.let { start ->
        FilePagesViewer(pages.map { it.file to it.index }, start, onClose = { viewing = null })
    }

    viewingSheet?.let { start ->
        val j = job()
        SheetsViewer(plan?.order?.size ?: 0, start, j, render = { slot ->
            runCatching { model.platen.printPreview(j, slot.toUInt(), 120u) }.getOrNull()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        }, onClose = { viewingSheet = null })
    }

    cropping?.let { f ->
        ImageCropDialog(f, onDismiss = { cropping = null }) { out -> onFiles(files.map { if (it == f) out else it }); cropping = null }
    }
}

@Composable
private fun PassCard(title: String, text: String, action: String, enabled: Boolean, onCancel: () -> Unit, onAction: () -> Unit, extra: @Composable () -> Unit = {}) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            extra()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onCancel, shapes = ButtonDefaults.shapes()) { Text("Cancel") }
                Button(onClick = onAction, enabled = enabled, shapes = ButtonDefaults.shapes()) { Text(action) }
            }
        }
    }
}

private fun <T> List<T>.move(from: Int, to: Int) = toMutableList().apply { add(to, removeAt(from)) }

private fun toRanges(s: List<Boolean>): String {
    val out = mutableListOf<String>()
    var i = 0
    while (i < s.size) {
        if (!s[i]) { i++; continue }
        var j = i
        while (j + 1 < s.size && s[j + 1]) j++
        out += if (i == j) "${i + 1}" else "${i + 1}-${j + 1}"
        i = j + 1
    }
    return out.joinToString(", ")
}

private fun fromRanges(text: String, n: Int): List<Boolean>? {
    if (text.isBlank()) return List(n) { true }
    val sel = MutableList(n) { false }
    for (part in text.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
        val bits = part.split('-').map { it.trim() }
        val a = bits[0].toIntOrNull() ?: return null
        val b = if (bits.size > 1) bits[1].ifEmpty { "$n" }.toIntOrNull() ?: return null else a
        for (k in a..b) if (k in 1..n) sel[k - 1] = true
    }
    return sel
}
