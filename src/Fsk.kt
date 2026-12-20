package acoup

import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.sin

/** Image blocks use the speed test's exact 96-byte waveform, including its timing chirp. */
object Fsk {
    const val BLOCK = 92
    enum class Band(val title: String, val khz: Int) {
        STANDARD("Standard",2), QUIET("Quiet",18);

        val label get() = "$title · $khz–${khz+3} kHz"
        internal val marker by lazy { Calibration.marker(Calibration.Profile(4,khz,96)) }
    }

    // Same length as Standard. Ramp each carrier separately to soften the transitions.
    val quietIntro by lazy {
        val slot = Calibration.RATE*3/10
        ShortArray(slot*4) { i ->
            val k = Band.QUIET.khz+i/slot
            val j = i%slot
            val gain = minOf(1.0,j/480.0,(slot-1-j)/480.0)
            (14000/3.0*gain*sin(2*PI*k*(j%48)/48)).toInt().toShort()
        }
    }

    enum class Timing(samples: Int) {
        MS125(60), MS150(72), MS175(84), MS200(96);

        val profile = Calibration.Profile(4,2,samples,BLOCK+4)
        private val quiet = profile.copy(khz=Band.QUIET.khz)
        fun profileFor(band: Band) = if (band==Band.QUIET) quiet else profile
        val label = profile.duration+" ms"
        val length = Calibration.span(profile)
    }

    private fun checksum(data: ByteArray): Long = CRC32().apply {
        update(0x46)
        update(data,0,BLOCK)
    }.value

    fun encode(block: ByteArray, timing: Timing, band: Band = Band.STANDARD): ShortArray {
        require(block.size==BLOCK)
        val crc = checksum(block)
        val payload = block + ByteArray(4) { (crc ushr (8*it)).toByte() }
        val profile = timing.profileFor(band)
        val pcm = ShortArray(timing.length)
        Calibration.writePacket(pcm,0,profile,payload)
        if (band==Band.QUIET) {
            Calibration.fadePacket(pcm,0,profile)
            for (i in pcm.indices) pcm[i] = (pcm[i]/3).toShort()
        }
        return pcm
    }

    class Reader(deliver: (Int,ByteArray) -> Unit) {
        private val join = Robust.Join(deliver)
        private val timings = Timing.values()
        private val buf = ShortArray(timings.last().length+8192)
        private var end = 0
        private var cursor = 0
        private var pending: Band? = null
        var band: Band? = null
            private set
        private var trial = 0
        private var checkedHeader = false
        private var token: ByteArray? = null
        private var adjustment: Adaptive.Advice? = null
        private var outgoing: Adaptive.Advice? = null

        fun takeAdvice(): Adaptive.Advice? = outgoing.also { outgoing = null }

        private fun validBlock(bytes: ByteArray): Boolean {
            val crc = checksum(bytes)
            return (0..3).all { bytes[BLOCK+it]==(crc ushr (8*it)).toByte() }
        }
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
                if (pending==null) {
                    // Leave room after each search boundary to refine the correlation peak.
                    val last = end-Calibration.sync.length
                    if (last<cursor+96) return
                    val quiet = if (band!=Band.STANDARD) Band.QUIET.marker.find(buf,cursor,last) else -1
                    val detected = if (quiet>=0) Band.QUIET else Band.STANDARD
                    val mark = when {
                        quiet>=0 -> quiet
                        band==Band.QUIET -> -1
                        else -> Calibration.sync.find(buf,cursor,last)
                    }
                    if (mark<0) {
                        cursor = last-96
                        return
                    }
                    cursor = mark
                    pending = detected
                    trial = 0
                    checkedHeader = adjustment!=null || timing!=null
                }
                val channel = checkNotNull(pending)
                if (!checkedHeader) {
                    if (end-cursor<Adaptive.headerSize) return
                    token = Adaptive.identify(buf,cursor,channel)
                    checkedHeader = true
                }
                val key = token
                if (key!=null) {
                    if (end-cursor<Adaptive.length) return
                    adjustment = Adaptive.measure(buf,cursor,channel,key)
                    outgoing = adjustment
                    cursor += Adaptive.length
                    token = null
                    pending = null
                    continue
                }
                // Try shortest first until one checksum passes. Lock for this listening session.
                val candidate = timing ?: timings[trial]
                if (end-cursor<candidate.length) return
                val profile = candidate.profileFor(channel)
                var bytes = Calibration.demodulate(buf,cursor,profile)
                var passed = validBlock(bytes)
                val advice = adjustment
                if (!passed && advice!=null && advice.band==channel) {
                    bytes = Calibration.demodulate(buf,cursor,profile,advice.weights)
                    passed = validBlock(bytes)
                }
                if (passed) {
                    band = channel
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
                pending = null
            }
        }
    }
}
