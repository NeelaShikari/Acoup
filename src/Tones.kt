package acoup.digital

import kotlin.math.*
import java.util.zip.CRC32

/** Noncoherent four-tone modem. Each packet reacquires timing independently. */
object Tones {
    const val BYTES = 136
    private const val PERIOD = 48
    private const val SYMBOLS = (BYTES+4)*8+6
    private val training = intArrayOf(0,2,1,3, 2,3,1,0, 3,0,2,1, 1,3,0,2,
                                      3,1,2,0, 1,0,3,2, 0,3,2,1, 2,1,0,3)
    val samples = (training.size+SYMBOLS)*PERIOD
    private val tones = Array(4) { k ->
        ShortArray(PERIOD) { (16000*sin(2*PI*(k+1)*it/PERIOD)).roundToInt().toShort() }
    }
    private val coefficient = DoubleArray(4) { 2*cos(2*PI*(it+1)/PERIOD) }
    // Coprime stride scatters consecutive data symbols across the packet.
    private fun slot(i: Int) = i*37 % SYMBOLS

    fun encode(data: ByteArray): ShortArray {
        require(data.size == BYTES)
        val crc = CRC32().apply { update(data) }.value
        val symbols = Trellis.encode(data + ByteArray(4) { (crc ushr (8*it)).toByte() })
        val pcm = ShortArray(samples)
        for (i in training.indices) tones[training[i]].copyInto(pcm,i*PERIOD)
        for (i in symbols.indices) tones[symbols[i]].copyInto(pcm,(training.size+slot(i))*PERIOD)
        return pcm
    }

    // Give audio routing and automatic level control time to settle before any payload.
    // The four plateaus also give the receiving meter a reference for each carrier.
    val leadIn = ShortArray(57600) { i ->
        // End on 1 kHz. A long 1-to-2 kHz transition would mimic analog row zero.
        val k = 3 - if (i < 19200) (i/192)%4 else (i-19200)/9600
        val envelope = minOf(1.0,i/480.0,(57599-i)/480.0)
        (tones[k][i%PERIOD]*envelope).roundToInt().toShort()
    }

    // Two cascaded biquads suppress bass that leaks into short Goertzel windows.
    private class HighPass(q: Double) {
        private val k = tan(PI*660/48000)
        private val b = 1/(1 + k/q + k*k)
        private val a1 = 2*(k*k-1)*b
        private val a2 = (1-k/q+k*k)*b
        private var z1 = 0.0
        private var z2 = 0.0
        fun next(x: Double): Double {
            val y = b*x + z1
            z1 = -2*b*x - a1*y + z2
            z2 = b*x - a2*y
            return y
        }
    }

    class Reader(private val accept: (ByteArray) -> Unit) {
        private val first = HighPass(.5411961)
        private val second = HighPass(1.306563)
        var failed = 0
            private set
        val pending get() = locked
        var syncs = 0
            private set
        var valid = 0
            private set
        private val buf = ShortArray(samples*2)
        private var pos = 0
        private var end = 0
        private var locked = false
        private val metric = DoubleArray(4)

        fun feed(input: ShortArray, count: Int = input.size) {
            var offset = 0
            while (offset < count) {
                val n = min(count-offset,buf.size-end)
                check(n>0)
                for (i in 0 until n) {
                    val sample = second.next(first.next(input[offset+i].toDouble()))
                    buf[end+i] = sample.roundToInt().coerceIn(-32768,32767).toShort()
                }
                end += n
                offset += n
                process()
                if (pos >= samples/2) {
                    buf.copyInto(buf,0,pos,end)
                    end -= pos
                    pos = 0
                }
            }
        }

        private fun power(at: Int, k: Int): Double {
            var a = 0.0
            var b = 0.0
            val c = coefficient[k]
            for (j in at until at+PERIOD) {
                val v = buf[j]+c*a-b
                b = a
                a = v
            }
            return max(0.0,a*a+b*b-c*a*b)
        }

        private fun match(at: Int): Double {
            var score = 0.0
            for (i in training.indices) {
                val p = at+i*PERIOD
                var sum = 1.0
                for (k in 0..3) {
                    metric[k] = power(p,k)
                    sum += metric[k]
                }
                score += metric[training[i]]/sum
                if (i==7 && score < 3.5) return 0.0
            }
            return score/training.size
        }

        private fun process() {
            while (end-pos >= (training.size+1)*PERIOD) {
                if (!locked) {
                    if (match(pos)<.53) {
                        pos += 12
                        continue
                    }
                    pos = (pos..pos+PERIOD step 2).maxBy { match(it) }
                    syncs++
                    locked = true
                }
                if (end-pos < samples+PERIOD) return
                val data = decode()
                if (data != null) {
                    valid++
                    accept(data)
                    pos += samples-PERIOD
                } else {
                    failed++
                    pos += training.size*PERIOD
                }
                locked = false
            }
        }

        private fun decode(): ByteArray? {
            val gain = DoubleArray(4)
            for (i in training.indices) {
                val k = training[i]
                gain[k] += power(pos+i*PERIOD,k)
            }
            val floor = gain.maxOrNull()!!*.08 + 1
            for (k in 0..3) gain[k] = max(gain[k],floor)
            val start = pos+training.size*PERIOD
            val decoder = Trellis.Decoder(BYTES+4)
            for (i in 0 until SYMBOLS) {
                val p = start+slot(i)*PERIOD
                var sum = .003
                for (k in 0..3) {
                    metric[k] = power(p,k)/gain[k]
                    sum += metric[k]
                }
                for (k in 0..3) metric[k] /= sum
                decoder.push(i,metric)
            }
            val bytes = decoder.result()
            val crc = CRC32().apply { update(bytes,0,BYTES) }.value
            for (i in 0..3) if ((crc ushr (i*8)).toByte()!=bytes[BYTES+i]) return null
            return bytes.copyOf(BYTES)
        }
    }
}

