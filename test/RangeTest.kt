package acoup

import acoup.digital.Tones
import kotlin.math.*
import kotlin.random.Random

// Relative gain sweep, with high-frequency roll-off, rumble, noise and delayed reflection.
// The gains describe simulated PCM only. They are not calibrated to physical distance.
fun main() {
    val rng = Random(700)
    val data = rng.nextBytes(Tones.BYTES)
    val audio = Tones.encode(data)
    for (level in listOf(.04,.02,.01,.005,.0025)) {
        var ok = 0
        var syncs = 0
        repeat(12) { trial ->
            val input = ShortArray(audio.size+3600)
            val history = DoubleArray(133+trial)
            var smooth = 0.0
            for (i in input.indices) {
                val j = i - 1600 - trial
                val x = if (j in audio.indices) audio[j]*level else 0.0
                smooth += .22*(x-smooth)
                val at = i%history.size
                val v = smooth + .3*history[at] + rng.nextInt(-100,101) + 250*sin(2*PI*140*i/48000)
                history[at] = smooth
                input[i] = v.roundToInt().toShort()
            }
            val reader = Tones.Reader { check(it.contentEquals(data)); ok++ }
            for (i in input.indices step 2048) reader.feed(input.copyOfRange(i,minOf(i+2048,input.size)))
            syncs += reader.syncs
        }
        println("Gain $level sync=$syncs correct=$ok/12")
    }
}
