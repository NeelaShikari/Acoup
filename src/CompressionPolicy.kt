package acoup

/** Conservative thresholds relative to the quality-85 JPEG baseline. */
internal object CompressionPolicy {
    val qualities = listOf(82,77,72,70)
    fun stripFits(baselineError: Long, candidateError: Long, pixels: Int) =
        candidateError <= baselineError*1.4+6L*pixels

    fun savings(baselineError: Long, candidateError: Long, pixels: Int,
                baseline: Digital.Frame, candidate: Digital.Frame): Int {
        if (candidateError > baselineError*1.25+3L*pixels) return 0
        val oldBytes = baseline.packets.sumOf { it.data.size }
        val newBytes = candidate.packets.sumOf { it.data.size }
        fun blocks(frame: Digital.Frame) = frame.packets.sumOf {
            val chunk = Fsk.BLOCK-8
            (it.data.size+chunk-1)/chunk+1
        }
        if (newBytes*100 > oldBytes*95 || blocks(candidate)>=blocks(baseline)) return 0
        return (oldBytes-newBytes)*100/oldBytes
    }
}
