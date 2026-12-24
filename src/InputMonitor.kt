package acoup

import kotlin.math.*

/** Measure raw mic levels in 20 ms windows before filtering the decoder input. */
class InputMonitor {
    private val frequencies = intArrayOf(500, 1000, 2000, 3000, 4000)
    private val coeff = DoubleArray(frequencies.size) { 2*cos(2*PI*frequencies[it]/Scan.RATE) }
    private val a = DoubleArray(coeff.size)
    private val b = DoubleArray(coeff.size)
    // First 400 ms establish background power. Hold the strongest sustained
    // 60 ms rise at each carrier until the user stops listening.
    private val floor = DoubleArray(4)
    private val sum = DoubleArray(4)
    private val above = IntArray(4)
    private var windows = 0
    private var n = 0
    private var best = 0.0
    private var hz = 0
    private var peak = 0
    private var low1 = 0.0
    private var low2 = 0.0
    private var measuring = false
    private var observed = 0
    private val alpha = 1 - exp(-2 * PI * 450 / Scan.RATE)

    fun process(data: ShortArray, count: Int, detailed: Boolean = true) {
        if (detailed && !measuring) {
            a.fill(0.0)
            b.fill(0.0)
            floor.fill(0.0)
            sum.fill(0.0)
            above.fill(0)
            windows = 0
            n = 0
            hz = 0
            best = 0.0
        }
        measuring = detailed
        observed = minOf(Scan.RATE*2/5,observed+count)
        for (i in 0 until count) {
            val s = data[i].toInt()
            peak = maxOf(peak, abs(s))
            if (detailed) {
                for (k in coeff.indices) {
                    val next = s + coeff[k]*a[k] - b[k]
                    b[k] = a[k]
                    a[k] = next
                }
                if (++n == Scan.RATE/50) {
                    for (k in coeff.indices) {
                        val power = a[k]*a[k] + b[k]*b[k] - coeff[k]*a[k]*b[k]
                        val amplitude = 2*sqrt(maxOf(0.0,power))/n
                        if (k > 0) {
                            val i = k-1
                            val energy = amplitude*amplitude
                            if (windows < 20) floor[i] += energy/20
                            else {
                                sum[i] += energy/3
                                if ((windows-20)%3 == 2) {
                                    val rise = 10*log10((sum[i]+1)/(floor[i]+1))
                                    above[i] = maxOf(above[i],rise.roundToInt())
                                    sum[i] = 0.0
                                }
                            }
                        }
                        if (amplitude > best) {
                            best = amplitude
                            hz = frequencies[k]
                        }
                    }
                    windows++
                    a.fill(0.0)
                    b.fill(0.0)
                    n = 0
                }
            }
            // Two high-pass stages reduce rumble that masks the sync tone.
            low1 += alpha * (s - low1)
            val high = s - low1
            low2 += alpha * (high - low2)
            data[i] = (high - low2).roundToInt().coerceIn(-32768,32767).toShort()
        }
    }

    data class Reading(val peak: Int, val hz: Int, val amplitude: Double, val rise: IntArray?, val ready: Boolean)
    fun read(): Reading {
        val result = Reading(peak, if (measuring) hz else 0, if (measuring) best else 0.0,
            if (measuring && windows >= 20) above.copyOf() else null, observed>=Scan.RATE*2/5)
        peak = 0
        hz = 0
        best = 0.0
        return result
    }
}
