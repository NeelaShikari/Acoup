package acoup

import kotlin.math.*

/** Mono 48 kHz. Each independently addressed row contains Y, then half-width Cb and Cr. */
object Scan {
    const val WIDTH = 128
    const val HEIGHT = 96
    const val RATE = 48000
    private const val SYNC = 960
    private const val BIT = 240
    private const val HEADER = 13 * BIT
    private const val CELL = 84
    const val ROW = SYNC + HEADER + WIDTH * 2 * CELL
    private const val STEP = 2 * PI / RATE

    fun rowAt(index: Int) = index % (HEIGHT / 2) * 2 + index / (HEIGHT / 2)

    // Seven address bits with a five-bit polynomial checksum.
    private fun address(y: Int): Int {
        var value = y shl 5
        for (i in 11 downTo 5) {
            if (value and (1 shl i) != 0) value = value xor (0x25 shl (i - 5))
        }
        return (y shl 5) or value
    }

    fun encode(y: Int, pixels: IntArray): ShortArray {
        val pcm = ShortArray(ROW)
        var cursor = 0
        var phase = 0.0
        fun tone(hz: Double, length: Int) {
            repeat(length) {
                pcm[cursor++] = (18000 * sin(phase)).toInt().toShort()
                phase = (phase + STEP * hz) % (2 * PI)
            }
        }
        tone(1000.0, SYNC)
        tone(2000.0, BIT)
        val code = address(y)
        for (i in 11 downTo 0) tone(if (code and (1 shl i) == 0) 2000.0 else 3000.0, BIT)

        val values = DoubleArray(WIDTH * 2)
        for (x in 0 until WIDTH) {
            val rgb = pixels[y * WIDTH + x]
            val r = rgb shr 16 and 255
            val g = rgb shr 8 and 255
            val b = rgb and 255
            val luma = .299*r + .587*g + .114*b
            values[x] = luma
            values[WIDTH + x/2] += 64 + (b - luma) / 3.544
            values[WIDTH + WIDTH/2 + x/2] += 64 + (r - luma) / 2.804
        }
        for (v in values) tone(2200 + v.coerceIn(0.0, 255.0) * 2000 / 255, CELL)
        return pcm
    }

    class Decoder(private val onLine: (Int, IntArray) -> Unit) {
        private val buffer = ShortArray(ROW * 2)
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
                if (cursor > ROW / 2) {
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
            while (cursor + ROW + 624 <= size) {
                if (power(cursor, 768, 1000) < .36) {
                    inSync = false
                    cursor += 48
                    continue
                }
                // A weak sync can cross the threshold before the full tone enters the window.
                if (!inSync) syncCount++
                inSync = true
                // Locate the 1 kHz to 2 kHz transition to within four samples.
                val edge = (cursor + 720..cursor + SYNC + 624 step 4).maxBy {
                    power(it - 192, 192, 1000) + power(it, 192, 2000)
                }
                var code = 0
                var valid = power(edge, 192, 2000) > .32
                for (i in 1..12) {
                    val p = edge + i * BIT + 24
                    val zero = power(p, 192, 2000)
                    val one = power(p, 192, 3000)
                    if (max(zero, one) < .26) valid = false
                    code = code * 2 + if (one > zero) 1 else 0
                }
                val y = code shr 5
                if (valid && y < HEIGHT && address(y) == code) {
                    onLine(y, decode(edge + HEADER))
                    cursor = edge + ROW - SYNC - 192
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

        private fun decode(start: Int): IntArray {
            val v = DoubleArray(WIDTH * 2) { level(start + it * CELL) }
            fun channel(value: Double) = value.roundToInt().coerceIn(0, 255)
            return IntArray(WIDTH) { x ->
                val cb = v[WIDTH + x/2] - 128
                val cr = v[WIDTH + WIDTH/2 + x/2] - 128
                val red = channel(v[x] + 1.402*cr)
                val green = channel(v[x] - .344136*cb - .714136*cr)
                val blue = channel(v[x] + 1.772*cb)
                -0x1000000 or (red shl 16) or (green shl 8) or blue
            }
        }
    }
}


