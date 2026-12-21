package acoup

import kotlin.random.Random

fun main() {
    val token = byteArrayOf(7,23,99)
    val timings = Fsk.Timing.values()
    val rng = Random(17)
    val size = Scan.Size(128,32)
    val image = Digital.pack(size,List(2) { rng.nextBytes(351).apply { fill(22,0,142) } })
    for (band in Fsk.Band.values()) {
        val signal = Adaptive.signal(band,token)
        val spans = timings.map { (48*48+135*it.profile.period) }
        val start = signal.size-spans.sum()
        check(signal.size==Adaptive.length)
        check(Adaptive.identify(signal,0,band)?.contentEquals(token)==true)
        for (lost in 0..4) {
            val pcm = signal.copyOf()
            pcm.fill(0,start,start+spans.take(lost).sum())
            val expected = timings[lost.coerceAtMost(3)]
            val seen = mutableListOf<Int>()
            val receiver = Fsk.Reader { id,data ->
                check(image.packets.first { it.id==id }.data.contentEquals(data))
                seen.add(id)
            }
            val input = ShortArray(1337)+pcm+ShortArray(14000)
            for (i in input.indices step 2048) receiver.feed(input.copyOfRange(i,minOf(i+2048,input.size)))
            val advice = checkNotNull(receiver.takeAdvice())
            println("$band · $lost muted · ${advice.timing.label}")
            check(advice.band==band && advice.timing==expected && receiver.takeAdvice()==null)
            check(advice.verified==(lost<4))
            check(receiver.timing==null && seen.isEmpty())
            val answers = Adaptive.Answers(token,band)
            val stale = Adaptive.Answers(byteArrayOf(7,23,98),band)
            val reply = Adaptive.reply(advice)
            var result: Fsk.Timing? = null
            for (i in reply.indices step 997) {
                val part = reply.copyOfRange(i,minOf(i+997,reply.size))
                check(stale.feed(part,part.size)==null)
                if (result==null) result = answers.feed(part,part.size)
            }
            check(result==expected)
            // Losing the first three attempts must still leave a complete reply.
            val lastOnly = reply.copyOfRange(reply.size-Receipt.signal(advice.key,true,band).size,reply.size)
            val delayed = ShortArray(48000)+lastOnly
            val late = Adaptive.Answers(token,band)
            var recovered: Fsk.Timing? = null
            for (i in delayed.indices step 997) {
                val part = delayed.copyOfRange(i,minOf(i+997,delayed.size))
                if (recovered==null) recovered = late.feed(part,part.size)
            }
            check(recovered==expected)
            val tx = Digital.Transfer(image,false,Fsk.Timing.MS150,band)
            val chosen = if (lost==0) tx else tx.atTiming(expected)
            chosen.emit({true},{receiver.feed(it)},{})
            check(receiver.timing==chosen.timing && seen==image.packets.map { it.id })
        }
        // Simulate a weak first carrier masked by a stronger neighboring tone.
        val uneven = signal.copyOf()
        for (i in Adaptive.headerSize until Adaptive.headerSize+32*48) uneven[i] = (uneven[i]/3).toShort()
        val assisted = Fsk.Reader { _,_ -> }
        val plain = Fsk.Reader { _,_ -> }
        assisted.feed(uneven)
        check(checkNotNull(assisted.takeAdvice()).weights[0]>1.8)
        val block = Fsk.encode(ByteArray(Fsk.BLOCK),Fsk.Timing.MS200,band)
        val level = if (band==Fsk.Band.STANDARD) 14000 else 4666
        for (i in 36*48 until block.size-12*48 step 96) {
            var energy = 0.0
            for (j in 0 until 96) energy += block[i+j]*kotlin.math.cos(2*Math.PI*band.khz*j/48)
            if (energy>level*40) for (j in 0 until 96) {
                val other = kotlin.math.cos(2*Math.PI*(band.khz+1)*j/48)
                block[i+j] = (block[i+j]*.5+level*.65*other).toInt().toShort()
            }
        }
        plain.feed(block)
        assisted.feed(block)
        check(plain.valid==0 && assisted.valid==1) { "plain=${plain.valid}, adjusted=${assisted.valid}" }
        val noisy = ShortArray(signal.size) { i ->
            val echo = if (i>=137) signal[i-137].toInt() else 0
            (.06*signal[i]+.01*echo+rng.nextInt(-65,66)).toInt().toShort()
        }
        check(Adaptive.identify(noisy,0,band)?.contentEquals(token)==true)
        val measured = Adaptive.measure(noisy,0,band,token)
        check(measured.weights.all { it in .5..2.0 })
        check(Adaptive.identify(ShortArray(Adaptive.headerSize),0,band)==null)
        check(Adaptive.Answers(token,band).feed(ShortArray(2048),2048)==null)
        println("$band · adaptive timing and fallback passed")
    }
}
