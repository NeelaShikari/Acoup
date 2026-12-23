package acoup

import android.graphics.*
import java.io.ByteArrayOutputStream

object StripCodec {
    private fun compressed(tile: Bitmap, quality: Int): ByteArray {
        val bytes = ByteArrayOutputStream()
        check(tile.compress(Bitmap.CompressFormat.JPEG,quality,bytes))
        return bytes.toByteArray()
    }

    // Compare decoded RGB error against the source, including the padded last strip.
    private fun error(source: Bitmap, bytes: ByteArray): Long {
        val decoded = BitmapFactory.decodeByteArray(bytes,0,bytes.size)
            ?: error("Cannot decode encoded strip")
        try {
            check(decoded.width==source.width && decoded.height==source.height)
            val count = source.width*source.height
            val a = IntArray(count)
            val b = IntArray(count)
            source.getPixels(a,0,source.width,0,0,source.width,source.height)
            decoded.getPixels(b,0,source.width,0,0,source.width,source.height)
            var total = 0L
            for (i in a.indices) for (shift in 0..16 step 8) {
                val delta = ((a[i] ushr shift) and 255)-((b[i] ushr shift) and 255)
                total += delta*delta
            }
            return total
        } finally {
            decoded.recycle()
        }
    }

    private class Candidate(val quality: Int) {
        val strips = mutableListOf<ByteArray>()
        var error = 0L
        var eligible = true
    }

    fun encode(bitmap: Bitmap, adaptive: Boolean = true): Digital.Frame {
        val size = Scan.Size(bitmap.width, bitmap.height)
        val tile = Bitmap.createBitmap(size.width, Digital.ROWS, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(tile)
        val baseline = mutableListOf<ByteArray>()
        val candidates = if (adaptive) CompressionPolicy.qualities.map(::Candidate) else emptyList()
        var baselineError = 0L
        try {
            for (y in 0 until size.height step Digital.ROWS) {
                canvas.drawColor(Color.BLACK)
                canvas.drawBitmap(bitmap,0f,-y.toFloat(),null)
                val jpeg = compressed(tile,85)
                baseline.add(jpeg)
                if (candidates.none { it.eligible }) continue
                val reference = try {
                    error(tile,jpeg)
                } catch (_: RuntimeException) {
                    candidates.forEach { it.eligible = false }
                    continue
                }
                baselineError += reference
                for (candidate in candidates) if (candidate.eligible) {
                    try {
                        val bytes = compressed(tile,candidate.quality)
                        val measured = error(tile,bytes)
                        // Avoid a visibly worse individual strip even if the average is good.
                        candidate.eligible = CompressionPolicy.stripFits(reference,measured,size.width*Digital.ROWS)
                        candidate.error += measured
                        candidate.strips.add(bytes)
                    } catch (_: RuntimeException) {
                        candidate.eligible = false
                    }
                }
            }
        } finally {
            tile.recycle()
        }
        val original = Digital.pack(size,baseline)
        var best = original
        var bestBytes = original.packets.sumOf { it.data.size }
        for (candidate in candidates) if (candidate.eligible) {
            val frame = try {
                Digital.pack(size,candidate.strips)
            } catch (_: IllegalArgumentException) {
                continue
            }
            val savings = CompressionPolicy.savings(baselineError,candidate.error,
                size.width*size.height,original,frame)
            val bytes = frame.packets.sumOf { it.data.size }
            if (savings>0 && bytes<bestBytes) {
                best = frame.copy(quality=candidate.quality,savingsPercent=savings)
                bestBytes = bytes
            }
        }
        return best
    }

    fun decode(size: Scan.Size, y: Int, bytes: ByteArray): IntArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        if (bounds.outMimeType != "image/jpeg" || bounds.outWidth != size.width ||
            bounds.outHeight != Digital.ROWS) return null
        val tile = BitmapFactory.decodeByteArray(bytes,0,bytes.size) ?: return null
        val rows = minOf(Digital.ROWS, size.height-y)
        return try {
            IntArray(rows*size.width).also {
                tile.getPixels(it,0,size.width,0,0,size.width,rows)
            }
        } finally {
            tile.recycle()
        }
    }
}
