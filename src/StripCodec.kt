package acoup

import android.graphics.*
import java.io.ByteArrayOutputStream

object StripCodec {
    fun encode(bitmap: Bitmap): Digital.Frame {
        val size = Scan.Size(bitmap.width, bitmap.height)
        val tile = Bitmap.createBitmap(size.width, Digital.ROWS, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(tile)
        val bytes = ByteArrayOutputStream()
        val strips = (0 until size.height step Digital.ROWS).map { y ->
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(bitmap, 0f, -y.toFloat(), null)
            bytes.reset()
            check(tile.compress(Bitmap.CompressFormat.JPEG,85,bytes))
            bytes.toByteArray()
        }
        return Digital.pack(size,strips)
    }

    fun decode(size: Scan.Size, y: Int, bytes: ByteArray): IntArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        if (bounds.outMimeType != "image/jpeg" || bounds.outWidth != size.width ||
            bounds.outHeight != Digital.ROWS) return null
        val tile = BitmapFactory.decodeByteArray(bytes,0,bytes.size) ?: return null
        val rows = minOf(Digital.ROWS, size.height-y)
        return IntArray(rows*size.width).also {
            tile.getPixels(it,0,size.width,0,0,size.width,rows)
        }
    }
}
