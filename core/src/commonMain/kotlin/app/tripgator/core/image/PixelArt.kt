package app.tripgator.core.image

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A small image made of square pixels (ARGB ints, row-major), e.g. 32x32 for an LED panel. */
class PixelGrid(val width: Int, val height: Int, val pixels: IntArray) {
    init { require(pixels.size == width * height) }
    operator fun get(x: Int, y: Int) = pixels[y * width + x]
    operator fun set(x: Int, y: Int, c: Int) { pixels[y * width + x] = c }
    fun copy() = PixelGrid(width, height, pixels.copyOf())
    fun palette(): Set<Int> = pixels.filter { PixelArt.alpha(it) > 0 }.toSet()
}

enum class PixelStyle(val label: String) {
    ANIME("Anime"),          // cel-shaded bands, punchy colours, ink outlines
    AUTO("Natural"),         // best-fit palette, no stylising
    RETRO16("Retro 16"),     // fixed 16-colour arcade palette
    HANDHELD("Handheld"),    // 4 shades of green
    MONO("Mono"),            // 1-bit black & white
}

data class PixelOptions(
    val grid: Int = 32,              // pixels across (16 / 32 / 64 for common LED panels)
    val style: PixelStyle = PixelStyle.ANIME,
    val colors: Int = 16,            // palette size for ANIME / AUTO
    val outline: Boolean = true,
    val dither: Boolean = false,
    val square: Boolean = true,      // centre-crop to a square (LED frames and the round pod preview)
    val saturation: Float = 1.35f,
)

object PixelArt {

    fun convert(src: IntArray, w: Int, h: Int, o: PixelOptions = PixelOptions()): PixelGrid {
        require(src.size == w * h && w > 0 && h > 0)
        // 1. crop
        var (cx, cy, cw, ch) = listOf(0, 0, w, h)
        if (o.square) { val s = min(w, h); cx = (w - s) / 2; cy = (h - s) / 2; cw = s; ch = s }
        // 2. area-average downscale
        val gw = o.grid.coerceIn(4, 256)
        val gh = if (o.square) gw else max(1, (ch.toDouble() * gw / cw).roundToInt())
        val small = IntArray(gw * gh)
        for (gy in 0 until gh) for (gx in 0 until gw) {
            val x0 = cx + gx * cw / gw; val x1 = max(x0 + 1, cx + (gx + 1) * cw / gw)
            val y0 = cy + gy * ch / gh; val y1 = max(y0 + 1, cy + (gy + 1) * ch / gh)
            var a = 0L; var r = 0L; var g = 0L; var b = 0L; var n = 0L
            for (y in y0 until min(y1, h)) for (x in x0 until min(x1, w)) {
                val c = src[y * w + x]; val al = alpha(c).toLong()
                a += al; r += red(c) * al; g += green(c) * al; b += blue(c) * al; n++
            }
            small[gy * gw + gx] = if (a == 0L) 0 else argb((a / n).toInt(), (r / a).toInt(), (g / a).toInt(), (b / a).toInt())
        }
        // 3. colour mapping
        val opaque = small.filter { alpha(it) >= 128 }
        val out: IntArray = when (o.style) {
            PixelStyle.ANIME, PixelStyle.AUTO -> {
                // Flat colour regions from a best-fit palette of the photo's own colours...
                val base = kMeans(opaque, o.colors.coerceIn(2, 64))
                // ...then, for anime, make each flat colour more vivid and contrasty (cel look).
                val shown = if (o.style == PixelStyle.ANIME) IntArray(base.size) { vivid(base[it], o.saturation) } else base
                IntArray(small.size) { i ->
                    val c = small[i]
                    if (alpha(c) < 128) 0 else shown[base.indexOf(nearest(dithered(c, i, gw, o.dither), base))]
                }
            }
            PixelStyle.RETRO16 -> IntArray(small.size) { i ->
                val c = small[i]; if (alpha(c) < 128) 0 else nearest(dithered(vivid(c, 1.2f), i, gw, o.dither), RETRO16)
            }
            // Shade palettes: map by brightness (after stretching contrast), like the real screens did.
            PixelStyle.HANDHELD -> byShade(small, gw, HANDHELD, o.dither)
            PixelStyle.MONO -> byShade(small, gw, intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), o.dither)
        }
        val palette = out.filter { alpha(it) > 0 }.distinct().toIntArray().let { if (it.isEmpty()) intArrayOf(0xFF000000.toInt()) else it }
        val grid = PixelGrid(gw, gh, out)
        // 5. ink outlines on the darker side of strong edges
        if (o.outline && o.style != PixelStyle.MONO) outline(grid, palette)
        return grid
    }

    /** Cel/anime colour: more saturation and a little extra contrast. */
    private fun vivid(c: Int, sat: Float): Int {
        val hsl = rgbToHsl(red(c), green(c), blue(c))
        val s = (hsl[1] * sat).coerceIn(0f, 1f)
        val l = (0.5f + (hsl[2] - 0.5f) * 1.12f).coerceIn(0.04f, 0.97f)
        val (r, g, b) = hslToRgb(hsl[0], s, l)
        return argb(alpha(c), r, g, b)
    }

    /** Ordered (Bayer 4x4) dither offset applied before palette lookup. */
    private fun dithered(c: Int, i: Int, gw: Int, on: Boolean): Int {
        if (!on) return c
        val t = (BAYER[(i / gw % 4) * 4 + (i % gw % 4)] - 7.5) * 4.0
        return argb(255, (red(c) + t).toInt(), (green(c) + t).toInt(), (blue(c) + t).toInt())
    }

    private fun byShade(px: IntArray, gw: Int, shades: IntArray, dither: Boolean): IntArray {
        val sorted = shades.sortedBy { lum(it) }
        val ls = px.filter { alpha(it) >= 128 }.map { lum(it) }.sorted()
        if (ls.isEmpty()) return IntArray(px.size)
        val lo = ls[ls.size / 50]; val hi = max(lo + 1, ls[ls.size - 1 - ls.size / 50]) // 2% auto-levels
        val n = sorted.size
        return IntArray(px.size) { i ->
            val c = px[i]
            if (alpha(c) < 128) 0 else {
                var v = (lum(c) - lo).toDouble() / (hi - lo)
                if (dither) v += (BAYER[(i / gw % 4) * 4 + (i % gw % 4)] / 16.0 - 0.47) / (n - 1)
                sorted[(v * (n - 1) + 0.5).toInt().coerceIn(0, n - 1)]
            }
        }
    }

    private fun outline(g: PixelGrid, palette: IntArray) {
        // Near-black ink, like anime line art (use the palette's own darkest if it is already near-neutral black).
        val ink = palette.minByOrNull { lum(it) }!!.let { if (lum(it) < 30) it else 0xFF16121C.toInt() }
        val src = g.pixels.copyOf()
        fun l(x: Int, y: Int) = if (x !in 0 until g.width || y !in 0 until g.height || alpha(src[y * g.width + x]) == 0) -1 else lum(src[y * g.width + x])
        for (y in 0 until g.height) for (x in 0 until g.width) {
            val me = l(x, y); if (me < 0) continue
            // mark this pixel if a neighbour is much brighter (we're the dark side of an edge) or transparent (silhouette)
            val ns = intArrayOf(l(x + 1, y), l(x - 1, y), l(x, y + 1), l(x, y - 1))
            val silhouette = ns.any { it < 0 } && (x in 1 until g.width - 1) && (y in 1 until g.height - 1)
            if (silhouette || ns.any { it >= 0 && it - me > 55 }) g[x, y] = ink
        }
    }

    /** Deterministic k-means palette (init: colours spread by lightness). */
    fun kMeans(colors: List<Int>, k: Int, iterations: Int = 10): IntArray {
        if (colors.isEmpty()) return intArrayOf(0xFF000000.toInt())
        val sorted = colors.sortedBy { lum(it) }
        val kk = min(k, colors.distinct().size).coerceAtLeast(1)
        val cr = DoubleArray(kk); val cg = DoubleArray(kk); val cb = DoubleArray(kk)
        for (i in 0 until kk) { val c = sorted[(i * (sorted.size - 1)) / max(1, kk - 1)]; cr[i] = red(c).toDouble(); cg[i] = green(c).toDouble(); cb[i] = blue(c).toDouble() }
        val assign = IntArray(colors.size)
        repeat(iterations) {
            for ((i, c) in colors.withIndex()) {
                var best = 0; var bd = Double.MAX_VALUE
                for (j in 0 until kk) { val d = dist(red(c) - cr[j], green(c) - cg[j], blue(c) - cb[j]); if (d < bd) { bd = d; best = j } }
                assign[i] = best
            }
            val sr = DoubleArray(kk); val sg = DoubleArray(kk); val sb = DoubleArray(kk); val n = IntArray(kk)
            for ((i, c) in colors.withIndex()) { val j = assign[i]; sr[j] += red(c).toDouble(); sg[j] += green(c).toDouble(); sb[j] += blue(c).toDouble(); n[j]++ }
            for (j in 0 until kk) if (n[j] > 0) { cr[j] = sr[j] / n[j]; cg[j] = sg[j] / n[j]; cb[j] = sb[j] / n[j] }
        }
        return IntArray(kk) { argb(255, cr[it].roundToInt(), cg[it].roundToInt(), cb[it].roundToInt()) }.distinct().toIntArray()
    }

    fun nearest(c: Int, palette: IntArray): Int {
        var best = palette[0]; var bd = Double.MAX_VALUE
        for (p in palette) {
            val d = dist((red(c) - red(p)).toDouble(), (green(c) - green(p)).toDouble(), (blue(c) - blue(p)).toDouble())
            if (d < bd) { bd = d; best = p }
        }
        return best
    }

    // ---------------------------------------------------------------- editing helpers (for the pixel editor)

    fun floodFill(g: PixelGrid, x: Int, y: Int, color: Int) {
        val target = g[x, y]; if (target == color) return
        val stack = ArrayDeque<Int>(); stack.add(y * g.width + x)
        while (stack.isNotEmpty()) {
            val i = stack.removeLast(); if (g.pixels[i] != target) continue
            g.pixels[i] = color
            val px = i % g.width; val py = i / g.width
            if (px > 0) stack.add(i - 1); if (px < g.width - 1) stack.add(i + 1)
            if (py > 0) stack.add(i - g.width); if (py < g.height - 1) stack.add(i + g.width)
        }
    }

    fun mirrorH(g: PixelGrid) = PixelGrid(g.width, g.height, IntArray(g.pixels.size) { g[g.width - 1 - it % g.width, it / g.width] })
    fun mirrorV(g: PixelGrid) = PixelGrid(g.width, g.height, IntArray(g.pixels.size) { g[it % g.width, g.height - 1 - it / g.width] })

    /** Crisp nearest-neighbour upscale (for PNG export / sharing). */
    fun upscale(g: PixelGrid, factor: Int): PixelGrid {
        val w = g.width * factor; val h = g.height * factor
        return PixelGrid(w, h, IntArray(w * h) { g[(it % w) / factor, (it / w) / factor] })
    }

    // ---------------------------------------------------------------- raw exports for LED matrix panels

    /** 16-bit RGB565, big-endian, row-major (HUB75 / ESP32 / Adafruit GFX style). Transparent = black. */
    fun toRgb565(g: PixelGrid): ByteArray {
        val out = ByteArray(g.pixels.size * 2)
        g.pixels.forEachIndexed { i, c ->
            val v = if (alpha(c) == 0) 0 else ((red(c) shr 3) shl 11) or ((green(c) shr 2) shl 5) or (blue(c) shr 3)
            out[2 * i] = (v shr 8).toByte(); out[2 * i + 1] = (v and 0xFF).toByte()
        }
        return out
    }

    /** 24-bit RGB888, row-major. */
    fun toRgb888(g: PixelGrid): ByteArray {
        val out = ByteArray(g.pixels.size * 3)
        g.pixels.forEachIndexed { i, c ->
            val k = if (alpha(c) == 0) 0 else c
            out[3 * i] = red(k).toByte(); out[3 * i + 1] = green(k).toByte(); out[3 * i + 2] = blue(k).toByte()
        }
        return out
    }

    /** C header for microcontroller projects: `const uint16_t name[] PROGMEM = {...}`. */
    fun toCHeader(g: PixelGrid, name: String = "tripgator_image"): String {
        val b = toRgb565(g)
        val words = (0 until g.pixels.size).map { "0x" + app.tripgator.core.protocol.hex(((b[2 * it].toInt() and 0xFF) shl 8) or (b[2 * it + 1].toInt() and 0xFF), 4) }
        return buildString {
            append("// ${g.width}x${g.height} RGB565, row-major. Made with TripGator.\n")
            append("#define ${name.uppercase()}_W ${g.width}\n#define ${name.uppercase()}_H ${g.height}\n")
            append("const uint16_t $name[] PROGMEM = {\n")
            words.chunked(g.width).forEach { append("  ").append(it.joinToString(", ")).append(",\n") }
            append("};\n")
        }
    }

    // ---------------------------------------------------------------- palettes & colour maths

    val RETRO16 = longArrayOf(
        0xFF000000, 0xFF1D2B53, 0xFF7E2553, 0xFF008751, 0xFFAB5236, 0xFF5F574F, 0xFFC2C3C7, 0xFFFFF1E8,
        0xFFFF004D, 0xFFFFA300, 0xFFFFEC27, 0xFF00E436, 0xFF29ADFF, 0xFF83769C, 0xFFFF77A8, 0xFFFFCCAA,
    ).map { it.toInt() }.toIntArray()
    val HANDHELD = longArrayOf(0xFF0F380F, 0xFF306230, 0xFF8BAC0F, 0xFF9BBC0F).map { it.toInt() }.toIntArray()
    private val BAYER = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

    fun alpha(c: Int) = (c ushr 24) and 0xFF
    fun red(c: Int) = (c shr 16) and 0xFF
    fun green(c: Int) = (c shr 8) and 0xFF
    fun blue(c: Int) = c and 0xFF
    fun argb(a: Int, r: Int, g: Int, b: Int) = (clamp(a) shl 24) or (clamp(r) shl 16) or (clamp(g) shl 8) or clamp(b)
    fun lum(c: Int) = (red(c) * 299 + green(c) * 587 + blue(c) * 114) / 1000
    private fun clamp(v: Int) = v.coerceIn(0, 255)
    private fun dist(dr: Double, dg: Double, db: Double) = 2 * dr * dr + 4 * dg * dg + 3 * db * db

    private fun rgbToHsl(r: Int, g: Int, b: Int): FloatArray {
        val rf = r / 255f; val gf = g / 255f; val bf = b / 255f
        val mx = maxOf(rf, gf, bf); val mn = minOf(rf, gf, bf); val l = (mx + mn) / 2
        if (mx == mn) return floatArrayOf(0f, 0f, l)
        val d = mx - mn
        val s = if (l > 0.5f) d / (2 - mx - mn) else d / (mx + mn)
        val h = when (mx) { rf -> (gf - bf) / d + (if (gf < bf) 6 else 0); gf -> (bf - rf) / d + 2; else -> (rf - gf) / d + 4 } / 6
        return floatArrayOf(h, s, l)
    }

    private fun hslToRgb(h: Float, s: Float, l: Float): Triple<Int, Int, Int> {
        if (s == 0f) { val v = (l * 255).roundToInt(); return Triple(v, v, v) }
        val q = if (l < 0.5f) l * (1 + s) else l + s - l * s; val p = 2 * l - q
        fun f(t0: Float): Int {
            var t = t0; if (t < 0) t += 1; if (t > 1) t -= 1
            val v = when { t < 1f / 6 -> p + (q - p) * 6 * t; t < 0.5f -> q; t < 2f / 3 -> p + (q - p) * (2f / 3 - t) * 6; else -> p }
            return (v * 255).roundToInt()
        }
        return Triple(f(h + 1f / 3), f(h), f(h - 1f / 3))
    }

}
