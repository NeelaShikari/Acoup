package acoup

/** Half-duplex 4-FSK handshake. A control message carries a direction and the image CRC. */
object Receipt {
    private const val MS = Calibration.RATE/1000
    private val profile = Calibration.Profile(4,2,96,5)
    private val requestMarker = Calibration.Marker(24,1400,4400)
    private val quietRequest = Calibration.Marker(24,18000,21000)
    private fun request(band: Fsk.Band) = if (band==Fsk.Band.QUIET) quietRequest else requestMarker
    private val span = Calibration.span(profile)
    const val BEFORE_REQUEST = 120*MS
    const val BEFORE_REPLY = 700*MS
    const val LISTEN = 2000*MS
    private const val REPEAT_GAP = 180*MS
    const val REQUEST_MARGIN = 700*MS

    private fun message(image: ByteArray, reply: Boolean): ByteArray {
        require(image.size==4)
        return byteArrayOf(if (reply) 0x41 else 0x51) + image
    }

    fun signal(image: ByteArray, reply: Boolean, band: Fsk.Band = Fsk.Band.STANDARD): ShortArray {
        val data = ShortArray(span)
        Calibration.writePacket(data,0,profile.copy(khz=band.khz),message(image,reply))
        if (!reply) request(band).pcm.copyInto(data)
        // Fade the edges of both the timing chirp and the coded tone burst.
        val start = Calibration.sync.length+12*MS
        for (i in 0 until 2*MS) {
            fun fade(index: Int) { data[index] = (data[index]*i/(2*MS)).toShort() }
            fade(i)
            fade(Calibration.sync.length-1-i)
            fade(start+i)
            fade(span-12*MS-1-i)
        }
        if (band==Fsk.Band.QUIET) for (i in data.indices) data[i] = (data[i]/3).toShort()
        return data
    }

    // Give a slow recording path another complete chirp without requiring another request.
    fun replyBurst(image: ByteArray, band: Fsk.Band): ShortArray {
        val packet = signal(image,true,band)
        return packet + ShortArray(REPEAT_GAP) + packet
    }

    class Detector(image: ByteArray, reply: Boolean, band: Fsk.Band = Fsk.Band.STANDARD) {
        private val channel = profile.copy(khz=band.khz)
        private val expected = message(image,reply)
        private val marker = if (reply) band.marker else request(band)
        private val buffer = ShortArray(span+2048)
        private var end = 0
        var heardMarker = false
            private set
        var hasSamples = false
            private set

        fun feed(samples: ShortArray, count: Int = samples.size): Boolean {
            require(count in 0..minOf(samples.size,2048))
            if (!hasSamples) hasSamples = (0 until count).any { samples[it].toInt()!=0 }
            samples.copyInto(buffer,end,0,count)
            end += count
            if (end<span) return false
            val last = end-span
            var first = 0
            while (first<=last) {
                val mark = marker.find(buffer,first,last)
                if (mark<0) break
                heardMarker = true
                if (Calibration.demodulate(buffer,mark,channel).contentEquals(expected)) return true
                first = mark+marker.length
            }
            buffer.copyInto(buffer,0,last+1,end)
            end -= last+1
            return false
        }
    }
}
