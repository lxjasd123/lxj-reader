package com.lxj.reader.engine.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF

/**
 * Computes the normalized [0..1] non-white ink bounding box of a rendered PDF thumbnail
 * so the reader can auto-crop excess margins on mobile phone screens.
 */
object AutoCropAnalyzer {
    private const val INK_LUMINANCE_THRESHOLD = 246
    private const val PADDING_FRACTION = 0.02f
    private const val MIN_CROP_SPAN = 0.25f

    fun computeNormalizedInkBounds(thumbnail: Bitmap): RectF {
        val w = thumbnail.width
        val h = thumbnail.height
        if (w <= 4 || h <= 4) return RectF(0f, 0f, 1f, 1f)

        val pixels = IntArray(w * h)
        thumbnail.getPixels(pixels, 0, w, 0, 0, w, h)

        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1

        for (y in 0 until h) {
            val rowOffset = y * w
            for (x in 0 until w) {
                val pixel = pixels[rowOffset + x]
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                val lum = (r * 299 + g * 587 + b * 114) / 1000
                if (lum < INK_LUMINANCE_THRESHOLD) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        // Blank page or no detected ink
        if (maxX < minX || maxY < minY) return RectF(0f, 0f, 1f, 1f)

        val left = (minX.toFloat() / w - PADDING_FRACTION).coerceAtLeast(0f)
        val top = (minY.toFloat() / h - PADDING_FRACTION).coerceAtLeast(0f)
        val right = ((maxX + 1).toFloat() / w + PADDING_FRACTION).coerceAtMost(1f)
        val bottom = ((maxY + 1).toFloat() / h + PADDING_FRACTION).coerceAtMost(1f)

        if (right - left < MIN_CROP_SPAN || bottom - top < MIN_CROP_SPAN) {
            return RectF(0f, 0f, 1f, 1f)
        }
        return RectF(left, top, right, bottom)
    }
}
