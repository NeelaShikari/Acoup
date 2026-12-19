package acoup
import acoup.digital.Tones
import kotlin.random.Random

fun main() {
    val rng = Random(83)
    val data = rng.nextBytes(Tones.BYTES)
    val audio = Tones.encode(data)
    var success = 0
    for (i in 0 until 24) {
        val offset = 300+i
        val pcm = ShortArray(audio.size+1200)
        val gap = 5000+rng.nextInt(42000)
        for (j in audio.indices) {
            val v = audio[j]*.06 + (if (j>=137) audio[j-137]*.017 else 0.0)
            if (j !in gap until gap+480) pcm[offset+j] = (v + rng.nextInt(-200,201)).toInt().toShort()
        }
        val reader = Tones.Reader { check(it.contentEquals(data)); success++ }
        for (p in pcm.indices step 1024) reader.feed(pcm.copyOfRange(p,minOf(p+1024,pcm.size)))
    }
    println("10 ms dropout, noise, echo, varied alignment: $success/24")
    check(success==24)
}
