package acoup

import kotlin.math.*

/** Mono 48 kHz. Each independently addressed row contains Y, then half-width Cb and Cr. */
object Scan {
    const val WIDTH = 128
    const val HEIGHT = 96
    const val RATE = 48000
    private const val SYNC = 960
    private const val BIT = 240
    private const val LEGACY_BITS = 12
    private const val SIZE_BITS = 30
    private const val CELL = 84
    private const val MAX_ROW = SYNC + 31 * BIT + 192 * 2 * CELL
    data class Size(val width: Int, val height: Int) {
        init {
            require(width in 2..192 && height in 2..192 && width%2 == 0 && height%2 == 0)
        }
        val bits get() = if (width == WIDTH && height == HEIGHT) LEGACY_BITS else SIZE_BITS
        val samples get() = SYNC + (bits+1)*BIT + width*2*CELL
        val seconds get() = ceil(samples.toDouble()*height/RATE + .35).toInt()
        fun rowAt(i: Int) = i % (height/2)*2 + i/(height/2)
    }
    val legacy = Size(WIDTH, HEIGHT)

    fun fit(w: Int, h: Int, limit: Int): Size {
        // Bound pixel count for square and portrait inputs as well.
        val scale = min(limit.toDouble()/max(w,h), sqrt(limit*limit*.75/(w.toDouble()*h)))
        fun even(n: Int) = (n*scale/2).roundToInt().coerceIn(1,96)*2
        return Size(even(w), even(h))
    }

    // Protect dimensions and row number together with CRC-8 (polynomial 0x07).
    private fun packet(size: Size, y: Int): Int {
        val data = (size.width/2 shl 15) or (size.height/2 shl 8) or y
        var crc = data shl 8
        for (i in 29 downTo 8) if (crc and (1 shl i) != 0) crc = crc xor (0x107 shl (i-8))
        return (data shl 8) or crc
    }
    private const val STEP = 2 * PI / RATE

    fun rowAt(index: Int) = legacy.rowAt(index)

    // Seven address bits with a five-bit polynomial checksum.
    private fun address(y: Int): Int {
        var value = y shl 5
        for (i in 11 downTo 5) {
            if (value and (1 shl i) != 0) value = value xor (0x25 shl (i - 5))
        }
        return (y shl 5) or value
    }

    fun encode(y: Int, pixels: IntArray, size: Size = legacy): ShortArray {
        val width = size.width
        val pcm = ShortArray(size.samples)
        var cursor = 0
        var phase = 0.0
        fun tone(hz: Double, length: Int) {
            repeat(length) {
                pcm[cursor++] = (18000 * sin(phase)).toInt().toShort()
                phase = (phase + STEP * hz) % (2 * PI)
            }
        }
        tone(1000.0, SYNC)
        tone(if (size == legacy) 2000.0 else 3000.0, BIT)
        val code = if (size == legacy) address(y) else packet(size,y)
        for (i in size.bits-1 downTo 0) tone(if (code and (1 shl i) == 0) 2000.0 else 3000.0, BIT)

        val values = components(y,pixels,width)
        for (v in values) tone(2200 + v.coerceIn(0.0, 255.0) * 2000 / 255, CELL)
        return pcm
    }

    class Decoder(private val onLine: (Size, Int, IntArray) -> Unit) {
        private val buffer = ShortArray(MAX_ROW * 2)
        private var size = 0
        private var cursor = 0
        var syncCount = 0
            private set
        private var inSync = false

        fun feed(samples: ShortArray, count: Int) {
            var offset = 0
            while (offset < count) {
                val n = min(count - offset, buffer.size - size)
                samples.copyInto(buffer, size, offset, offset + n)
                size += n
                offset += n
                process()
                if (cursor > MAX_ROW / 2) {
                    buffer.copyInto(buffer, 0, cursor, size)
                    size -= cursor
                    cursor = 0
                }
            }
        }

        // Normalized single-frequency power via Goertzel.
        private fun power(start: Int, length: Int, hz: Int): Double {
            val coefficient = 2 * cos(STEP * hz)
            var a = 0.0
            var b = 0.0
            var energy = 1.0
            for (i in start until start + length) {
                val s = buffer[i].toDouble()
                val next = s + coefficient*a - b
                b = a
                a = next
                energy += s*s
            }
            return (a*a + b*b - coefficient*a*b) * 2 / (length * energy)
        }

        private fun process() {
            while (cursor + SYNC + 31*BIT + 624 <= size) {
                if (power(cursor, 768, 1000) < .22) {
                    inSync = false
                    cursor += 48
                    continue
                }
                // A weak sync can cross the threshold before the full tone enters the window.
                if (!inSync) syncCount++
                inSync = true
                // Locate the sync to marker transition to within four samples.
                val edge = (cursor + 720..cursor + SYNC + 624 step 4).maxBy {
                    power(it - 192, 192, 1000) + max(power(it, 192, 2000), power(it, 192, 3000))
                }
                var code = 0
                val low = power(edge, 192, 2000)
                val high = power(edge, 192, 3000)
                val bits = if (low >= high) LEGACY_BITS else SIZE_BITS
                var valid = max(low, high) > .24
                for (i in 1..bits) {
                    val p = edge + i * BIT + 24
                    val zero = power(p, 192, 2000)
                    val one = power(p, 192, 3000)
                    if (max(zero, one) < .14) valid = false
                    code = code * 2 + if (one > zero) 1 else 0
                }
                val y = if (bits == LEGACY_BITS) code shr 5 else (code shr 8) and 255
                val format = if (bits == LEGACY_BITS) {
                    legacy.takeIf { address(y) == code }
                } else {
                    val w = (code ushr 23)*2
                    val h = ((code ushr 16) and 127)*2
                    if (w in 2..192 && h in 2..192) Size(w,h).takeIf { packet(it,y) == code } else null
                }
                if (valid && format != null && y < format.height) {
                    val end = edge + format.samples - SYNC
                    if (end > size) return
                    onLine(format, y, decode(edge + (bits+1)*BIT, format.width))
                    cursor = end - 192
                } else cursor += 48
            }
        }

        // Measure phase advance between two overlapping Hann-windowed projections.
        private val real = DoubleArray(48) { (1 - cos(2*PI*it/47)) * cos(STEP*3200*it) }
        private val imag = DoubleArray(48) { -(1 - cos(2*PI*it/47)) * sin(STEP*3200*it) }

        private fun level(start: Int): Double {
            var a = 0.0
            var b = 0.0
            var c = 0.0
            var d = 0.0
            for (i in real.indices) {
                val first = buffer[start + 10 + i]
                val second = buffer[start + 26 + i]
                a += first * real[i]
                b += first * imag[i]
                c += second * real[i]
                d += second * imag[i]
            }
            val angle = atan2(a*d - b*c, a*c + b*d) - 2*PI/15
            return (127.5 + angle * 255 / (STEP*16*2000)).coerceIn(0.0, 255.0)
        }

        private fun decode(start: Int, width: Int): IntArray {
            val v = DoubleArray(width * 2) { level(start + it * CELL) }
            return rgb(v,width)
        }
    }

    internal fun components(y: Int, pixels: IntArray, width: Int): DoubleArray {
        val values = DoubleArray(width * 2)
        for (x in 0 until width) {
            val rgb = pixels[y * width + x]
            val r = rgb shr 16 and 255
            val g = rgb shr 8 and 255
            val b = rgb and 255
            val luma = .299*r + .587*g + .114*b
            values[x] = luma
            values[width + x/2] += 64 + (b - luma) / 3.544
            values[width + width/2 + x/2] += 64 + (r - luma) / 2.804
        }
        return values
    }

    internal fun rgb(v: DoubleArray, width: Int): IntArray {
        fun channel(value: Double) = value.roundToInt().coerceIn(0, 255)
        return IntArray(width) { x ->
            val cb = v[width + x/2] - 128
            val cr = v[width + width/2 + x/2] - 128
            val red = channel(v[x] + 1.402*cr)
            val green = channel(v[x] - .344136*cb - .714136*cr)
            val blue = channel(v[x] + 1.772*cb)
            -0x1000000 or (red shl 16) or (green shl 8) or blue
        }
    }
}
