package acoup

import java.util.zip.CRC32
import kotlin.math.*

/** Independently timed analog rows with short, error-corrected addresses. */
object Analog {
    private const val STEP = 2 * PI / Scan.RATE
    private const val SWING = 1400.0
    private const val MARGIN = 288
    enum class Speed(val title: String, val cell: Int) {
        FAST("Fast",48), BALANCED("Balanced",60), FINE("Fine",72)
    }

    enum class Passes(val count: Int, internal val salt: Int, private val order: IntArray) {
        TWO(2,0x61,intArrayOf(0,1)), FIVE(5,0x62,intArrayOf(0,3,1,4,2));

        fun total(height: Int) = minOf(count,height)
        fun passOf(y: Int, height: Int): Int {
            require(y in 0 until height)
            var pass = 0
            for (residue in order) if (residue<height) {
                pass++
                if (residue==y%count) return pass
            }
            error("Invalid row")
        }
        fun rowAt(index: Int, height: Int): Int {
            require(index in 0 until height)
            var remaining = index
            for (residue in order) {
                val rows = if (residue>=height) 0 else (height-1-residue)/count+1
                if (remaining<rows) return residue+remaining*count
                remaining -= rows
            }
            error("Invalid row index")
        }
    }

    private class Carrier(val band: Fsk.Band) {
        val center = band.khz*1000+1500
        val marker = Calibration.Marker(24,center-1500,center+1500)
        val profile = Calibration.Profile(4,band.khz,72,5)
        val projections = Speed.values().associateWith { Projection(center,it.cell) }
    }
    private val carriers = Fsk.Band.values().associateWith { Carrier(it) }
    private val header = Calibration.span(carriers.getValue(Fsk.Band.STANDARD).profile)
    private fun length(size: Scan.Size, speed: Speed) = header+size.width*2*speed.cell
    fun seconds(size: Scan.Size, speed: Speed) =
        ceil(length(size,speed).toDouble()*size.height/Scan.RATE+.35).toInt()

    // Width and height are even. Seven bits each leave two bits for speed.
    private fun address(size: Scan.Size, y: Int, speed: Speed, passes: Passes): ByteArray {
        val word = (speed.ordinal shl 22) or (size.width/2 shl 15) or (size.height/2 shl 8) or y
        val bytes = byteArrayOf(word.toByte(),(word ushr 8).toByte(),(word ushr 16).toByte(),0,0)
        val crc = CRC32().apply { update(passes.salt); update(bytes,0,3) }.value
        bytes[3] = crc.toByte()
        bytes[4] = (crc ushr 8).toByte()
        return bytes
    }

    fun encode(size: Scan.Size, y: Int, pixels: IntArray, speed: Speed, band: Fsk.Band,
               passes: Passes = Passes.FIVE): ShortArray {
        val carrier = carriers.getValue(band)
        val pcm = ShortArray(length(size,speed))
        Calibration.writePacket(pcm,0,carrier.profile,address(size,y,speed,passes))
        carrier.marker.pcm.copyInto(pcm)
        Calibration.fadePacket(pcm,0,carrier.profile)
        var phase = 0.0
        var pos = header
        for (value in Scan.components(y,pixels,size.width)) {
            val delta = STEP*(carrier.center+(value.coerceIn(0.0,255.0)-127.5)*SWING/127.5)
            repeat(speed.cell) {
                pcm[pos++] = (14000*sin(phase)).roundToInt().toShort()
                phase += delta
                if (phase>=2*PI) phase -= 2*PI
            }
        }
        for (i in 0 until 12) {
            val j = pcm.lastIndex-i
            pcm[j] = (pcm[j]*i/12).toShort()
        }
        if (band==Fsk.Band.QUIET) for (i in pcm.indices) pcm[i] = (pcm[i]/3).toShort()
        return pcm
    }

    // Mix both overlapping windows down to baseband before comparing their phases.
    private class Projection(center: Int, cell: Int) {
        private val lag = 12
        private val window = DoubleArray(cell-lag-6) { 1-cos(2*PI*it/(cell-lag-7)) }
        private val real = DoubleArray(cell) { cos(STEP*center*it) }
        private val imag = DoubleArray(cell) { -sin(STEP*center*it) }
        fun read(data: ShortArray, start: Int): Double {
            var a = 0.0
            var b = 0.0
            var c = 0.0
            var d = 0.0
            for (i in window.indices) {
                val j = i+3
                val first = data[start+j]*window[i]
                val second = data[start+j+lag]*window[i]
                a += first*real[j]
                b += first*imag[j]
                c += second*real[j+lag]
                d += second*imag[j+lag]
            }
            val angle = atan2(a*d-b*c,a*c+b*d)
            return (127.5+angle*127.5/(STEP*lag*SWING)).coerceIn(0.0,255.0)
        }
    }

    private data class Row(val size: Scan.Size, val y: Int, val speed: Speed, val passes: Passes)

    class Reader(private val line: (Scan.Size,Int,IntArray,Passes) -> Unit) {
        private val data = ShortArray(2*(header+192*2*Speed.FINE.cell))
        private var end = 0
        private var cursor = 0
        private var pending: Carrier? = null
        private var row: Row? = null
        var band: Fsk.Band? = null
            private set
        var speed: Speed? = null
            private set

        fun feed(input: ShortArray, count: Int = input.size) {
            require(count in 0..input.size)
            var offset = 0
            while (offset<count) {
                val n = minOf(count-offset,data.size-end)
                check(n>0)
                input.copyInto(data,end,offset,offset+n)
                offset += n
                end += n
                process()
                if (cursor>=4096) {
                    data.copyInto(data,0,cursor,end)
                    end -= cursor
                    cursor = 0
                }
            }
        }

        private fun readAddress(carrier: Carrier): Row? {
            val bytes = Calibration.demodulate(data,cursor,carrier.profile)
            val word = (bytes[0].toInt() and 255) or ((bytes[1].toInt() and 255) shl 8) or
                ((bytes[2].toInt() and 255) shl 16)
            val w = ((word ushr 15) and 127)*2
            val h = ((word ushr 8) and 127)*2
            val y = word and 255
            val rate = Speed.values().getOrNull(word ushr 22) ?: return null
            if (w !in 2..192 || h !in 2..192 || y>=h) return null
            val size = Scan.Size(w,h)
            val passes = Passes.values().firstOrNull { address(size,y,rate,it).contentEquals(bytes) }
                ?: return null
            return Row(size,y,rate,passes)
        }

        // Look for an isolated reflection of the row chirp in its 12 ms guard interval.
        // Only compensate a strong, distinct peak. Limit feedback on complex room responses.
        private val correlation = DoubleArray(481)
        private fun reduceEcho(stop: Int) {
            val n = Calibration.sync.length+576
            var energy = 1.0
            for (i in cursor until cursor+n) energy += data[i].toDouble()*data[i]
            var best = 96
            for (lag in 96..480) {
                var sum = 0.0
                for (i in cursor until cursor+n-lag) sum += data[i].toDouble()*data[i+lag]
                correlation[lag] = sum/energy
                if (abs(correlation[lag])>abs(correlation[best])) best = lag
            }
            val peak = correlation[best]
            if (abs(peak)<.15) return
            for (lag in 96..480) {
                if (abs(lag-best)>24 && abs(correlation[lag])>.7*abs(peak)) return
            }
            val gain = (peak*1.12).coerceIn(-.55,.55)
            for (i in cursor+header+best until stop) {
                val clean = data[i]-gain*data[i-best]
                data[i] = clean.toInt().coerceIn(-32768,32767).toShort()
            }
        }

        private fun process() {
            while (true) {
                if (pending==null) {
                    val last = minOf(cursor+2048,end-Calibration.sync.length)
                    if (last<cursor+96) return
                    for (carrier in carriers.values) {
                        if (band!=null && band!=carrier.band) continue
                        val mark = carrier.marker.find(data,cursor,last)
                        if (mark>=0) {
                            pending = carrier
                            cursor = mark
                            break
                        }
                    }
                    if (pending==null) {
                        cursor = last-48
                        continue
                    }
                }
                val carrier = checkNotNull(pending)
                if (end-cursor<header) return
                val info = row ?: readAddress(carrier)
                if (info==null) {
                    cursor += carrier.marker.length
                    pending = null
                    continue
                }
                row = info
                val stop = cursor+length(info.size,info.speed)
                if (end<stop) return
                band = carrier.band
                speed = info.speed
                reduceEcho(stop)
                val projection = carrier.projections.getValue(info.speed)
                val values = DoubleArray(info.size.width*2) {
                    projection.read(data,cursor+header+it*info.speed.cell)
                }
                line(info.size,info.y,Scan.rgb(values,info.size.width),info.passes)
                cursor = stop-MARGIN
                pending = null
                row = null
            }
        }
    }
}
