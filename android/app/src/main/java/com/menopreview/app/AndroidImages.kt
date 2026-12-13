package com.menopreview.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import com.menopreview.core.ImageOps
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Thumbnails with Android's Bitmap APIs. Decodes with subsampling, so even 45 MP JPEGs stay cheap. */
object AndroidImages : ImageOps {
    override fun makeThumbnail(jpeg: File, orientation: Int, out: File, maxEdge: Int) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(jpeg.absolutePath, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) throw IOException("JPEG tidak bisa dibaca")
        var sample = 1
        while (maxOf(w, h) / (sample * 2) >= maxEdge) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val src = BitmapFactory.decodeFile(jpeg.absolutePath, opts) ?: throw IOException("JPEG tidak bisa didecode")
        val scale = minOf(1f, maxEdge.toFloat() / maxOf(src.width, src.height))
        val m = Matrix()
        when (orientation) {
            2 -> m.setScale(-1f, 1f)
            3 -> m.setRotate(180f)
            4 -> { m.setRotate(180f); m.postScale(-1f, 1f) }
            5 -> { m.setRotate(90f); m.postScale(-1f, 1f) }
            6 -> m.setRotate(90f)
            7 -> { m.setRotate(-90f); m.postScale(-1f, 1f) }
            8 -> m.setRotate(-90f)
        }
        m.postScale(scale, scale)
        val dst = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        try {
            FileOutputStream(out).use { dst.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        } finally {
            if (dst !== src) dst.recycle()
            src.recycle()
        }
    }
}
