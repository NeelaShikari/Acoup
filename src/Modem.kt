package acoup.digital

import kotlin.math.*
import java.util.zip.CRC32

/** 48 kHz mono. One trellis step per differential QPSK symbol. */
object Modem {
    const val RATE = 48000
    private const val PERIOD = 24
    private const val TRAINING = 64
    private const val HEADER = 4
    private const val MAX_BODY = 8192
    private const val TAIL = 6
    private val cosine = DoubleArray(PERIOD) { cos(4*PI*it/PERIOD) }
    private val sine = DoubleArray(PERIOD) { sin(4*PI*it/PERIOD) }
    private val training = kotlin.random.Random(301).let { rng -> IntArray(TRAINING) { rng.nextInt(4) } }

    private fun carrier(phase: Int, i: Int) = when (phase and 3) {
        0 -> cosine[i]
        1 -> -sine[i]
        2 -> -cosine[i]
        else -> sine[i]
    }
    private val reference = DoubleArray(TRAINING*PERIOD) { carrier(training[it/PERIOD], it%PERIOD) }
    private val quadrature = DoubleArray(reference.size) { carrier(training[it/PERIOD]+1, it%PERIOD) }

    // Rate 1/2, constraint length 7, generators 171 and 133 octal.
    private val rotation = IntArray(128) {
        val a = (it and 121).countOneBits() and 1
        val b = (it and 91).countOneBits() and 1
        intArrayOf(0,1,3,2)[2*a+b]
    }
    private fun steps(bytes: Int) = 8*bytes + TAIL
    private fun check(data: ByteArray): Long = CRC32().apply { update(data) }.value
    private fun u(b: Byte) = b.toInt() and 255

    fun samples(bytes: Int) = (TRAINING + steps(HEADER) + steps(bytes+4))*PERIOD

    fun encode(index: Int, payload: ByteArray): ShortArray {
        require(index in 0..255 && payload.size in 1..MAX_BODY)
        val header = byteArrayOf(index.toByte(), (payload.size shr 8).toByte(), payload.size.toByte(), 0)
        header[3] = check(header.copyOf(3)).toByte()
        val crc = check(header + payload)
        val body = payload + ByteArray(4) { (crc ushr (8*it)).toByte() }
        val result = ShortArray(samples(payload.size))
        var pos = 0
        fun emit(phase: Int) {
            for (i in 0 until PERIOD) result[pos++] = (14000*carrier(phase,i)).roundToInt().toShort()
        }
        training.forEach(::emit)
        var phase = training.last()
        fun block(data: ByteArray) {
            var state = 0
            repeat(steps(data.size)) { i ->
                val bit = if (i/8 < data.size) (u(data[i/8]) shr (7-i%8)) and 1 else 0
                state = ((state shl 1) or bit) and 127
                phase = (phase + rotation[state]) and 3
                emit(phase)
            }
        }
        block(header)
        block(body)
        return result
    }

    /** Stream reader. Search for training, verify length, then release only CRC-valid packets. */
    class Reader(private val receive: (Int, ByteArray) -> Unit) {
        var syncs = 0
            private set
        private val pcm = ShortArray((TRAINING+steps(HEADER)+steps(MAX_BODY+4)+128)*PERIOD)
        private var end = 0
        private var start = 0
        private var header: ByteArray? = null
        private val prefix = (TRAINING+steps(HEADER))*PERIOD

        fun feed(input: ShortArray, count: Int = input.size) {
            require(count in 0..input.size)
            var offset = 0
            while (offset < count) {
                val n = minOf(count-offset,pcm.size-end)
                check(n > 0)
                input.copyInto(pcm,end,offset,offset+n)
                end += n
                offset += n
                parse()
                if (start > 4096 || end == pcm.size) {
                    pcm.copyInto(pcm,0,start,end)
                    end -= start
                    start = 0
                }
            }
        }

        private fun match(at: Int): Double {
            var re = 0.0
            var im = 0.0
            var total = 1.0
            for (i in reference.indices) {
                val s = pcm[at+i].toDouble()
                re += s*reference[i]
                im += s*quadrature[i]
                total += s*s
            }
            return 2*(re*re+im*im)/(reference.size*total)
        }

        // Estimate one delayed copy from the training sequence after removing
        // the direct path. Only apply a correction for a strong correlation.
        private fun estimateEcho(): Pair<Int,Double>? {
            val n = reference.size
            var gain = 0.0
            for (i in 0 until n) gain += pcm[start+i]*reference[i]
            gain *= 2.0/n
            if (abs(gain) < 10) return null
            var lag = 0
            var strength = 0.0
            for (delay in 32..n/2) {
                var dot = 0.0
                for (i in delay until n) dot += (pcm[start+i]-gain*reference[i])*reference[i-delay]
                val ratio = 2*dot/((n-delay)*gain)
                if (abs(ratio)>abs(strength)) {
                    lag = delay
                    strength = ratio
                }
            }
            return if (abs(strength) in 0.32..0.85) lag to strength else null
        }

        private fun equalize(first: Int, limit: Int, echo: Pair<Int,Double>) {
            val (delay, gain) = echo
            for (i in maxOf(first,start+delay) until limit) {
                pcm[i] = (pcm[i]-gain*pcm[i-delay]).roundToInt().coerceIn(-32768,32767).toShort()
            }
        }

        private var echo: Pair<Int,Double>? = null

        private fun parse() {
            while (end-start >= prefix+PERIOD) {
                if (header == null) {
                    if (match(start) < .32) {
                        start += 6
                        continue
                    }
                    start = (start..start+PERIOD).maxBy { match(it) }
                    echo = estimateEcho()
                    echo?.let { equalize(start,start+prefix,it) }
                    val h = decode(start+reference.size, HEADER)
                    if (check(h.copyOf(3)).toByte() != h[3] || length(h) !in 1..MAX_BODY) {
                        start += PERIOD
                        continue
                    }
                    syncs++
                    header = h
                }
                val h = checkNotNull(header)
                val size = length(h)
                val next = start+prefix+steps(size+4)*PERIOD
                if (next + PERIOD > end) return
                echo?.let { equalize(start+prefix,next,it) }
                val block = decode(start+prefix, size+4)
                val payload = block.copyOf(size)
                val crc = check(h+payload)
                if ((0..3).all { (crc ushr (8*it)).toByte() == block[size+it] }) {
                    receive(u(h[0]),payload)
                    start = next - PERIOD
                } else start += PERIOD
                header = null
            }
        }

        private fun length(h: ByteArray) = u(h[1])*256+u(h[2])

        // Periodically align the integration window to the strongest symbol energy.
        // Use absolute carrier phase, so moving the window does not rotate the data.
        private fun energy(at: Int, offset: Int): Double {
            var sum = 0.0
            for (t in 0 until 48) {
                var x = 0.0
                var y = 0.0
                for (j in 0 until PERIOD) {
                    val k = (PERIOD+j+offset)%PERIOD
                    val v = pcm[at+offset+t*PERIOD+j]
                    x += v*cosine[k]
                    y -= v*sine[k]
                }
                sum += x*x + y*y
            }
            return sum
        }

        // Soft-decision Viterbi. Each byte of history stores the winning predecessor.
        private fun decode(at: Int, bytes: Int): ByteArray {
            val history = ByteArray(steps(bytes)*64)
            var score = DoubleArray(64) { if (it==0) 0.0 else Double.NEGATIVE_INFINITY }
            var next = DoubleArray(64)
            val metric = DoubleArray(4)
            var lastI = 0.0
            var lastQ = 0.0
            var offset = 0
            for (t in -1 until steps(bytes)) {
                if (t >= 0 && t%64 == 0 && t+48 <= steps(bytes)) {
                    val pos = at + t*PERIOD
                    val best = (max(-20,offset-2)..min(20,offset+2)).maxBy { energy(pos,it) }
                    if (energy(pos,best) > energy(pos,offset)*1.005) offset = best
                }
                var x = 0.0
                var y = 0.0
                for (j in 0 until PERIOD) {
                    val sample = pcm[at+t*PERIOD+j+offset]
                    val k = (PERIOD+j+offset)%PERIOD
                    x += sample*cosine[k]
                    y -= sample*sine[k]
                }
                if (t >= 0) {
                    metric[0] = lastI*x + lastQ*y
                    metric[1] = lastI*y - lastQ*x
                    metric[2] = -metric[0]
                    metric[3] = -metric[1]
                    for (state in 0..63) {
                        val prev = state shr 1
                        val a = score[prev] + metric[rotation[state]]
                        val b = score[prev+32] + metric[rotation[state+64]]
                        next[state] = max(a,b)
                        history[t*64+state] = (if (a>=b) prev else prev+32).toByte()
                    }
                    val swap = score
                    score = next
                    next = swap
                }
                lastI = x
                lastQ = y
            }
            val data = ByteArray(bytes)
            var state = 0
            for (t in steps(bytes)-1 downTo 0) {
                if (t/8 < bytes) data[t/8] = (u(data[t/8]) or ((state and 1) shl (7-t%8))).toByte()
                state = history[t*64+state].toInt()
            }
            return data
        }
    }
}
