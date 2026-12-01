package com.aipromptbridge.core.snip

import kotlin.math.max
import kotlin.math.roundToInt

/** Width x height in pixels, both at least 1. Android-free so the sizing maths is unit-testable. */
data class PixelSize(val width: Int, val height: Int) {
    init {
        require(width > 0 && height > 0) { "size must be positive: ${width}x$height" }
    }

    val longEdge: Int get() = max(width, height)
}

/** The encodings a Snip upload can use. [mimeType] goes on the wire; [label] is what the sheet shows the user. */
enum class SnipImageFormat(val mimeType: String, val label: String) {
    PNG("image/png", "PNG"),
    JPEG("image/jpeg", "JPEG"),
}

/**
 * How big a Snip crop is when it is sent, and in which encoding. Every number here comes from a measurement or a provider
 * document, recorded in `docs/SNIP_IMAGE_PIPELINE.md` (script: `tools/snip-encoding/measure.py`); change a constant only
 * together with that document.
 *
 * The Android side (`SnipImageEncoder` in :app) only executes this plan: it resizes along [shrinkSteps] and calls
 * `Bitmap.compress`. Nothing in here touches a bitmap.
 */
object SnipImageSizing {
    /**
     * Longest side, in pixels, of an uploaded crop. Larger crops (a full-screen capture is 2400-3200 px tall) are shrunk.
     *
     * Why 1568:
     *  - Anthropic documents 1,568 px as the long edge beyond which standard-tier Claude models downscale the image anyway,
     *    so for them nothing is lost; OpenAI and Gemini fit their own, larger budgets.
     *  - Measured legibility (Tesseract as proxy, text 9-14 dp at 3x density): no errors down to a 1024 px cap, first errors
     *    at 768, broken at 512. A full-screen phone crop at 1568 is a 0.49 scale, about 2x above where the smallest text first fails.
     *  - Cost: a text-heavy full-screen crop is about 30% smaller than at 2048 and 50% smaller than at 2576; photo-heavy
     *    ones shrink with the pixel count.
     * Raise it (2048, 2576) only if most requests go to models that read more than 1,568 px and detail matters more than speed.
     */
    const val MAX_LONG_EDGE_PX = 1568

    /**
     * The most a single resize step may shrink by. Android's `createScaledBitmap(filter = true)` is plain bilinear with no
     * pre-filtering, so it skips source pixels when shrinking a lot. Measured on 9-11 dp text (character error rate): one
     * step is clean at 2x (0.000), starts to err at 3x (0.004-0.017) and breaks at 4x (0.05-0.40), while stepping with this
     * rule stays close to a proper filter at 3x and 4x (0.001-0.054). 2.5 sits between "measured clean" and "measured
     * slightly off". The usual full-screen phone crop (1.5-2x) is one step.
     *
     * Limit: at 5x the rule no longer helps (0.32-0.70, a proper filter gets 0.05-0.26). That is a 7,840 px source for the
     * default cap, larger than any phone or tablet screen; selections that big are not expected.
     */
    const val MAX_SINGLE_STEP_RATIO = 2.5

    /**
     * A PNG above this many bytes is also tried as JPEG. Lossless PNG is the default (universal, exact text); it only gets
     * big for photographic content: measured, text-heavy full-screen crops at the cap were 340-430 KB while a photo plus
     * caption was 1.5 MB. 768 KiB is 1.8x the largest text-only case, so text never takes the JPEG path.
     */
    const val PNG_BUDGET_BYTES = 768 * 1024

    /**
     * JPEG quality for the fallback. 90 keeps photographic payloads about 9x smaller than PNG (167 KB vs 1.5 MB measured).
     * The OCR proxy could not tell qualities 30-95 apart on clean text, so this is a conventional, conservative value
     * (Anthropic warns that heavy JPEG compression makes text hard to read), not a measured optimum.
     */
    const val JPEG_QUALITY = 90

    /**
     * The size to upload for a crop of [source]: unchanged when it fits, otherwise scaled so the longer side equals
     * [maxLongEdge] with the aspect ratio kept. Never enlarges; never returns a side below 1 px.
     */
    fun fit(source: PixelSize, maxLongEdge: Int = MAX_LONG_EDGE_PX): PixelSize {
        require(maxLongEdge >= 1) { "maxLongEdge must be positive" }
        if (source.longEdge <= maxLongEdge) return source
        fun scaled(side: Int): Int = max(1, (side.toLong() * maxLongEdge / source.longEdge.toDouble()).roundToInt())
        return if (source.width >= source.height) PixelSize(maxLongEdge, scaled(source.height))
        else PixelSize(scaled(source.width), maxLongEdge)
    }

    /**
     * The sizes to resize through, in order, to get from [source] to [target] without any step shrinking by more than
     * [maxStepRatio]. The last element is always [target]; empty when nothing needs resizing (same size).
     */
    fun shrinkSteps(source: PixelSize, target: PixelSize, maxStepRatio: Double = MAX_SINGLE_STEP_RATIO): List<PixelSize> {
        require(maxStepRatio > 1.0) { "maxStepRatio must be above 1" }
        require(target.width <= source.width && target.height <= source.height) { "can only shrink: $source -> $target" }
        if (source == target) return emptyList()
        val steps = ArrayList<PixelSize>()
        var current = source
        while (ratio(current, target) > maxStepRatio) {
            current = PixelSize(max(target.width, ceilHalf(current.width)), max(target.height, ceilHalf(current.height)))
            steps += current
        }
        steps += target
        return steps
    }

    /** True when the PNG is big enough that a JPEG encoding is worth trying too. */
    fun needsJpegTrial(pngBytes: Int, budget: Int = PNG_BUDGET_BYTES): Boolean = pngBytes > budget

    /** The smaller of the two wins; a tie keeps the lossless PNG. */
    fun pickFormat(pngBytes: Int, jpegBytes: Int): SnipImageFormat =
        if (jpegBytes < pngBytes) SnipImageFormat.JPEG else SnipImageFormat.PNG

    private fun ratio(from: PixelSize, to: PixelSize): Double =
        max(from.width.toDouble() / to.width, from.height.toDouble() / to.height)

    private fun ceilHalf(value: Int): Int = (value + 1) / 2
}

/** What was actually uploaded for a Snip. Drives the sheet's header label and the debug-build log line. */
data class SnipPayloadInfo(
    val format: SnipImageFormat,
    /** Pixel size of the uploaded image. */
    val sent: PixelSize,
    /** Pixel size of the region the user selected, before any shrinking. */
    val selected: PixelSize,
    /** Encoded size, before base64. */
    val bytes: Int,
) {
    val wasShrunk: Boolean get() = sent != selected

    /** Header text for the sheet. Says what is true: the format and size that go out, and the original size when it was shrunk. */
    fun label(): String {
        val base = "${sent.width} × ${sent.height} · ${format.label}"
        return if (wasShrunk) "$base (from ${selected.width} × ${selected.height})" else base
    }

    /**
     * One line for debug builds: sizes and byte counts only, never pixels or text.
     * Base64 inflates the encoded bytes by 4/3 (rounded up to a multiple of 4), which is what the request body carries.
     */
    fun debugLine(): String {
        val base64 = (bytes + 2) / 3 * 4
        val shrunk = if (wasShrunk) " (selected ${selected.width}x${selected.height})" else ""
        return "Snip payload: ${format.label} ${sent.width}x${sent.height}$shrunk, ${kb(bytes)} encoded, ${kb(base64)} in the request"
    }

    private fun kb(n: Int): String = "${(n + 512) / 1024} KB"
}
