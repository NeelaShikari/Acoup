package acoup

import acoup.digital.Trellis
import kotlin.math.*
import kotlin.random.Random

/** Deterministic sound-only link test. No photograph or microphone recording is saved. */
object Calibration {
    const val RATE = 48000
    const val TRIALS = 5
    const val BYTES = 24
    private const val MS = RATE / 1000
    private const val SLOT = 220 * MS
    private const val LEAD = 450 * MS
    private const val QUIET = 180 * MS
    private const val GAP = 12 * MS
    private val payloads = List(TRIALS) { Random(850+it).nextBytes(BYTES) }
    private val steps = Trellis.steps(BYTES)

    data class Profile(val fsk: Boolean, val khz: Int, val period: Int) {
        val label get() = if (fsk) "4-FSK $khz–${khz+3}" else "DQPSK $khz"
        val duration get() = if (period == 24) "0.5" else (period/MS).toString()
    }
    val profiles = listOf(1,2,5).flatMap { k -> listOf(48,96).map { Profile(true,k,it) } } +
        listOf(2,4,6).flatMap { k -> listOf(24,48,96).map { Profile(false,k,it) } }

    // Distinct rising and falling chirps mark the sweep and each short packet.
    private class Marker(ms: Int, private val from: Int, private val to: Int) {
        val length = ms*MS
        private fun phase(i: Int) = 2*PI*i/RATE*(from + (to-from)*i/(2.0*length))
        private val re = DoubleArray(length) { cos(phase(it)) }
        private val im = DoubleArray(length) { sin(phase(it)) }
        val pcm = ShortArray(length) { (im[it]*14000).roundToInt().toShort() }

        fun find(input: ShortArray, first: Int, last: Int): Int {
            var best = .095
            var found = -1
            fun search(at: Int) {
                var x = 0.0
                var y = 0.0
                var energy = 1.0
                for (i in 0 until length step 4) {
                    val sample = input[at+i].toDouble()
                    x += sample*re[i]
                    y += sample*im[i]
                    energy += sample*sample
                }
                val score = 8*(x*x+y*y)/(energy*length)
                if (score>best) {
                    found = at
                    best = score
                }
            }
            for (at in first..last step 6) search(at)
            if (found >= 0) for (at in maxOf(first,found-6)..minOf(last,found+6)) search(at)
            return found
        }
    }

    private val start = Marker(80,1400,4400)
    private val sync = Marker(24,4400,1400)
    private val sweepAt = start.length+QUIET
    private val packetsAt = sweepAt+8*SLOT
    private fun span(p: Profile) = sync.length + GAP + (steps+1)*p.period + GAP
    private val length = packetsAt + TRIALS*profiles.sumOf(::span) + 200*MS
    val seconds = ceil((length+LEAD).toDouble()/RATE).toInt()

    private val cosine = Array(9) { k -> DoubleArray(96) { cos(2*PI*k*it/MS) } }
    private val sine = Array(9) { k -> DoubleArray(96) { sin(2*PI*k*it/MS) } }

    fun signal(): ShortArray {
        val pcm = ShortArray(LEAD+length)
        start.pcm.copyInto(pcm,LEAD)
        for (k in 1..8) {
            val at = LEAD+sweepAt+(k-1)*SLOT
            for (i in 0 until SLOT-GAP) {
                val envelope = minOf(1.0,i/240.0,(SLOT-GAP-i)/240.0)
                pcm[at+i] = (14000*envelope*sine[k][i%MS]).roundToInt().toShort()
            }
        }
        var at = LEAD+packetsAt
        for (p in profiles) for (payload in payloads) {
            sync.pcm.copyInto(pcm,at)
            var cursor = at+sync.length+GAP
            val turns = Trellis.encode(payload)
            var phase = 0
            for (t in -1 until steps) {
                val turn = if (t<0) 0 else turns[t]
                val k = if (p.fsk) p.khz+turn else p.khz
                if (!p.fsk) phase = (phase+turn) and 3
                for (j in 0 until p.period) {
                    val value = when (phase) {
                        0 -> cosine[k][j]
                        1 -> -sine[k][j]
                        2 -> -cosine[k][j]
                        else -> sine[k][j]
                    }
                    pcm[cursor++] = (14000*value).roundToInt().toShort()
                }
            }
            at += span(p)
        }
        return pcm
    }

    data class Tone(val khz: Int, val dbfs: Int, val rise: Int)
    data class Score(val profile: Profile, val passed: Int, val missed: Int, val errors: Int)
    data class Report(val tones: List<Tone>, val scores: List<Score>, val clipped: Boolean)

    /** Locate the sweep once. Keep just the test interval in RAM, including a drift margin. */
    class Capture {
        private val pcm = ShortArray(length+8192)
        private var end = 0
        var locked = false
            private set
        val progress get() = if (locked) minOf(100,end*100/length) else 0
        fun feed(chunk: ShortArray, count: Int): Boolean {
            require(count in 0..chunk.size && count<=8192)
            val n = minOf(count,pcm.size-end)
            chunk.copyInto(pcm,end,0,n)
            end += n
            if (!locked && end>=start.length+96) {
                val found = start.find(pcm,0,end-start.length)
                val remove = if (found>=0) found else end-start.length-96
                pcm.copyInto(pcm,0,remove,end)
                end -= remove
                locked = found>=0
            }
            return locked && end>=length
        }

        private fun level(at: Int, khz: Int): Double {
            // Mean tone power over five independent 20 ms windows.
            var total = 0.0
            for (window in 0..4) {
                var x = 0.0
                var y = 0.0
                for (i in 0 until 20*MS) {
                    val sample = pcm[at+window*20*MS+i]
                    x += sample*cosine[khz][i%MS]
                    y += sample*sine[khz][i%MS]
                }
                total += x*x+y*y
            }
            return maxOf(1.0,total*4/5/(20*MS)/(20*MS))
        }

        fun report(): Report {
            check(locked && end>=length)
            val tones = (1..8).map { k ->
                val power = level(sweepAt+(k-1)*SLOT+50*MS,k)
                val floor = level(start.length+50*MS,k)
                Tone(k,(10*log10(power/1073741824)).roundToInt(),(10*log10(power/floor)).roundToInt())
            }
            var at = packetsAt
            var drift = 0
            val scores = profiles.map { p ->
                var passed = 0
                var missed = 0
                var errors = 0
                for (payload in payloads) {
                    val predicted = at+drift
                    val mark = sync.find(pcm,predicted-6*MS,predicted+6*MS)
                    if (mark<0 || mark+span(p)>end) missed++ else {
                        drift = (mark-at).coerceIn(-100*MS,100*MS)
                        val result = demodulate(p,mark+sync.length+GAP)
                        if (result.contentEquals(payload)) passed++
                        for (i in payload.indices) {
                            errors += ((payload[i].toInt() xor result[i].toInt()) and 255).countOneBits()
                        }
                    }
                    at += span(p)
                }
                Score(p,passed,missed,errors)
            }
            return Report(tones,scores,pcm.count { abs(it.toInt())>=32760 }>RATE/100)
        }

        private fun demodulate(p: Profile, at: Int): ByteArray {
            val decoder = Trellis.Decoder(BYTES)
            val metric = DoubleArray(4)
            var lastX = 0.0
            var lastY = 0.0
            for (t in -1 until steps) {
                val pos = at+(t+1)*p.period
                var sum = 1.0
                for (k in p.khz..(if (p.fsk) p.khz+3 else p.khz)) {
                    var x = 0.0
                    var y = 0.0
                    for (j in 0 until p.period) {
                        val s = pcm[pos+j]
                        x += s*cosine[k][j]
                        y -= s*sine[k][j]
                    }
                    if (p.fsk) {
                        metric[k-p.khz] = x*x+y*y
                        sum += x*x+y*y
                    } else {
                        metric[0] = lastX*x+lastY*y
                        metric[1] = lastX*y-lastY*x
                        metric[2] = -metric[0]
                        metric[3] = -metric[1]
                        lastX = x
                        lastY = y
                    }
                }
                if (p.fsk) for (k in 0..3) metric[k] /= sum
                if (t>=0) decoder.push(t,metric)
            }
            return decoder.result()
        }
    }
}
