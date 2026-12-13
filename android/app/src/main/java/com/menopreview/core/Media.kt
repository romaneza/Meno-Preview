package com.menopreview.core

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

enum class Kind(val js: String) { JPEG("jpeg"), RAW("raw"), HEIF("heif"), OTHER("other") }

/** File classification, embedded-JPEG extraction from RAW files and JPEG helpers. */
object Media {
    val RAW_EXTS = setOf(
        "cr2", "cr3", "crw", "nef", "nrw", "arw", "srf", "sr2", "rw2", "raw", "orf", "raf", "dng", "pef", "srw",
    )

    fun classify(name: String): Kind {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            ext == "jpg" || ext == "jpeg" || ext == "jpe" -> Kind.JPEG
            ext == "heif" || ext == "heic" || ext == "hif" -> Kind.HEIF
            ext in RAW_EXTS -> Kind.RAW
            else -> Kind.OTHER
        }
    }

    /** True when a JPEG file ends with the EOI marker (FF D9), ignoring trailing zero padding. */
    fun jpegLooksComplete(f: File): Boolean {
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val len = raf.length()
                if (len < 4) return false
                val tail = minOf(len, 4096L).toInt()
                raf.seek(len - tail)
                val buf = ByteArray(tail)
                raf.readFully(buf)
                var end = buf.size
                while (end > 0 && buf[end - 1].toInt() == 0) end--
                end >= 2 && (buf[end - 2].toInt() and 0xFF) == 0xFF && (buf[end - 1].toInt() and 0xFF) == 0xD9
            }
        } catch (e: Exception) {
            false
        }
    }

    /** Memory-maps a whole file read-only (cheap even for 80 MB RAW files). */
    fun map(f: File): ByteBuffer = RandomAccessFile(f, "r").use { raf ->
        raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length())
    }

    private fun u8(b: ByteBuffer, i: Int) = b.get(i).toInt() and 0xFF
    private fun u16be(b: ByteBuffer, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)

    class JpegSpan(val start: Int, val end: Int, val width: Int, val height: Int) {
        val length get() = end - start
    }

    /**
     * Parse a JPEG stream starting at [start] (which must point at FF D8).
     * Returns the span (end exclusive) and size when a complete frame is found.
     */
    fun parseJpegAt(data: ByteBuffer, start: Int): JpegSpan? {
        val n = data.limit()
        var i = start + 2
        var w = 0
        var h = 0
        var haveDims = false
        while (true) {
            if (i >= n || u8(data, i) != 0xFF) return null
            while (i < n && u8(data, i) == 0xFF) i++
            if (i >= n) return null
            val marker = u8(data, i)
            i++
            when {
                marker == 0xD9 -> return if (haveDims) JpegSpan(start, i, w, h) else null
                marker in 0xD0..0xD7 || marker == 0x01 -> continue
                marker == 0xDA -> {
                    if (i + 2 > n) return null
                    i += u16be(data, i)
                    // entropy-coded data: scan for a marker that is not stuffing or RST
                    while (true) {
                        if (i + 1 >= n) return null
                        if (u8(data, i) == 0xFF) {
                            val m = u8(data, i + 1)
                            if (m == 0x00 || m in 0xD0..0xD7) {
                                i += 2
                                continue
                            }
                            if (m == 0xFF) {
                                i += 1
                                continue
                            }
                            break
                        }
                        i++
                    }
                }
                else -> {
                    if (i + 2 > n) return null
                    val len = u16be(data, i)
                    if (len < 2) return null
                    val sof = marker in 0xC0..0xC3 || marker in 0xC5..0xC7 || marker in 0xC9..0xCB || marker in 0xCD..0xCF
                    if (sof && i + 7 <= n && !haveDims) {
                        h = u16be(data, i + 3)
                        w = u16be(data, i + 5)
                        haveDims = true
                    }
                    i += len
                }
            }
        }
    }

    /**
     * Find the largest embedded JPEG inside a RAW (or any) file. Works for CR2, CR3, NEF, ARW,
     * RW2, ORF, RAF, DNG and others, since all of them embed at least one JPEG preview.
     */
    fun extractLargestJpeg(data: ByteBuffer): JpegSpan? {
        var best: JpegSpan? = null
        var bestArea = 0L
        val n = data.limit()
        var i = 0
        while (i + 3 < n) {
            if (u8(data, i) != 0xFF) {
                i++
                continue
            }
            if (u8(data, i + 1) == 0xD8 && u8(data, i + 2) == 0xFF) {
                val span = parseJpegAt(data, i)
                if (span != null) {
                    val area = span.width.toLong() * span.height.toLong()
                    if (area > 0 && area > bestArea) {
                        best = span
                        bestArea = area
                    }
                    i = span.end
                    continue
                }
            }
            i++
        }
        return best
    }

    fun copyOut(data: ByteBuffer, span: JpegSpan): ByteArray {
        val out = ByteArray(span.length)
        val dup = data.duplicate()
        dup.position(span.start)
        dup.get(out)
        return out
    }

    /**
     * Returns a copy of [jpeg] whose EXIF block holds only the given orientation, so viewers that honour
     * EXIF orientation (the WebView does) show RAW previews the right way up without re-encoding.
     */
    fun withOrientation(jpeg: ByteArray, orientation: Int): ByteArray {
        if (orientation <= 1 || orientation > 8 || jpeg.size < 4) return jpeg
        // Minimal APP1: "Exif\0\0" + TIFF(II) with one IFD entry (Orientation, SHORT, 1).
        val tiff = ByteBuffer.allocate(8 + 2 + 12 + 4).order(ByteOrder.LITTLE_ENDIAN)
        tiff.put('I'.code.toByte()).put('I'.code.toByte()).putShort(42).putInt(8)
        tiff.putShort(1)
        tiff.putShort(0x0112).putShort(3).putInt(1).putShort(orientation.toShort()).putShort(0)
        tiff.putInt(0)
        val payload = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + tiff.array()
        val seg = ByteArray(4 + payload.size)
        seg[0] = 0xFF.toByte(); seg[1] = 0xE1.toByte()
        val l = payload.size + 2
        seg[2] = (l shr 8).toByte(); seg[3] = l.toByte()
        System.arraycopy(payload, 0, seg, 4, payload.size)

        // Copy SOI, drop existing APP1/Exif segments, insert ours.
        val out = java.io.ByteArrayOutputStream(jpeg.size + seg.size)
        out.write(jpeg, 0, 2)
        out.write(seg)
        var i = 2
        val b = ByteBuffer.wrap(jpeg)
        while (i + 4 <= jpeg.size && u8(b, i) == 0xFF) {
            val m = u8(b, i + 1)
            if (m == 0xDA || m == 0xD9 || m in 0xD0..0xD7 || m == 0x01) break
            val len = u16be(b, i + 2)
            if (len < 2 || i + 2 + len > jpeg.size) break
            val isExif = m == 0xE1 && len >= 8 && String(jpeg, i + 4, 4, Charsets.ISO_8859_1) == "Exif"
            if (!isExif) out.write(jpeg, i, 2 + len)
            i += 2 + len
        }
        out.write(jpeg, i, jpeg.size - i)
        return out.toByteArray()
    }

    fun globMatch(pattern: String, name: String): Boolean {
        val p = pattern.lowercase()
        val n = name.lowercase()
        var pi = 0
        var ni = 0
        var star = -1
        var mark = 0
        while (ni < n.length) {
            if (pi < p.length && (p[pi] == '?' || p[pi] == n[ni])) {
                pi++; ni++
            } else if (pi < p.length && p[pi] == '*') {
                star = pi; mark = ni; pi++
            } else if (star >= 0) {
                pi = star + 1; mark++; ni = mark
            } else {
                return false
            }
        }
        while (pi < p.length && p[pi] == '*') pi++
        return pi == p.length
    }
}
