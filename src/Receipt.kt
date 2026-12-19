package acoup

/** Half-duplex 4-FSK handshake. A control message carries a direction and the image CRC. */
object Receipt {
    private const val MS = Calibration.RATE/1000
    private val profile = Calibration.Profile(4,2,96,5)
    private val requestMarker = Calibration.Marker(24,1400,4400)
    private val span = Calibration.span(profile)
    const val BEFORE_REQUEST = 120*MS
    const val BEFORE_REPLY = 500*MS
    const val LISTEN = 1300*MS
    const val REQUEST_MARGIN = 700*MS

    private fun message(image: ByteArray, reply: Boolean): ByteArray {
        require(image.size==4)
        return byteArrayOf(if (reply) 0x41 else 0x51) + image
    }

    fun signal(image: ByteArray, reply: Boolean): ShortArray {
        val data = ShortArray(span)
        Calibration.writePacket(data,0,profile,message(image,reply))
        if (!reply) requestMarker.pcm.copyInto(data)
        // Fade the edges of both the timing chirp and the coded tone burst.
        val start = Calibration.sync.length+12*MS
        for (i in 0 until 2*MS) {
            fun fade(index: Int) { data[index] = (data[index]*i/(2*MS)).toShort() }
            fade(i)
            fade(Calibration.sync.length-1-i)
            fade(start+i)
            fade(span-12*MS-1-i)
        }
        return data
    }

    class Detector(image: ByteArray, reply: Boolean) {
        private val expected = message(image,reply)
        private val marker = if (reply) Calibration.sync else requestMarker
        private val buffer = ShortArray(span+2048)
        private var end = 0

        fun feed(samples: ShortArray, count: Int = samples.size): Boolean {
            require(count in 0..minOf(samples.size,2048))
            samples.copyInto(buffer,end,0,count)
            end += count
            if (end<span) return false
            val last = end-span
            var first = 0
            while (first<=last) {
                val mark = marker.find(buffer,first,last)
                if (mark<0) break
                if (Calibration.demodulate(buffer,mark,profile).contentEquals(expected)) return true
                first = mark+marker.length
            }
            buffer.copyInto(buffer,0,last+1,end)
            end -= last+1
            return false
        }
    }
}
