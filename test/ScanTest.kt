package acoup

import kotlin.math.abs
import kotlin.random.Random

fun main() {
    val random = Random(13)
    val colors = IntArray(128*96)
    for (i in colors.indices step 2) {
        colors[i] = random.nextInt(0x1000000)
        colors[i+1] = colors[i]
    }
    val rows = mutableListOf<Int>()
    var error = 0L
    val decoder = Scan.Decoder { _, y, pixels ->
        rows.add(y)
        pixels.forEachIndexed { x, pixel ->
            for (shift in listOf(0,8,16)) {
                error += abs((pixel shr shift and 255) - (colors[y*128+x] shr shift and 255))
            }
        }
    }
    val noise = ShortArray(50003) { random.nextInt(-700,701).toShort() }
    decoder.feed(noise, noise.size)
    val expected = (0 until 96).map(Scan::rowAt).filter { it != 32 }
    repeat(96) {
        val y = Scan.rowAt(it)
        val row = Scan.encode(y, colors)
        if (y == 32) row.fill(0, 0, 4000)
        for (j in row.indices) row[j] = (row[j] + random.nextInt(-700,701)).toShort()
        decoder.feed(row, row.size)
    }
    decoder.feed(noise, noise.size)
    val mae = error / (rows.size*128*3.0)
    println("Rows ${rows.size}, mean channel error $mae")
    check(rows == expected)
    check(mae < 5)
    roomTest(colors)
    for (limit in listOf(128,192)) {
        for ((w,h) in listOf(1280 to 800,800 to 1280,100 to 100,1920 to 1080)) {
            val size = Scan.fit(w,h,limit)
            roomTest(IntArray(size.width*size.height) { random.nextInt(0x1000000) },size)
        }
    }
    for (hz in listOf(500,1000,2000,3000,4000)) {
        val monitor = InputMonitor()
        val tone = ShortArray(9600) { (300*kotlin.math.sin(2*Math.PI*hz*it/48000)).toInt().toShort() }
        monitor.process(tone, tone.size)
        val r = monitor.read()
        check(r.hz == hz && r.amplitude in 298.0..301.0)
    }
    println("Five tone checks passed")
}

// Echo delayed by 5.5 ms, with low microphone gain and background noise.
private fun roomTest(colors: IntArray, size: Scan.Size = Scan.legacy) {
    val rng = Random(45)
    val rows = mutableListOf<Int>()
    val decoder = Scan.Decoder { format, y, pixels -> check(format == size && pixels.size == size.width); rows.add(y) }
    val history = ShortArray(264)
    val monitor = InputMonitor()
    var pos = 0
    fun play(data: ShortArray) {
        for (i in data.indices) {
            val sample = data[i]
            data[i] = (.05 * sample + .029 * history[pos] + rng.nextInt(-250,251)).toInt().toShort()
            history[pos] = sample
            pos = (pos + 1) % history.size
        }
        var offset = 0
        while (offset < data.size) {
            val part = data.copyOfRange(offset, minOf(offset + 2048, data.size))
            monitor.process(part, part.size)
            decoder.feed(part, part.size)
            offset += part.size
        }
    }
    play(ShortArray(48017))
    val expected = (0 until size.height).map(size::rowAt)
    for (y in expected) play(Scan.encode(y, colors,size))
    play(ShortArray(48000))
    println("Echo test $size ${size.seconds}s: ${rows.size} rows, ${rows.distinct().size} unique")
    check(rows == expected)
}
