package acoup

import kotlin.random.Random

fun main() {
    for (band in Fsk.Band.values()) checkBand(band)
}

private fun checkBand(band: Fsk.Band) {
    val random = Random(11)
    val image = random.nextBytes(4)
    val other = random.nextBytes(4)
    fun detect(data: ShortArray, expected: ByteArray, reply: Boolean, chunk: Int): Boolean {
        val detector = Receipt.Detector(expected,reply,band)
        for (i in data.indices step chunk) {
            if (detector.feed(data.copyOfRange(i,minOf(data.size,i+chunk)))) return true
        }
        return false
    }
    for (reply in listOf(false,true)) {
        val signal = Receipt.signal(image,reply,band)
        val opposite = Fsk.Band.values().first { it!=band }
        check(!detect(Receipt.signal(image,reply,opposite),image,reply,2048))
        check(detect(signal,image,reply,2048))
        check(!detect(signal,other,reply,2048))
        check(!detect(signal,image,!reply,2048))
        check(!detect(ShortArray(Receipt.LISTEN),image,reply,2048))
        check(!detect(signal.copyOf(signal.size/2),image,reply,2048))
        repeat(40) { run ->
            val offset = random.nextInt(0,26000)
            val input = ShortArray(offset)+signal+ShortArray(4000)
            val room = ShortArray(input.size) { i ->
                val echo = if (i>=137) input[i-137].toInt() else 0
                (.05*input[i]+.015*echo+random.nextInt(-100,101)).toInt().toShort()
            }
            check(detect(room,image,reply,if (run%2==0) 2048 else 997))
        }
        println("Receipt reply=$reply passed 40 noisy trials and rejection checks")
    }
    val burst = Receipt.replyBurst(image,band)
    val single = Receipt.signal(image,true,band)
    check(Receipt.BEFORE_REPLY+burst.size<Receipt.LISTEN)
    check(detect(burst,image,true,2048))
    check(!detect(burst,other,true,2048))
    // Simulate late microphone startup and a clipped or missing first chirp.
    for (skip in listOf(1,530,single.size,single.size+4000)) {
        val tail = burst.copyOfRange(skip,burst.size)
        check(detect(tail,image,true,997))
    }
    val silent = Receipt.Detector(image,true,band)
    check(!silent.feed(ShortArray(2048)) && !silent.hasSamples)
    val mismatch = Receipt.Detector(other,true,band)
    for (i in single.indices step 512) {
        check(!mismatch.feed(single.copyOfRange(i,minOf(single.size,i+512))))
    }
    check(mismatch.hasSamples && mismatch.heardMarker)
    for (timing in Fsk.Timing.values()) {
        val probe = Digital.replyTest(timing,band)
        check(probe.isProbe && probe.count==2 && probe.backupAt==probe.count)
        for (miss in listOf(-1,0,1)) {
            var found = 0
            val reader = Fsk.Reader { id,data ->
                check(Digital.probeId(id,data)?.contentEquals(probe.imageId)==true)
                check(Digital.probeId(0,data)==null)
                found++
            }
            reader.feed(probe.intro)
            for (i in 0 until probe.count) if (i!=miss) reader.feed(probe.pcm(i))
            check(found==1 && reader.band==band && reader.timing==timing)
        }
    }
    println("$band · Late startup, silence, mismatched reply and test packets passed")
    val frame = Digital.pack(Scan.Size(128,48),List(3) { random.nextBytes(881).apply {
        for (i in 0 until 600) this[i] = i.toByte()
    } })
    for (timing in Fsk.Timing.values()) {
        val tx = Digital.Transfer(frame,false,timing,band)
        for (loss in listOf(-1,0,1)) {
            val receiver = Digital.Assembler({}, { _,_,_ -> true }, {})
            val reader = Fsk.Reader(receiver::accept)
            val ids = frame.packets.flatMap { p -> Robust.split(p,Fsk.BLOCK).map { p.id } }
            for (i in 0 until tx.backupAt) {
                val pcm = tx.pcm(i)
                if (ids[i]==loss) pcm.fill(0)
                reader.feed(pcm)
            }
            check(receiver.complete==(loss<0))
            if (receiver.complete) {
                check(receiver.imageId.contentEquals(tx.imageId))
                check(detect(Receipt.signal(tx.imageId,false,band),receiver.imageId,false,2048))
                check(detect(Receipt.signal(receiver.imageId,true,band),tx.imageId,true,2048))
            } else {
                reader.feed(Receipt.signal(tx.imageId,false,band))
                reader.feed(ShortArray(Receipt.LISTEN))
                tx.emitRange(tx.backupAt,tx.count,{true},{ reader.feed(it) },{})
                check(receiver.backupReceived)
                check(receiver.complete==(loss==0))
            }
        }
    }
    println("$band · All timings passed complete, missing header and missing strip checks")
}
