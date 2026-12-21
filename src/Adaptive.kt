package acoup

import acoup.digital.Trellis
import java.util.zip.CRC32
import kotlin.math.*
import kotlin.random.Random

/** One short, band-local measurement before a 4-FSK image. No changes to image framing. */
object Adaptive {
    private const val MS = Calibration.RATE/1000
    const val REPLY_LISTEN = 6000*MS
    private const val SLOT = 32*MS
    private val header = Calibration.Profile(4,2,96,8)
    val headerSize = Calibration.span(header)
    private val timings = Fsk.Timing.values()
    private val payload = Random(1701).nextBytes(16)
    private val symbols = Trellis.encode(payload)
    private val profiles = timings.map { it.profile.copy(bytes=payload.size) }
    private val dataStart = headerSize+4*SLOT
    val length = dataStart+profiles.sumOf(Calibration::span)

    private fun headerBytes(token: ByteArray): ByteArray {
        require(token.size==3)
        val tag = byteArrayOf(65,85,17)+token
        val crc = CRC32().apply { update(tag) }.value
        return tag+byteArrayOf(crc.toByte(),(crc ushr 8).toByte())
    }

    fun response(token: ByteArray, timing: Fsk.Timing) = token+(0x70+timing.ordinal).toByte()

    fun signal(band: Fsk.Band, token: ByteArray): ShortArray {
        val pcm = ShortArray(length)
        fun packet(at: Int, profile: Calibration.Profile, bytes: ByteArray) {
            val p = profile.copy(khz=band.khz)
            Calibration.writePacket(pcm,at,p,bytes)
            Calibration.fadePacket(pcm,at,p)
        }
        packet(0,header,headerBytes(token))
        for (k in 0..3) {
            val start = headerSize+k*SLOT
            for (i in 0 until 24*MS) {
                val envelope = minOf(1.0,i/96.0,(24*MS-1-i)/96.0)
                pcm[start+i] = (14000*envelope*sin(2*PI*(band.khz+k)*i/MS)).roundToInt().toShort()
            }
        }
        var at = dataStart
        for (p in profiles) {
            packet(at,p,payload)
            at += Calibration.span(p)
        }
        if (band==Fsk.Band.QUIET) for (i in pcm.indices) pcm[i] = (pcm[i]/3).toShort()
        return pcm
    }

    fun identify(pcm: ShortArray, at: Int, band: Fsk.Band): ByteArray? {
        val bytes = Calibration.demodulate(pcm,at,header.copy(khz=band.khz))
        val token = bytes.copyOfRange(3,6)
        return token.takeIf { bytes.contentEquals(headerBytes(it)) }
    }

    data class Advice(val band: Fsk.Band, val timing: Fsk.Timing, val key: ByteArray,
                      val weights: DoubleArray, val verified: Boolean)

    // Speed replies get extra attempts because both devices must switch audio routes.
    fun reply(advice: Advice): ShortArray {
        val packet = Receipt.signal(advice.key,true,advice.band)
        val gap = ShortArray(350*MS)
        return packet + gap + packet + gap + packet + gap + packet
    }

    private fun weights(pcm: ShortArray, start: Int, band: Fsk.Band): DoubleArray {
        val amplitudes = DoubleArray(4) { k ->
            var x = 0.0
            var y = 0.0
            for (i in 0 until 16*MS) {
                val sample = pcm[start+k*SLOT+4*MS+i]
                val angle = 2*PI*(band.khz+k)*i/MS
                x += sample*cos(angle)
                y += sample*sin(angle)
            }
            hypot(x,y).coerceAtLeast(1.0)
        }
        val mean = amplitudes.average()
        // Partially compensate carrier power. Never amplify an absent tone without bound.
        return DoubleArray(4) { (mean/amplitudes[it]).coerceIn(.5,2.0) }
    }

    fun measure(pcm: ShortArray, start: Int, band: Fsk.Band, token: ByteArray): Advice {
        val gains = weights(pcm,start+headerSize,band)
        var at = start+dataStart
        var choice = Fsk.Timing.MS200
        var verified = false
        for ((i,profile) in profiles.withIndex()) {
            val p = profile.copy(khz=band.khz)
            val mark = band.marker.find(pcm,at-3*MS,at+3*MS)
            at += Calibration.span(p)
            if (mark<0 || mark+Calibration.span(p)>pcm.size) continue
            // Reject a marginal fast probe even when error correction recovered all its bytes.
            var weak = 0
            val decoded = Calibration.demodulate(pcm,mark,p,gains) { index, powers ->
                if (powers[symbols[index]]<.65) weak++
            }
            if (decoded.contentEquals(payload) && weak<=i*2) {
                choice = timings[i]
                verified = true
                break
            }
        }
        return Advice(band,choice,response(token,choice),gains,verified)
    }

    class Answers(token: ByteArray, band: Fsk.Band) {
        private val detectors = timings.map { Receipt.Detector(response(token,it),true,band) }
        val heardMarker get() = detectors.any { it.heardMarker }
        val hasSamples get() = detectors.any { it.hasSamples }
        fun feed(pcm: ShortArray, count: Int): Fsk.Timing? {
            val match = detectors.indexOfFirst { it.feed(pcm,count) }
            return timings.getOrNull(match)
        }
    }
}
