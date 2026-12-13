package com.menopreview.core

import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

data class ExifInfo(
    var make: String? = null,
    var model: String? = null,
    var lens: String? = null,
    var exposure: String? = null,
    var fnumber: String? = null,
    var iso: String? = null,
    var focal: String? = null,
    var exposureBias: String? = null,
    var datetime: String? = null,
    var width: Int? = null,
    var height: Int? = null,
    var orientation: Int? = null,
) {
    fun mergeMissing(o: ExifInfo?) {
        if (o == null) return
        if (make == null) make = o.make
        if (model == null) model = o.model
        if (lens == null) lens = o.lens
        if (exposure == null) exposure = o.exposure
        if (fnumber == null) fnumber = o.fnumber
        if (iso == null) iso = o.iso
        if (focal == null) focal = o.focal
        if (exposureBias == null) exposureBias = o.exposureBias
        if (datetime == null) datetime = o.datetime
        if (width == null) width = o.width
        if (height == null) height = o.height
        if (orientation == null) orientation = o.orientation
    }

    val isEmpty get() = make == null && model == null && exposure == null && iso == null

    fun toMap(): Map<String, Any?> = mapOf(
        "make" to make, "model" to model, "lens" to lens, "exposure" to exposure, "fnumber" to fnumber,
        "iso" to iso, "focal" to focal, "exposure_bias" to exposureBias, "datetime" to datetime,
        "width" to width, "height" to height, "orientation" to orientation,
    )
}

/** Minimal EXIF/TIFF reader: enough tags for the info panel, for JPEG, TIFF-based RAWs, CR3 and RAF. */
object Exif {
    private const val MAKE = 0x010F
    private const val MODEL = 0x0110
    private const val ORIENTATION = 0x0112
    private const val DATETIME = 0x0132
    private const val IMAGE_WIDTH = 0x0100
    private const val IMAGE_LENGTH = 0x0101
    private const val EXIF_IFD = 0x8769
    private const val EXPOSURE_TIME = 0x829A
    private const val FNUMBER = 0x829D
    private const val ISO = 0x8827
    private const val REC_EXPOSURE_INDEX = 0x8832
    private const val DATETIME_ORIGINAL = 0x9003
    private const val EXPOSURE_BIAS = 0x9204
    private const val FOCAL_LENGTH = 0x920A
    private const val PIXEL_X = 0xA002
    private const val PIXEL_Y = 0xA003
    private const val LENS_MODEL = 0xA434

    private fun u8(b: ByteBuffer, i: Int) = b.get(i).toInt() and 0xFF

    /** Reads EXIF from a whole file (JPEG, TIFF RAW, CR3, RAF). */
    fun fromFile(data: ByteBuffer): ExifInfo? {
        val n = data.limit()
        if (n < 16) return null
        return try {
            when {
                u8(data, 0) == 0xFF && u8(data, 1) == 0xD8 -> fromJpeg(data, 0, n)
                (u8(data, 0) == 'I'.code && u8(data, 1) == 'I'.code) || (u8(data, 0) == 'M'.code && u8(data, 1) == 'M'.code) ->
                    fromTiff(data, 0, n)
                ascii(data, 4, 4) == "ftyp" -> fromCr3(data)
                ascii(data, 0, 15) == "FUJIFILMCCD-RAW" -> {
                    val off = data.getInt(84)
                    if (off in 1 until n - 4) fromJpeg(data, off, n) else null
                }
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** EXIF inside a JPEG stream starting at [start]. */
    fun fromJpeg(data: ByteBuffer, start: Int, end: Int): ExifInfo? {
        var i = start + 2
        while (i + 4 <= end && u8(data, i) == 0xFF) {
            val m = u8(data, i + 1)
            if (m == 0xDA || m == 0xD9) break
            val len = (u8(data, i + 2) shl 8) or u8(data, i + 3)
            if (len < 2) break
            if (m == 0xE1 && len > 8 && ascii(data, i + 4, 4) == "Exif") {
                return try { fromTiff(data, i + 10, minOf(end, i + 2 + len)) } catch (e: Exception) { null }
            }
            i += 2 + len
        }
        return null
    }

    /** Canon CR3 stores EXIF as TIFF blobs inside CMT1 (IFD0) and CMT2 (Exif IFD) boxes. */
    private fun fromCr3(data: ByteBuffer): ExifInfo? {
        val head = minOf(data.limit(), 256 * 1024)
        val out = ExifInfo()
        var found = false
        for (tag in listOf("CMT1", "CMT2")) {
            val pos = find(data, head, tag) ?: continue
            if (pos < 4) continue
            val size = data.getInt(pos - 4) // big endian by default
            val start = pos + 4
            val end = minOf(pos - 4 + size, data.limit())
            if (end > start) {
                try {
                    out.mergeMissing(fromTiff(data, start, end))
                    found = true
                } catch (_: Exception) {
                }
            }
        }
        return if (found) out else null
    }

    private fun find(data: ByteBuffer, limit: Int, s: String): Int? {
        val b = s.toByteArray(Charsets.ISO_8859_1)
        outer@ for (i in 0..limit - b.size) {
            for (k in b.indices) if (data.get(i + k) != b[k]) continue@outer
            return i
        }
        return null
    }

    private fun ascii(data: ByteBuffer, off: Int, len: Int): String {
        if (off < 0 || off + len > data.limit()) return ""
        val sb = StringBuilder()
        for (k in 0 until len) sb.append(u8(data, off + k).toChar())
        return sb.toString()
    }

    private class Tiff(val d: ByteBuffer, val base: Int, val end: Int) {
        val le = u8(d, base) == 'I'.code
        fun u16(off: Int): Int {
            val a = u8(d, base + off)
            val b = u8(d, base + off + 1)
            return if (le) a or (b shl 8) else (a shl 8) or b
        }

        fun u32(off: Int): Long {
            val a = u16(off).toLong()
            val b = u16(off + 2).toLong()
            return if (le) a or (b shl 16) else (a shl 16) or b
        }

        fun valid(off: Long, len: Int) = off >= 0 && base + off + len <= end
    }

    private class Entry(val tag: Int, val type: Int, val count: Long, val valueOff: Int)

    /** Parse a TIFF structure at [base] (II/MM header) and collect the tags we care about. */
    fun fromTiff(d: ByteBuffer, base: Int, end: Int): ExifInfo? {
        val t = Tiff(d, base, end)
        if (!t.valid(0, 8)) return null
        val first = t.u32(4)
        val out = ExifInfo()
        val visited = HashSet<Long>()
        val raw = HashMap<Int, Entry>()
        fun readIfd(off: Long, depth: Int) {
            if (depth > 3 || !t.valid(off, 2) || !visited.add(off)) return
            val count = t.u16(off.toInt())
            if (count > 1000) return
            for (k in 0 until count) {
                val e = off.toInt() + 2 + k * 12
                if (!t.valid(e.toLong(), 12)) return
                val tag = t.u16(e)
                val type = t.u16(e + 2)
                val cnt = t.u32(e + 4)
                val size = typeSize(type) * cnt
                val valueOff = if (size <= 4) e + 8 else t.u32(e + 8).toInt()
                if (tag == EXIF_IFD) {
                    readIfd(t.u32(e + 8), depth + 1)
                } else if (!raw.containsKey(tag)) {
                    raw[tag] = Entry(tag, type, cnt, valueOff)
                }
            }
        }
        readIfd(first, 0)

        fun str(tag: Int): String? {
            val e = raw[tag] ?: return null
            if (e.type != 2 || e.count <= 0 || e.count > 512 || !t.valid(e.valueOff.toLong(), e.count.toInt())) return null
            val sb = StringBuilder()
            for (k in 0 until e.count.toInt()) {
                val c = u8(d, base + e.valueOff + k)
                if (c == 0) break
                sb.append(c.toChar())
            }
            return sb.toString().trim().ifEmpty { null }
        }

        fun uint(tag: Int): Long? {
            val e = raw[tag] ?: return null
            if (e.count < 1) return null
            return when (e.type) {
                3 -> if (t.valid(e.valueOff.toLong(), 2)) t.u16(e.valueOff).toLong() else null
                4, 9 -> if (t.valid(e.valueOff.toLong(), 4)) t.u32(e.valueOff) else null
                1, 7 -> if (t.valid(e.valueOff.toLong(), 1)) u8(d, base + e.valueOff).toLong() else null
                else -> null
            }
        }

        fun rational(tag: Int): Double? {
            val e = raw[tag] ?: return null
            if ((e.type != 5 && e.type != 10) || e.count < 1 || !t.valid(e.valueOff.toLong(), 8)) return null
            var num = t.u32(e.valueOff)
            var den = t.u32(e.valueOff + 4)
            if (e.type == 10) {
                num = num.toInt().toLong()
                den = den.toInt().toLong()
            }
            if (den == 0L) return null
            return num.toDouble() / den.toDouble()
        }

        out.make = str(MAKE)
        out.model = str(MODEL)
        out.lens = str(LENS_MODEL)
        out.datetime = str(DATETIME_ORIGINAL) ?: str(DATETIME)
        out.orientation = uint(ORIENTATION)?.toInt()
        out.width = (uint(PIXEL_X) ?: uint(IMAGE_WIDTH))?.toInt()
        out.height = (uint(PIXEL_Y) ?: uint(IMAGE_LENGTH))?.toInt()
        rational(EXPOSURE_TIME)?.let { v ->
            if (v > 0) out.exposure = if (v >= 1.0) "${trim(v)}s" else "1/${(1.0 / v).roundToLong()}s"
        }
        rational(FNUMBER)?.let { if (it > 0) out.fnumber = "f/${trim(it)}" }
        rational(FOCAL_LENGTH)?.let { if (it > 0) out.focal = "${trim(it)} mm" }
        rational(EXPOSURE_BIAS)?.let { v ->
            out.exposureBias = if (abs(v) < 0.05) "0 EV" else String.format(Locale.US, "%+.1f EV", v)
        }
        var iso = uint(ISO)
        if (iso == null || iso == 0L || iso == 65535L) iso = uint(REC_EXPOSURE_INDEX) ?: iso
        out.iso = iso?.takeIf { it > 0 }?.toString()
        return out
    }

    private fun typeSize(type: Int): Long = when (type) {
        1, 2, 6, 7 -> 1
        3, 8 -> 2
        4, 9, 11 -> 4
        5, 10, 12 -> 8
        else -> 1
    }

    private fun trim(v: Double): String {
        val s = String.format(Locale.US, "%.1f", v)
        return if (s.endsWith(".0")) s.dropLast(2) else s
    }
}
