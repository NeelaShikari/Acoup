package acoup.digital

/** Rate 1/2 convolutional code. The final six zeros return the encoder to state zero. */
internal object Trellis {
    val rotation = IntArray(128) {
        val a = (it and 121).countOneBits() and 1
        val b = (it and 91).countOneBits() and 1
        intArrayOf(0,1,3,2)[2*a+b]
    }
    fun steps(bytes: Int) = bytes*8 + 6
    fun encode(data: ByteArray): IntArray {
        var state = 0
        return IntArray(steps(data.size)) { i ->
            val bit = if (i/8 < data.size) (data[i/8].toInt() shr (7-i%8)) and 1 else 0
            state = ((state shl 1) or bit) and 127
            rotation[state]
        }
    }

    class Decoder(private val bytes: Int) {
        private val history = ByteArray(steps(bytes)*64)
        private var score = DoubleArray(64) { if (it==0) 0.0 else Double.NEGATIVE_INFINITY }
        private var next = DoubleArray(64)

        fun push(t: Int, metric: DoubleArray) {
            for (state in 0..63) {
                val prev = state shr 1
                val a = score[prev] + metric[rotation[state]]
                val b = score[prev+32] + metric[rotation[state+64]]
                next[state] = maxOf(a,b)
                history[t*64+state] = (if (a>=b) prev else prev+32).toByte()
            }
            val swap = score
            score = next
            next = swap
        }

        fun result(): ByteArray {
            val data = ByteArray(bytes)
            var state = 0
            for (t in steps(bytes)-1 downTo 0) {
                if (t/8 < bytes) data[t/8] = (data[t/8].toInt() or ((state and 1) shl (7-t%8))).toByte()
                state = history[t*64+state].toInt()
            }
            return data
        }
    }
}
