package acoup

import acoup.digital.Trellis

/** Two 3-bit tones transmit three 2-bit outputs of the existing convolutional encoder. */
internal class EightFsk(private val decoder: Trellis.Decoder) {
    companion object {
        fun pack(pairs: IntArray): IntArray {
            require(pairs.size%3==0)
            val tones = IntArray(pairs.size/3*2)
            for (i in pairs.indices step 3) {
                val t = i/3*2
                tones[t] = (pairs[i] shl 1) or (pairs[i+1] shr 1)
                tones[t+1] = ((pairs[i+1] and 1) shl 2) or pairs[i+2]
            }
            return tones
        }
    }

    private val first = DoubleArray(8)
    private val pair = DoubleArray(4)

    fun push(t: Int, power: DoubleArray) {
        if (t%2==0) {
            power.copyInto(first)
            return
        }
        // Maximize over the unknown neighboring bits to retain soft information.
        val base = t/2*3
        for (v in 0..3) pair[v] = maxOf(first[2*v],first[2*v+1])
        decoder.push(base,pair)
        for (v in 0..3) {
            val bit = v shr 1
            val high = (v and 1)*4
            pair[v] = maxOf(first[bit],first[bit+2],first[bit+4],first[bit+6]) +
                maxOf(power[high],power[high+1],power[high+2],power[high+3])
        }
        decoder.push(base+1,pair)
        for (v in 0..3) pair[v] = maxOf(power[v],power[v+4])
        decoder.push(base+2,pair)
    }
}
