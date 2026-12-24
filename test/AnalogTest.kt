package acoup

import kotlin.math.abs
import kotlin.random.Random

fun main() {
    val size = Scan.Size(128,80)
    val source = Random(53)
    val colors = IntArray(size.width*size.height)
    for (i in colors.indices step 2) {
        colors[i] = source.nextInt(0x1000000)
        colors[i+1] = colors[i]
    }
    fun measure(band: Fsk.Band, speed: Analog.Speed?, echo: Double, drop: Boolean) {
        val random = Random(23)
        val monitor = InputMonitor()
        val rows = mutableListOf<Int>()
        var error = 0L
        fun receive(format: Scan.Size, y: Int, pixels: IntArray) {
            check(format==size)
            rows.add(y)
            for (x in pixels.indices) for (shift in 0..16 step 8) {
                error += abs((pixels[x] shr shift and 255)-(colors[y*size.width+x] shr shift and 255))
            }
        }
        val old = Scan.Decoder(::receive)
        val reader = Analog.Reader { format,y,pixels,_ -> receive(format,y,pixels) }
        val delay = ShortArray(264)
        var pos = 0
        var samples = 0
        fun play(data: ShortArray) {
            for (i in data.indices) {
                val v = data[i]
                val gain = if (band==Fsk.Band.QUIET) .15 else if (speed==null) .039 else .05
                val noise = if (echo>0) random.nextInt(-100,101) else 0
                data[i] = (gain*(v+echo*delay[pos])+noise).toInt().toShort()
                delay[pos] = v
                pos = (pos+1)%delay.size
            }
            var offset = 0
            while (offset<data.size) {
                val n = minOf(data.size-offset,random.nextInt(250,2049))
                val chunk = data.copyOfRange(offset,offset+n)
                reader.feed(chunk)
                if (speed==null) {
                    monitor.process(chunk,n)
                    old.feed(chunk,n)
                }
                offset += n
            }
        }
        play(ShortArray(12017))
        val expected = (0 until size.height).map(size::rowAt)
        for (y in expected) {
            val data = if (speed==null) Scan.encode(y,colors,size) else
                Analog.encode(size,y,colors,speed,band,Analog.Passes.TWO)
            if (drop && y==32) data.fill(0,0,5000)
            samples += data.size
            play(data)
        }
        play(ShortArray(9600))
        val mae = error.toDouble()/(rows.size*size.width*3)
        val seconds = if (speed==null) size.seconds else Analog.seconds(size,speed)
        println("$band $speed ${seconds}s echo=$echo rows=${rows.size} error=$mae")
        check(seconds==(samples+16800+47999)/48000)
        check(rows==expected.filterNot { drop && it==32 })
        check(reader.speed==speed && (speed==null || reader.band==band))
        val limit = when {
            echo==0.0 -> 1
            speed==null -> 40
            echo<.5 -> 5
            else -> 12
        }
        check(mae<limit)
    }
    for (echo in listOf(0.0,.2,.58)) {
        measure(Fsk.Band.STANDARD,null,echo,echo>0)
        for (band in Fsk.Band.values()) for (rate in Analog.Speed.values()) {
            measure(band,rate,echo,echo>0)
        }
    }
    for (shape in listOf(Scan.legacy,Scan.Size(192,120),Scan.Size(120,192),Scan.Size(110,110),Scan.Size(2,2))) {
        val input = IntArray(shape.width*shape.height) { source.nextInt(0x1000000) }
        for (band in Fsk.Band.values()) {
            val rows = mutableListOf<Int>()
            val decoder = Analog.Reader { format, y, pixels, _ ->
                check(format==shape && pixels.size==shape.width)
                rows.add(y)
            }
            val expected = (0 until shape.height).map(shape::rowAt)
            for (y in expected) {
                val row = Analog.encode(shape,y,input,Analog.Speed.BALANCED,band,Analog.Passes.TWO)
                // Approximate 50 ppm sample clock error with a periodic duplicated sample.
                decoder.feed(ShortArray(row.size+row.size/20000) { row[it-it/20000] })
            }
            decoder.feed(ShortArray(4096))
            check(rows==expected)
        }
    }
    println("Analog passed both bands, row loss, echo, portrait, landscape, square and clock drift")
}
