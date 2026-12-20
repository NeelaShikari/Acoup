package acoup

import kotlin.random.Random

fun main() {
    for (test in Calibration.Test.values()) {
        val source = Calibration.signal(test)
        val random = Random(80)
        val silence = Calibration.Capture()
        repeat(80) {
            silence.feed(ShortArray(2048) { random.nextInt(-500,501).toShort() },2048)
            check(!silence.locked)
        }
        fun measure(pcm: ShortArray, chunk: Int): Calibration.Report {
            val capture = Calibration.Capture()
            val input = pcm + ShortArray(16000)
            for (i in input.indices step chunk) {
                val data = input.copyOfRange(i,minOf(i+chunk,input.size))
                if (capture.feed(data,data.size)) return capture.report()
            }
            error("Calibration not detected")
        }
        val clean = measure(source,2048)
        println("Duration ${Calibration.seconds(test)}s, scores ${clean.scores.map { it.passed }}")
        check(clean.test==test && clean.scores.all { it.passed==5 && it.errors==0 })
        if (test==Calibration.Test.SPEED) {
            check(clean.scores.size==16)
            val fastest = clean.scores.maxBy { it.bytesPerSecond }
            check(fastest.profile==Calibration.Profile(8,1,60,96))
            check(fastest.bytesPerSecond in 138.0..139.0)
        } else if (test==Calibration.Test.HIGH) {
            check(clean.scores.size==10)
            check(clean.tones.map { it.khz }==(10..22).toList())
            check(clean.scores.map { it.profile.khz }.distinct()==listOf(2,14,16,17,18))
            check(clean.scores.all { it.profile.bytes==96 })
            val blocked = source.copyOf()
            // Keep the reference, then remove all four high bands including their chirps.
            val highSamples = clean.scores.drop(2).sumOf {
                (48*48+(it.profile.symbols+1)*it.profile.period)*Calibration.TRIALS
            }
            blocked.fill(0,source.size-Calibration.RATE/5-highSamples)
            val filtered = measure(blocked,2048)
            check(filtered.scores.take(2).all { it.passed==5 })
            check(filtered.scores.drop(2).all { it.missed==5 && it.passed==0 })
        } else check(clean.scores.size==15)
        val levels = if (test==Calibration.Test.HIGH) -18..-16 else -8..-6
        check(clean.tones.all { it.dbfs in levels })
        val room = ShortArray(source.size) { i ->
            val direct = source[i-i/20000]
            val echo = if(i>=137) source[i-137-i/20000].toInt() else 0
            (.05*direct + .01*echo + random.nextInt(-100,101)).toInt().toShort()
        }
        val received = measure(room,1531)
        println("Room ${received.scores.map { it.passed }}")
        check(received.scores.all { it.passed==5 })
        val mute = source.copyOf()
        mute.fill(0,48000*4,48000*6)
        val lost = measure(mute,997)
        println("Dropout ${lost.scores.map { it.passed }}")
        check(lost.scores.sumOf { it.missed }>0 && lost.scores.last().passed==5)
        check(lost.scores.zip(clean.scores).any { (a,b) -> a.missed>0 && a.bytesPerSecond<b.bytesPerSecond })
    }
}
