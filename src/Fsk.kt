package acoup

import java.util.zip.CRC32

/** Image blocks use the speed test's exact 96-byte waveform, including its timing chirp. */
object Fsk {
    const val BLOCK = 92
    enum class Timing(samples: Int) {
        MS125(60), MS150(72), MS175(84), MS200(96);

        val profile = Calibration.Profile(4,2,samples,BLOCK+4)
        val label = profile.duration+" ms"
        val length = Calibration.span(profile)
    }

    private fun checksum(data: ByteArray): Long = CRC32().apply {
        update(0x46)
        update(data,0,BLOCK)
    }.value

    fun encode(block: ByteArray, timing: Timing): ShortArray {
        require(block.size==BLOCK)
        val crc = checksum(block)
        val payload = block + ByteArray(4) { (crc ushr (8*it)).toByte() }
        return ShortArray(timing.length).also { Calibration.writePacket(it,0,timing.profile,payload) }
    }

    class Reader(deliver: (Int,ByteArray) -> Unit) {
        private val join = Robust.Join(deliver)
        private val timings = Timing.values()
        private val buf = ShortArray(timings.last().length+8192)
        private var end = 0
        private var cursor = 0
        private var pending = false
        private var trial = 0
        var timing: Timing? = null
            private set
        var valid = 0
            private set
        var failed = 0
            private set

        fun feed(input: ShortArray, count: Int = input.size) {
            require(count in 0..input.size)
            var offset = 0
            while (offset<count) {
                val n = minOf(count-offset,buf.size-end)
                check(n>0)
                input.copyInto(buf,end,offset,offset+n)
                offset += n
                end += n
                process()
                if (cursor>=4096) {
                    buf.copyInto(buf,0,cursor,end)
                    end -= cursor
                    cursor = 0
                }
            }
        }

        private fun process() {
            while (true) {
                if (!pending) {
                    // Leave room after each search boundary to refine the correlation peak.
                    val last = end-Calibration.sync.length
                    if (last<cursor+96) return
                    val mark = Calibration.sync.find(buf,cursor,last)
                    if (mark<0) {
                        cursor = last-96
                        return
                    }
                    cursor = mark
                    pending = true
                    trial = 0
                }
                // Try shortest first until one checksum passes. Lock for this listening session.
                val candidate = timing ?: timings[trial]
                if (end-cursor<candidate.length) return
                val bytes = Calibration.demodulate(buf,cursor,candidate.profile)
                val crc = checksum(bytes)
                if ((0..3).all { bytes[BLOCK+it]==(crc ushr (8*it)).toByte() }) {
                    timing = candidate
                    valid++
                    join.accept(bytes.copyOf(BLOCK))
                    cursor += candidate.length-288 // Retain 6 ms for clock drift.
                } else {
                    if (timing==null && ++trial<timings.size) continue
                    failed++
                    // A false chirp or a damaged first packet may precede another real marker.
                    cursor += Calibration.sync.length
                }
                pending = false
            }
        }
    }
}
