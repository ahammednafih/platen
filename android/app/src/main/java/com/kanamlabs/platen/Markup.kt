package com.kanamlabs.platen

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kanamlabs.platen.core.Bounds
import com.kanamlabs.platen.core.Mark
import com.kanamlabs.platen.core.Page
import java.io.ByteArrayOutputStream
import java.text.DateFormat
import java.util.Date
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

private enum class MarkTool(val label: String) { Text("Text"), Date("Date"), Signature("Signature"), Highlight("Highlight"), Redact("Redact") }

private val MarkTool.typed get() = this == MarkTool.Text || this == MarkTool.Date

/** `area` is in fractions of the page. */
private class Drawn(val tool: MarkTool, val area: Rect, val image: Bitmap? = null) {
    fun mark(): Mark {
        val a = Bounds(area.left, area.top, area.width, area.height)
        return when (tool) {
            MarkTool.Redact -> Mark.Redact(a)
            MarkTool.Highlight -> Mark.Highlight(a)
            else -> Mark.Ink(a, ByteArrayOutputStream().also { image!!.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray())
        }
    }
}

private const val INK = 0xFF173571.toInt()

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MarkupScreen(model: AppModel, page: Page, index: Int, onDismiss: () -> Unit, onDone: () -> Unit) {
    var tool by remember { mutableStateOf(MarkTool.Text) }
    var text by remember { mutableStateOf("") }
    var points by remember { mutableIntStateOf(14) }
    var marks by remember { mutableStateOf<List<Drawn>>(emptyList()) }
    var stroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var note by remember { mutableStateOf<String?>(null) }
    val today = remember { DateFormat.getDateInstance(DateFormat.SHORT).format(Date()) }
    val pen = page.dpi.toFloat() / 55f / page.w.toFloat()

    fun finish(size: IntSize) {
        val (w, h) = size.width.toFloat() to size.height.toFloat()
        val s = stroke
        stroke = emptyList()
        val first = s.firstOrNull() ?: return
        when {
            tool.typed -> {
                val words = if (tool == MarkTool.Date) today else text.trim()
                if (words.isEmpty()) note = "Enter text first." else marks = marks + typed(tool, words, points, page, Offset(first.x / w, first.y / h))
            }
            tool == MarkTool.Signature -> if (s.size > 1) marks = marks + signed(s, w, h, pen * w, page)
            else -> {
                val r = box(s)
                if (r.width > 4 && r.height > 4) marks = marks + Drawn(tool, Rect(r.left / w, r.top / h, r.right / w, r.bottom / h)) else note = "Drag a box over the area."
            }
        }
    }
    val end by rememberUpdatedState<(IntSize) -> Unit> { finish(it) }

    FullScreenTool("Mark up page ${index + 1}", onDismiss, actions = {
        TextButton(onClick = { marks = marks.dropLast(1) }, enabled = marks.isNotEmpty(), shapes = ButtonDefaults.shapes()) { Text("Undo mark") }
        TextButton(onClick = { model.mark(index, page, marks.map { it.mark() }); onDone() }, enabled = marks.isNotEmpty(), shapes = ButtonDefaults.shapes()) { Text("Apply") }
    }) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MarkTool.entries.forEach { t -> FilterChip(selected = tool == t, onClick = { tool = t; note = null }, label = { Text(t.label) }) }
        }
        if (tool == MarkTool.Text) OutlinedTextField(text, { text = it; note = null }, label = { Text("Text to add") }, singleLine = true, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth())
        if (tool.typed) Stepper("Size, pt", points, 6..96) { points = it }
        Text(
            note ?: when (tool) {
                MarkTool.Text -> "Tap the page to place the text."
                MarkTool.Date -> "Tap the page to place $today."
                MarkTool.Signature -> "Draw your signature on the page."
                else -> "Drag a box over the area."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (note == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
        )
        if (tool == MarkTool.Redact || marks.any { it.tool == MarkTool.Redact }) {
            Text("Applied boxes replace pixels in new exports. The draft keeps the original for undo. Earlier exports are unchanged.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.aspectRatio(page.w.toFloat() / page.h.toFloat())) {
                FileImage(page.path, 1400, null, Modifier.fillMaxSize())
                Canvas(
                    Modifier.fillMaxSize().semantics { contentDescription = "Page ${index + 1}, ${marks.size} marks" }.pointerInput(Unit) {
                        val held = { p: Offset -> Offset(p.x.coerceIn(0f, size.width.toFloat()), p.y.coerceIn(0f, size.height.toFloat())) }
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            note = null
                            stroke = listOf(held(down.position))
                            val whole = drag(down.id) {
                                it.consume()
                                stroke = if (tool == MarkTool.Signature) stroke + held(it.position) else listOf(stroke.first(), held(it.position))
                            }
                            if (whole) end(size) else stroke = emptyList()
                        }
                    },
                ) {
                    marks.forEach { m ->
                        val at = Offset(m.area.left * size.width, m.area.top * size.height)
                        val area = Size(m.area.width * size.width, m.area.height * size.height)
                        if (m.image == null) drawRect(shade(m.tool), at, area)
                        else drawImage(m.image.asImageBitmap(), dstOffset = IntOffset(at.x.toInt(), at.y.toInt()), dstSize = IntSize(max(1, area.width.toInt()), max(1, area.height.toInt())))
                    }
                    if (stroke.size > 1) {
                        if (tool == MarkTool.Signature) drawPath(
                            Path().apply { moveTo(stroke[0].x, stroke[0].y); stroke.drop(1).forEach { lineTo(it.x, it.y) } },
                            Color(INK), style = Stroke(pen * size.width, cap = StrokeCap.Round, join = StrokeJoin.Round),
                        ) else if (!tool.typed) box(stroke).let { drawRect(shade(tool), it.topLeft, it.size) }
                    }
                }
            }
        }
    }
}

private fun shade(t: MarkTool) = if (t == MarkTool.Redact) Color.Black else Color(1f, 210 / 255f, 0f, 0.38f)

private fun box(s: List<Offset>) = s.last().let { b -> Rect(min(s[0].x, b.x), min(s[0].y, b.y), max(s[0].x, b.x), max(s[0].y, b.y)) }

private const val PATCH = 2000f

private fun typed(tool: MarkTool, words: String, points: Int, page: Page, at: Offset): Drawn {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF111111.toInt(); textSize = points * page.dpi.toFloat() / 72f }
    val (w, h) = paint.measureText(words) to paint.fontMetrics.run { bottom - top }
    val k = min(1f, PATCH / max(w, h))
    paint.textSize *= k
    val image = Bitmap.createBitmap(max(1, ceil(w * k).toInt()), max(1, ceil(h * k).toInt()), Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(image).drawText(words, 0f, -paint.fontMetrics.top, paint)
    return Drawn(tool, Rect(at.x, at.y, at.x + w / page.w.toFloat(), at.y + h / page.h.toFloat()), image)
}

private fun signed(s: List<Offset>, w: Float, h: Float, line: Float, page: Page): Drawn {
    val r = Rect(s.minOf { it.x } - line, s.minOf { it.y } - line, s.maxOf { it.x } + line, s.maxOf { it.y } + line)
    val k = min(page.w.toFloat() / w, PATCH / max(r.width, r.height))
    val image = Bitmap.createBitmap(max(1, ceil(r.width * k).toInt()), max(1, ceil(r.height * k).toInt()), Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK; style = Paint.Style.STROKE; strokeWidth = line; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    android.graphics.Canvas(image).apply { scale(k, k); translate(-r.left, -r.top) }
        .drawPath(android.graphics.Path().apply { moveTo(s[0].x, s[0].y); s.drop(1).forEach { lineTo(it.x, it.y) } }, paint)
    return Drawn(MarkTool.Signature, Rect(r.left / w, r.top / h, r.right / w, r.bottom / h), image)
}
