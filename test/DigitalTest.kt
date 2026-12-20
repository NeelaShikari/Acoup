package acoup

import acoup.digital.Modem
import java.awt.image.BufferedImage
import java.io.*
import javax.imageio.*
import javax.imageio.stream.MemoryCacheImageOutputStream
import javax.sound.sampled.*
import kotlin.random.Random

fun main(args: Array<String>) {
    val source = ImageIO.read(File(args[0]))
    val size = Scan.Size(192,120)
    val original = BufferedImage(size.width,size.height,BufferedImage.TYPE_INT_RGB)
    val g = original.createGraphics()
    g.drawImage(source.getScaledInstance(192,120,java.awt.Image.SCALE_AREA_AVERAGING),0,0,null)
    g.dispose()
    val bars = BufferedImage(128,64,BufferedImage.TYPE_INT_RGB)
    val palette = intArrayOf(0xffffff,0xffff00,0x00ffff,0x00ff00,0xff00ff,0xff0000,0x0000ff,0x888888)
    for (x in 0 until bars.width) for (y in 0 until bars.height)
        bars.setRGB(x,y,palette[(x/16+y/16)%8])
    for (image in listOf(original,bars)) {
        val shape = Scan.Size(image.width,image.height)
        val strips = (0 until shape.height step Digital.ROWS).map { y ->
            val strip = BufferedImage(shape.width,Digital.ROWS,BufferedImage.TYPE_INT_RGB)
            val graphics = strip.createGraphics()
            graphics.drawImage(image,0,-y,null)
            graphics.dispose()
            val bytes = ByteArrayOutputStream()
            val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
            try {
                MemoryCacheImageOutputStream(bytes).use {
                    writer.output = it
                    val params = writer.defaultWriteParam
                    params.compressionMode = ImageWriteParam.MODE_EXPLICIT
                    params.compressionQuality = .85f
                    writer.write(null,IIOImage(strip,null,null),params)
                }
            } finally { writer.dispose() }
            bytes.toByteArray()
        }
        val frame = Digital.pack(shape,strips)
        for (band in Fsk.Band.values()) for (timing in Fsk.Timing.values()) checkFsk(frame,strips,timing,band)
        checkRobust(frame, strips, if (image === bars) File(args[2]) else null)
        val pcm = ShortArray(frame.samples)
        var pos = 12000
        val positions = mutableListOf<Int>()
        for (packet in frame.packets) {
            positions.add(pos)
            val audio = packet.pcm()
            audio.copyInto(pcm,pos)
            pos += audio.size + Digital.GAP
        }
        check(pos + 4800 == pcm.size)
        if (image === bars) {
            val bytes = java.nio.ByteBuffer.allocate(2*pcm.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            bytes.asShortBuffer().put(pcm)
            val format = AudioFormat(48000f,16,1,true,false)
            AudioInputStream(bytes.array().inputStream(),format,pcm.size.toLong()).use {
                AudioSystem.write(it,AudioFileFormat.Type.WAVE,File(args[1]))
            }
        }
        for (loss in listOf(-1,0,2)) {
            val input = pcm.copyOf()
            if (loss >= 0) input.fill(0,positions[loss],positions[loss+1])
            val rng = Random(43)
            if (loss != -1) for (i in input.indices.reversed()) {
                val delay = if(i>=264) input[i-264].toInt() else 0
                input[i] = (.05*input[i]+.029*delay+rng.nextInt(-250,251)).toInt().toShort()
            }
            val seen = mutableSetOf<Int>()
            var finished = false
            val assembler = Digital.Assembler({check(it==shape)}, { _, y, data ->
                val i = y/Digital.ROWS
                check(seen.add(i) && data.contentEquals(strips[i]))
                check(ImageIO.read(data.inputStream()).width == shape.width)
                true
            }, { finished = true })
            val reader = Modem.Reader(assembler::accept)
            val analog = Scan.Decoder { _,_,_ -> error("False analog detection") }
            val monitor = InputMonitor()
            for (i in input.indices step 2048) {
                val chunk = input.copyOfRange(i,minOf(i+2048,input.size))
                reader.feed(chunk)
                monitor.process(chunk,chunk.size)
                if (assembler.packets==0) analog.feed(chunk,chunk.size)
            }
            println("$shape seconds=${pcm.size/48000.0} dropped=$loss received=$seen")
            check(finished && seen == strips.indices.filter { it+1 != loss }.toSet())
        }
    }
}

private fun checkRobust(frame: Digital.Frame, strips: List<ByteArray>, wav: File?) {
    val tx = Digital.Transfer(frame,true)
    val pcm = ShortArray(tx.samples)
    tx.intro.copyInto(pcm,12000)
    var at = 12000 + tx.intro.size
    for (i in 0 until tx.count) {
        val block = tx.pcm(i)
        block.copyInto(pcm,at)
        at += block.size + Digital.GAP
    }
    check(at+4800 == pcm.size)
    if (wav != null) {
        val bytes = java.nio.ByteBuffer.allocate(2*pcm.size).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bytes.asShortBuffer().put(pcm)
        val format = AudioFormat(48000f,16,1,true,false)
        AudioInputStream(bytes.array().inputStream(),format,pcm.size.toLong()).use {
            AudioSystem.write(it,AudioFileFormat.Type.WAVE,wav)
        }
    }
    for (drop in listOf(false,true)) {
        val input = pcm.copyOf()
        if (drop) {
            var offset = 12000 + tx.intro.size
            for (packet in frame.packets) {
                val length = acoup.digital.Tones.samples + Digital.GAP
                input.fill(0,offset,offset+length)
                offset += Robust.split(packet).size * length
            }
            val rng = Random(13)
            for (i in input.indices.reversed()) {
                val delay = if (i>=264) input[i-264].toInt() else 0
                input[i] = (.05*input[i]+.025*delay+rng.nextInt(-250,251)).toInt().toShort()
            }
        }
        var got = 0
        val asm = Digital.Assembler({}, { _,y,bytes ->
            check(bytes.contentEquals(strips[y/16]))
            got++
            true
        },{})
        val reader = acoup.digital.Tones.Reader(Robust.Join(asm::accept)::accept)
        val analog = Scan.Decoder { _,_,_ -> error("False analog lock") }
        val fast = Modem.Reader { _,_ -> error("False fast lock") }
        val monitor = InputMonitor()
        for (i in input.indices step 2048) {
            val chunk = input.copyOfRange(i,minOf(input.size,i+2048))
            if (reader.valid==0) fast.feed(chunk)
            reader.feed(chunk)
            monitor.process(chunk,chunk.size)
            if (reader.valid==0) analog.feed(chunk,chunk.size)
        }
        println("Robust: ${tx.seconds}s drop=$drop sync=${reader.syncs} valid=${reader.valid}/${tx.count} strips=$got/${strips.size}")
        check(got == strips.size && asm.packets==frame.packets.size)
    }
}

private fun checkFsk(frame: Digital.Frame, strips: List<ByteArray>, timing: Fsk.Timing, band: Fsk.Band) {
    val transfer = Digital.Transfer(frame,false,timing,band)
    val pcm = ShortArray(transfer.samples)
    var cursor = 12000
    transfer.emit({ true },{ data ->
        data.copyInto(pcm,cursor)
        cursor += data.size
    },{})
    check(cursor+4800==pcm.size)
    check(transfer.seconds==(pcm.size+47999)/48000)
    for (damaged in listOf(false,true)) {
        val rng = Random(10)
        val first = 12000+transfer.intro.size
        val input = if (!damaged) pcm else ShortArray(pcm.size) { i ->
            // Lose the first payload but keep its chirp. Include 50 ppm drift and a delayed reflection.
            val at = i-i/20000
            val direct = if (at in first+2304 until first+timing.length) 0 else pcm[at].toInt()
            val echo = if (at>=137) pcm[at-137].toInt() else 0
            (.05*direct + .01*echo + rng.nextInt(-100,101)).toInt().toShort()
        }
        var rows = 0
        var complete = false
        val assembler = Digital.Assembler({}, { _,y,bytes ->
            check(y==rows*Digital.ROWS && bytes.contentEquals(strips[rows]))
            rows++
            true
        },{ complete = true })
        val reader = Fsk.Reader(assembler::accept)
        val analog = Scan.Decoder { _,_,_ -> error("False analog lock") }
        val monitor = InputMonitor()
        var offset = 0
        while (offset<input.size) {
            val end = minOf(offset+rng.nextInt(256,2049),input.size)
            val chunk = input.copyOfRange(offset,end)
            reader.feed(chunk)
            if (reader.timing==null) {
                monitor.process(chunk,chunk.size)
                analog.feed(chunk,chunk.size)
            }
            offset = end
        }
        println("4-FSK $band ${timing.label} ${transfer.seconds}s damaged=$damaged valid=${reader.valid}/${transfer.count} strips=$rows")
        check(reader.band==band && reader.timing==timing && complete && rows==strips.size)
        check(reader.valid==transfer.count-(if (damaged) 1 else 0))
    }
}
