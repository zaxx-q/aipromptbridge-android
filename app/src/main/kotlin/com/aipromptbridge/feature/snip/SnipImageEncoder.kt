package com.aipromptbridge.feature.snip

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.aipromptbridge.core.snip.PixelRect
import com.aipromptbridge.core.snip.PixelSize
import com.aipromptbridge.core.snip.SnipImageFormat
import com.aipromptbridge.core.snip.SnipImageSizing
import com.aipromptbridge.core.snip.SnipPayloadInfo
import java.io.ByteArrayOutputStream
import java.util.Base64

/** What is uploaded for a Snip: the encoded image (base64, as the providers want it) and a description of it. */
class SnipPayload(val mimeType: String, val base64: String, val info: SnipPayloadInfo)

/** The upload plus the bitmap it was made from. The sheet shows [preview], so the thumbnail is what the model sees. */
class EncodedSnip(val payload: SnipPayload, val preview: Bitmap)

/**
 * Turns a selected region of the screenshot into the upload: crop, shrink if large, encode.
 * The decisions (target size, resize steps, PNG vs JPEG) are made by [SnipImageSizing] in :core and are unit-tested there;
 * this class only carries them out on bitmaps. CPU-heavy: call it off the main thread.
 */
object SnipImageEncoder {
    /** Bilinear sampling. It does not pre-filter, which is why [SnipImageSizing.shrinkSteps] limits every step. */
    private val scalePaint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun encode(screenshot: Bitmap, rect: PixelRect): EncodedSnip {
        val selected = PixelSize(rect.width, rect.height)
        val preview = cropAndShrink(screenshot, rect, selected, SnipImageSizing.fit(selected))

        val png = compress(preview, Bitmap.CompressFormat.PNG, quality = 100)
        var format = SnipImageFormat.PNG
        var bytes = png
        if (SnipImageSizing.needsJpegTrial(png.size)) {
            val jpeg = compress(preview, Bitmap.CompressFormat.JPEG, SnipImageSizing.JPEG_QUALITY)
            if (SnipImageSizing.pickFormat(png.size, jpeg.size) == SnipImageFormat.JPEG) {
                format = SnipImageFormat.JPEG
                bytes = jpeg
            }
        }

        val info = SnipPayloadInfo(format, PixelSize(preview.width, preview.height), selected, bytes.size)
        return EncodedSnip(SnipPayload(format.mimeType, Base64.getEncoder().encodeToString(bytes), info), preview)
    }

    /**
     * Crops [rect] out of [source] and shrinks it to [target], through as few intermediate bitmaps as the step limit allows.
     * Drawing from a source rectangle straight into the first (smaller) bitmap means the full-size crop is never materialised.
     * With nothing to shrink it is a plain crop. [source] is never recycled here; intermediates always are.
     */
    private fun cropAndShrink(source: Bitmap, rect: PixelRect, selected: PixelSize, target: PixelSize): Bitmap {
        val steps = SnipImageSizing.shrinkSteps(selected, target)
        if (steps.isEmpty()) return Bitmap.createBitmap(source, rect.left, rect.top, rect.width, rect.height)

        var current = source
        var from = Rect(rect.left, rect.top, rect.right, rect.bottom)
        for (step in steps) {
            val next = Bitmap.createBitmap(step.width, step.height, Bitmap.Config.ARGB_8888)
            Canvas(next).drawBitmap(current, from, Rect(0, 0, step.width, step.height), scalePaint)
            if (current !== source) current.recycle()
            current = next
            from = Rect(0, 0, step.width, step.height)
        }
        return current
    }

    private fun compress(bitmap: Bitmap, format: Bitmap.CompressFormat, quality: Int): ByteArray =
        ByteArrayOutputStream().also { bitmap.compress(format, quality, it) }.toByteArray()
}
