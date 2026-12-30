package cc.tpys

import java.io.File
import java.util.Locale

/** Brightness limits and pure pixel / naming helpers shared by UI, codecs and unit tests. */
object BrightnessAdjust {
    const val MIN = -60
    const val MAX = 60

    /** Single batch import cap for file browser "+" -> home (matches queue persistence capacity). */
    const val HOME_ADD_CAP = 2000

    /** Precomputed 256-entry lookup table for an offset so per-pixel math is just table lookups. */
    fun lut(offset: Int): IntArray {
        val v = offset.coerceIn(MIN, MAX)
        return IntArray(256) { i -> (i + v).coerceIn(0, 255) }
    }

    /**
     * Applies linear brightness to packed ARGB_8888 pixels in place.
     *
     * R, G and B channels shift by `offset` (clamped 0..255), alpha is untouched. Uses bit shifts
     * only so it is pure JVM and identical in arithmetic to the Rust core's `apply_brightness`.
     */
    fun applyToArgbInPlace(pixels: IntArray, offset: Int) {
        if (offset == 0) return
        val table = lut(offset)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = table[(c ushr 16) and 0xFF]
            val g = table[(c ushr 8) and 0xFF]
            val b = table[c and 0xFF]
            pixels[i] = (c and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
        }
    }

    private val ILLEGAL_CHARS = Regex("""[\\/:*?"<>|\r\n\t]""")

    /** Cleans a directory name so it can safely sit inside an output filename on Android and Windows. */
    fun cleanSegment(raw: String): String =
        raw.replace(ILLEGAL_CHARS, "_").trim().trimEnd('.').take(24)

    /**
     * Resolves names for files coming from the file browser.
     *
     * Files whose original filename is already used (case-insensitively) by `existingNames` or by
     * an earlier item in this batch get their direct parent folder name inserted before the
     * extension, e.g. `IMG_001-Camera.jpg`. If that still collides, `-2`, `-3`... are appended.
     * Non-colliding names are returned unchanged.
     */
    fun resolveSourceNames(files: List<File>, existingNames: Collection<String>): List<String> {
        val used = HashSet<String>()
        for (n in existingNames) used.add(n.lowercase(Locale.ROOT))
        val out = ArrayList<String>(files.size)
        for (f in files) {
            val orig = f.name
            var candidate = orig
            if (candidate.lowercase(Locale.ROOT) in used) {
                val ext = orig.substringAfterLast('.', "")
                val stem = orig.substringBeforeLast('.', orig)
                val parent = cleanSegment(f.parentFile?.name.orEmpty()).ifBlank { "src" }
                val maxStem = (100 - parent.length - 2).coerceAtLeast(8)
                val trimmedStem = stem.take(maxStem).trimEnd('.', ' ')
                val base = "$trimmedStem-$parent"
                candidate = if (ext.isEmpty()) base else "$base.$ext"
                var n = 2
                while (candidate.lowercase(Locale.ROOT) in used) {
                    candidate = if (ext.isEmpty()) "$base-$n" else "$base-$n.$ext"
                    n++
                }
            }
            used.add(candidate.lowercase(Locale.ROOT))
            out.add(candidate)
        }
        return out
    }
}


/** Formats a brightness offset with an explicit plus sign for positive values. */
fun fmtBrightness(value: Int): String = if (value > 0) "+$value" else value.toString()
