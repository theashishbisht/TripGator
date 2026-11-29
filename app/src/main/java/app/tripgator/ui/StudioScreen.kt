package app.tripgator.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.tripgator.core.image.PixelArt
import app.tripgator.core.image.PixelGrid
import app.tripgator.core.image.PixelStyle
import app.tripgator.studio.ExportFormat
import app.tripgator.studio.Studio
import app.tripgator.studio.Tool
import app.tripgator.studio.TripperPodDisplay

private enum class Preview(val label: String) { LED("LED panel"), PIXELS("Pixels"), POD("Pod size"), ORIGINAL("Original") }

private val BASIC = listOf(0xFFFFFFFF, 0xFFE53935, 0xFFFF9800, 0xFFFFEB3B, 0xFF8BC34A, 0xFF00BCD4, 0xFF1E88E5, 0xFFAB47BC, 0xFF6D4C41, 0xFF000000)
    .map { it.toInt() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StudioScreen(studio: Studio) {
    val s by studio.state.collectAsState()
    val ctx = LocalContext.current
    var preview by remember { mutableStateOf(Preview.LED) }
    var showPodInfo by remember { mutableStateOf(false) }
    var original by remember { mutableStateOf<android.net.Uri?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) { original = uri; studio.load(uri) }
    }
    val exp565 = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.RGB565.mime)) { it?.let { u -> studio.writeExport(u, ExportFormat.RGB565) } }
    val exp888 = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.RGB888.mime)) { it?.let { u -> studio.writeExport(u, ExportFormat.RGB888) } }
    val expH = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.C_HEADER.mime)) { it?.let { u -> studio.writeExport(u, ExportFormat.C_HEADER) } }

    LaunchedEffect(s.message) { if (s.message != null) { kotlinx.coroutines.delay(2500); studio.clearMessage() } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Pixel Studio", style = MaterialTheme.typography.titleLarge)
                Text("Photo → LED pixel art. Draw on it, then save or export.", style = MaterialTheme.typography.bodySmall)
            }
            if (s.working) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        }

        // ---- preview / canvas
        val grid = s.grid
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)).background(Color(0xFF060607)), contentAlignment = Alignment.Center) {
            when {
                grid == null -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Pick a photo to start", color = Color.White)
                    Button({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("Choose photo") }
                    TextButton({ studio.newBlank(32) }) { Text("or draw on a blank 32×32") }
                }
                preview == Preview.ORIGINAL -> original?.let { u ->
                    val bmp = remember(u) { runCatching { ctx.contentResolver.openInputStream(u)?.use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }) } }.getOrNull() }
                    bmp?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                } ?: Text("No photo (blank canvas)", color = Color.White)
                preview == Preview.POD -> Box(Modifier.fillMaxSize(0.62f).clip(CircleShape).border(10.dp, Color(0xFF2A2C30), CircleShape)) {
                    PixelCanvas(grid, led = true, studio = studio)
                }
                else -> PixelCanvas(grid, led = preview == Preview.LED, studio = studio)
            }
        }
        s.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

        if (grid != null) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Preview.entries.forEach { p -> FilterChip(preview == p, { preview = p }, { Text(p.label) }) }
            }

            // ---- tools (like a pixel frame app's graffiti mode)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(Tool.PENCIL to "✏ Pencil", Tool.ERASER to "⌫ Eraser", Tool.FILL to "◩ Fill", Tool.PICKER to "⊙ Pick").forEach { (t, l) ->
                    FilterChip(s.tool == t, { studio.setTool(t) }, { Text(l) })
                }
                TextButton({ studio.undo() }, enabled = s.canUndo) { Text("↶ Undo") }
                TextButton({ studio.redo() }, enabled = s.canRedo) { Text("↷ Redo") }
                TextButton({ studio.mirrorH() }) { Text("⇋ Mirror") }
                TextButton({ studio.mirrorV() }) { Text("⇵ Flip") }
            }
            ColorRow(grid, s.color) { studio.setColor(it) }
        }

        // ---- conversion controls
        Text("Convert", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PixelStyle.entries.forEach { st -> FilterChip(s.options.style == st, { studio.setOptions(s.options.copy(style = st)) }, { Text(st.label) }) }
        }
        Text("Grid size", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(16, 32, 48, 64).forEach { n -> FilterChip(s.options.grid == n, { studio.setOptions(s.options.copy(grid = n)) }, { Text("$n×$n") }) }
        }
        if (s.options.style == PixelStyle.ANIME || s.options.style == PixelStyle.AUTO) {
            var colors by remember(s.options.colors) { mutableFloatStateOf(s.options.colors.toFloat()) }
            Text("Colours: ${colors.toInt()}", style = MaterialTheme.typography.labelLarge)
            Slider(colors, { colors = it }, valueRange = 4f..32f, steps = 27, onValueChangeFinished = { studio.setOptions(s.options.copy(colors = colors.toInt())) })
        }
        ToggleRow("Ink outlines (anime look)", s.options.outline) { studio.setOptions(s.options.copy(outline = it)) }
        ToggleRow("Dithering (retro texture)", s.options.dither) { studio.setOptions(s.options.copy(dither = it)) }
        if (s.hasSource || grid == null) OutlinedButton({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
            Text(if (s.hasSource) "Choose another photo" else "Choose photo")
        }
        if (s.edited && s.hasSource) Text("Changing a convert option redraws from the photo. Undo brings your drawing back.", style = MaterialTheme.typography.bodySmall)

        // ---- output
        if (grid != null) {
            Text("Save & export", style = MaterialTheme.typography.titleMedium)
            val name = "tripgator_${grid.width}x${grid.height}"
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ studio.saveToGallery(studio.renderLed(grid), "${name}_led") }) { Text("Save LED look") }
                OutlinedButton({ studio.saveToGallery(studio.renderPixels(grid), name) }) { Text("Save pixels") }
                OutlinedButton({ ctx.startActivity(studio.share(studio.renderLed(grid), "${name}_led")) }) { Text("Share") }
            }
            Text("For LED matrix panels (HUB75 / ESP32 / Arduino):", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ exp565.launch("$name.${ExportFormat.RGB565.ext}") }) { Text(ExportFormat.RGB565.label) }
                OutlinedButton({ exp888.launch("$name.${ExportFormat.RGB888.ext}") }) { Text(ExportFormat.RGB888.label) }
                OutlinedButton({ expH.launch("$name.${ExportFormat.C_HEADER.ext}") }) { Text(ExportFormat.C_HEADER.label) }
            }
            OutlinedButton({ showPodInfo = true }, enabled = true) {
                Text(if (TripperPodDisplay.supported) "Send to ${TripperPodDisplay.name}" else "Send to Tripper pod: not supported")
            }
        }
    }

    if (showPodInfo) AlertDialog(
        onDismissRequest = { showPodInfo = false },
        title = { Text("Why can't it go on the pod?") },
        text = { Text(TripperPodDisplay.reason + "\n\nIf Royal Enfield ever adds image support, or you add an LED frame, this button is where it will plug in.") },
        confirmButton = { TextButton({ showPodInfo = false }) { Text("OK") } },
    )
}

/** Draws the grid as LED dots or solid pixels, and handles drawing with the current tool. */
@Composable
private fun PixelCanvas(grid: PixelGrid, led: Boolean, studio: Studio) {
    Canvas(
        Modifier.fillMaxSize().pointerInput(grid.width, grid.height) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val cw = size.width.toFloat() / grid.width; val ch = size.height.toFloat() / grid.height
                fun hit(o: Offset) = studio.applyAt((o.x / cw).toInt(), (o.y / ch).toInt())
                studio.beginStroke(); hit(down.position)
                var lastCell = -1
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch0 = ev.changes.firstOrNull() ?: break
                    if (!ch0.pressed) break
                    val cell = (ch0.position.y / ch).toInt() * grid.width + (ch0.position.x / cw).toInt()
                    if (cell != lastCell) { hit(ch0.position); lastCell = cell }
                    ch0.consume()
                }
            }
        }
    ) {
        val cw = size.width / grid.width; val ch = size.height / grid.height
        val pad = if (led) cw * 0.12f else 0f
        for (y in 0 until grid.height) for (x in 0 until grid.width) {
            val c = grid[x, y]
            if (PixelArt.alpha(c) == 0) continue
            if (led && c == 0xFF000000.toInt()) {
                // unlit LED: faint dot so the panel texture shows
                drawRoundRect(Color(0xFF141417), Offset(x * cw + pad, y * ch + pad), Size(cw - 2 * pad, ch - 2 * pad), CornerRadius(cw * 0.3f))
                continue
            }
            if (led) drawRoundRect(Color(c), Offset(x * cw + pad, y * ch + pad), Size(cw - 2 * pad, ch - 2 * pad), CornerRadius(cw * 0.3f))
            else drawRect(Color(c), Offset(x * cw, y * ch), Size(cw + 0.5f, ch + 0.5f))
        }
    }
}

@Composable
private fun ColorRow(grid: PixelGrid, current: Int, onPick: (Int) -> Unit) {
    val fromImage = remember(grid) { grid.palette().sortedBy { PixelArt.lum(it) }.take(24) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(Color(current)).border(2.dp, Color.White, RoundedCornerShape(8.dp)))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                (BASIC + fromImage).distinct().forEach { c ->
                    Box(Modifier.size(26.dp).clip(CircleShape).background(Color(c))
                        .border(if (c == current) 2.dp else 1.dp, if (c == current) Color.White else Color(0x55FFFFFF), CircleShape)
                        .clickable { onPick(c) })
                }
            }
        }
        var hue by remember { mutableFloatStateOf(80f) }
        Text("Custom colour", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium)
        Slider(hue, { hue = it; onPick(android.graphics.Color.HSVToColor(floatArrayOf(it, 0.85f, 1f))) }, valueRange = 0f..360f)
    }
}

@Composable
private fun ToggleRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f)); Switch(value, onChange)
    }
}
