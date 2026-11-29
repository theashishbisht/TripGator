package app.tripgator.studio

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import app.tripgator.core.image.PixelArt
import app.tripgator.core.image.PixelGrid
import app.tripgator.core.image.PixelOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class Tool { PENCIL, ERASER, FILL, PICKER }

data class StudioState(
    val hasSource: Boolean = false,
    val options: PixelOptions = PixelOptions(),
    val grid: PixelGrid? = null,
    val working: Boolean = false,
    val tool: Tool = Tool.PENCIL,
    val color: Int = 0xFFF2B705.toInt(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val edited: Boolean = false,
    val message: String? = null,
)

/**
 * Pixel-art studio: photo -> LED-style pixel grid (anime / retro / mono...), hand editing, and export.
 * Lives at app scope so your work survives switching tabs.
 */
class Studio(private val app: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _s = MutableStateFlow(StudioState())
    val state: StateFlow<StudioState> = _s.asStateFlow()
    private var source: Bitmap? = null
    private var sourcePixels: IntArray? = null
    private val undo = ArrayDeque<PixelGrid>()
    private val redo = ArrayDeque<PixelGrid>()
    private var convertJob: Job? = null

    // ---------------------------------------------------------------- input

    fun load(uri: Uri) = scope.launch {
        _s.value = _s.value.copy(working = true, message = null)
        val bmp = withContext(Dispatchers.IO) { runCatching { decode(uri, 1024) }.getOrNull() }
        if (bmp == null) { _s.value = _s.value.copy(working = false, message = "Couldn't open that image"); return@launch }
        source = bmp
        sourcePixels = IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height) }
        undo.clear(); redo.clear()
        _s.value = _s.value.copy(hasSource = true, edited = false)
        reconvert(immediate = true)
    }

    fun newBlank(size: Int) {
        source = null; sourcePixels = null; undo.clear(); redo.clear()
        val g = PixelGrid(size, size, IntArray(size * size) { 0xFF000000.toInt() })
        _s.value = _s.value.copy(hasSource = false, grid = g, options = _s.value.options.copy(grid = size), edited = true).withHistory()
    }

    fun setOptions(o: PixelOptions) {
        _s.value = _s.value.copy(options = o)
        if (sourcePixels != null) reconvert() else if (o.grid != _s.value.grid?.width) newBlank(o.grid)
    }

    private fun reconvert(immediate: Boolean = false) {
        val px = sourcePixels ?: return
        val bmp = source ?: return
        convertJob?.cancel()
        convertJob = scope.launch {
            if (!immediate) delay(120) // debounce slider drags
            _s.value = _s.value.copy(working = true)
            val o = _s.value.options
            val g = withContext(Dispatchers.Default) { PixelArt.convert(px, bmp.width, bmp.height, o) }
            _s.value.grid?.let { pushUndo(it) }
            _s.value = _s.value.copy(grid = g, working = false, edited = false).withHistory()
        }
    }

    // ---------------------------------------------------------------- editing

    fun setTool(t: Tool) { _s.value = _s.value.copy(tool = t) }
    fun setColor(c: Int) { _s.value = _s.value.copy(color = c, tool = if (_s.value.tool == Tool.PICKER || _s.value.tool == Tool.ERASER) Tool.PENCIL else _s.value.tool) }

    /** Start of a stroke: remember the grid for undo. */
    fun beginStroke() { _s.value.grid?.let { pushUndo(it.copy()) }; redo.clear(); _s.value = _s.value.withHistory() }

    fun applyAt(x: Int, y: Int) {
        val g = _s.value.grid ?: return
        if (x !in 0 until g.width || y !in 0 until g.height) return
        val st = _s.value
        val ng = g.copy()
        when (st.tool) {
            Tool.PENCIL -> ng[x, y] = st.color
            Tool.ERASER -> ng[x, y] = 0xFF000000.toInt() // an LED that's off
            Tool.FILL -> PixelArt.floodFill(ng, x, y, st.color)
            Tool.PICKER -> { _s.value = st.copy(color = g[x, y], tool = Tool.PENCIL); return }
        }
        _s.value = st.copy(grid = ng, edited = true)
    }

    fun mirrorH() = transform { PixelArt.mirrorH(it) }
    fun mirrorV() = transform { PixelArt.mirrorV(it) }

    private fun transform(f: (PixelGrid) -> PixelGrid) {
        val g = _s.value.grid ?: return
        pushUndo(g); redo.clear()
        _s.value = _s.value.copy(grid = f(g), edited = true).withHistory()
    }

    fun undo() {
        val prev = undo.removeLastOrNull() ?: return
        _s.value.grid?.let { redo.addLast(it) }
        _s.value = _s.value.copy(grid = prev).withHistory()
    }

    fun redo() {
        val next = redo.removeLastOrNull() ?: return
        _s.value.grid?.let { pushUndo(it) }
        _s.value = _s.value.copy(grid = next).withHistory()
    }

    private fun pushUndo(g: PixelGrid) { undo.addLast(g); while (undo.size > 40) undo.removeFirst() }
    private fun StudioState.withHistory() = copy(canUndo = undo.isNotEmpty(), canRedo = redo.isNotEmpty())

    fun clearMessage() { _s.value = _s.value.copy(message = null) }

    // ---------------------------------------------------------------- output

    /** Crisp pixels (each cell becomes a solid square), ~1024 px. */
    fun renderPixels(g: PixelGrid): Bitmap {
        val up = PixelArt.upscale(g, (1024 / g.width).coerceAtLeast(1))
        return Bitmap.createBitmap(up.pixels, up.width, up.height, Bitmap.Config.ARGB_8888)
    }

    /** LED-panel look: round-cornered dots with gaps on black, like a pixel frame. */
    fun renderLed(g: PixelGrid, cell: Int = (1024 / g.width).coerceAtLeast(8)): Bitmap {
        val bmp = Bitmap.createBitmap(g.width * cell, g.height * cell, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp); cv.drawColor(0xFF08080A.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG); val pad = cell * 0.12f; val r = cell * 0.28f
        for (y in 0 until g.height) for (x in 0 until g.width) {
            val c = g[x, y]; if (PixelArt.alpha(c) == 0 || c == 0xFF000000.toInt()) continue
            p.color = c
            cv.drawRoundRect(RectF(x * cell + pad, y * cell + pad, (x + 1) * cell - pad, (y + 1) * cell - pad), r, r, p)
        }
        return bmp
    }

    /** Save a PNG to the gallery (Pictures/TripGator). */
    fun saveToGallery(bmp: Bitmap, name: String) = scope.launch {
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 29) {
                    val v = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/TripGator")
                    }
                    val uri = app.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
                    app.contentResolver.openOutputStream(uri)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                } else {
                    // Android 8-9: app's own Pictures folder (no storage permission needed); use Share to copy elsewhere.
                    val f = File(app.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "$name.png")
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }.isSuccess
        }
        _s.value = _s.value.copy(message = if (ok) "Saved to Pictures/TripGator" else "Couldn't save the image")
    }

    fun share(bmp: Bitmap, name: String): Intent {
        val dir = File(app.cacheDir, "share").apply { mkdirs() }
        val f = File(dir, "$name.png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(app, app.packageName + ".files", f)
        return Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "image/png"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Share pixel art")
    }

    /** Write a raw export to a document the user picked (Storage Access Framework, no permission needed). */
    fun writeExport(uri: Uri, format: ExportFormat) = scope.launch {
        val g = _s.value.grid ?: return@launch
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = when (format) {
                    ExportFormat.RGB565 -> PixelArt.toRgb565(g)
                    ExportFormat.RGB888 -> PixelArt.toRgb888(g)
                    ExportFormat.C_HEADER -> PixelArt.toCHeader(g).toByteArray()
                }
                app.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
            }.isSuccess
        }
        _s.value = _s.value.copy(message = if (ok) "Exported ${format.label}" else "Export failed")
    }

    private fun decode(uri: Uri, maxSide: Int): Bitmap {
        val bmp = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val s = info.size; val scale = maxSide.toFloat() / maxOf(s.width, s.height)
                if (scale < 1f) d.setTargetSize((s.width * scale).toInt().coerceAtLeast(1), (s.height * scale).toInt().coerceAtLeast(1))
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            app.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            app.contentResolver.openInputStream(uri)!!.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })!!
            }
        }
        return if (bmp.config == Bitmap.Config.ARGB_8888) bmp else bmp.copy(Bitmap.Config.ARGB_8888, false)
    }
}

enum class ExportFormat(val label: String, val mime: String, val ext: String) {
    RGB565("RGB565 .bin", "application/octet-stream", "rgb565.bin"),
    RGB888("RGB888 .bin", "application/octet-stream", "rgb888.bin"),
    C_HEADER("C header .h", "text/x-c", "h"),
}

/**
 * A display TripGator can push pixel art to. Future-proofing: add an implementation for an LED frame or a
 * future Royal Enfield display and the Studio's "Send to display" button lights up for it.
 */
interface PixelDisplay {
    val name: String
    val supported: Boolean
    val reason: String
    suspend fun send(grid: PixelGrid)
}

/** The Hunter 350 Tripper pod: no custom-image command exists in its firmware (fixed icon table only). */
object TripperPodDisplay : PixelDisplay {
    override val name = "Tripper pod"
    override val supported = false
    override val reason = "The Tripper pod's firmware can only draw its built-in icons and digits; there's no command " +
        "to show custom pixels, whatever the format. Save or share the image instead, or use it on an LED panel."
    override suspend fun send(grid: PixelGrid) = throw UnsupportedOperationException(reason)
}
