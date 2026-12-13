package com.menopreview.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class CoreTest {
    /** Smallest valid baseline JPEG-like stream: SOI, SOF0 (w x h), SOS, data, EOI. */
    private fun fakeJpeg(w: Int, h: Int, body: Int = 50): ByteArray {
        val sof = byteArrayOf(0xFF.toByte(), 0xC0.toByte(), 0, 11, 8, (h shr 8).toByte(), h.toByte(), (w shr 8).toByte(), w.toByte(), 1, 1, 0x11, 0)
        val sos = byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0, 8, 1, 1, 0, 0, 0x3F, 0)
        return byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + sof + sos + ByteArray(body) { 0x55 } + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
    }

    @Test fun findsLargestEmbeddedJpeg() {
        val small = fakeJpeg(16, 8)
        val big = fakeJpeg(64, 48)
        val blob = "II*\u0000garbage".toByteArray() + byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1) + small + ByteArray(100) + big + "trailer".toByteArray()
        val span = Media.extractLargestJpeg(ByteBuffer.wrap(blob))
        assertNotNull(span)
        assertEquals(64, span!!.width)
        assertTrue(Media.copyOut(ByteBuffer.wrap(blob), span).contentEquals(big))
    }

    @Test fun orientationTagIsReadBack() {
        val j = Media.withOrientation(fakeJpeg(10, 10), 6)
        val info = Exif.fromJpeg(ByteBuffer.wrap(j), 0, j.size)
        assertEquals(6, info?.orientation)
    }

    @Test fun classifyAndGlob() {
        assertEquals(Kind.RAW, Media.classify("A.CR3"))
        assertEquals(Kind.JPEG, Media.classify("x.JPG"))
        assertEquals(Kind.HEIF, Media.classify("x.hif"))
        assertEquals(Kind.OTHER, Media.classify("x.mov"))
        assertTrue(Media.globMatch("IMG_0001*", "img_0001.JPG"))
        assertFalse(Media.globMatch("IMG_0001*", "IMG_0002.JPG"))
    }

    @Test fun jsonRoundTrip() {
        val m = Json.decode(Json.encode(mapOf("a" to 1, "b" to "x\"y\n", "c" to listOf(true, null)))) as Map<*, *>
        assertEquals(1L, m["a"])
        assertEquals("x\"y\n", m["b"])
        assertEquals(listOf(true, null), m["c"])
    }
}
