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
    enum class Test(val title: String, val sweep: IntRange) {
        QUICK("Quick",1..8), SPEED("Speed",1..8), HIGH("High band",10..22)
    }
    data class Profile(val tones: Int, val khz: Int, val period: Int, val bytes: Int = BYTES) {
        val fsk get() = tones > 0
        val label get() = if (fsk) "$tones-FSK $khz–${khz+tones-1}" else "DQPSK $khz"
        val duration get() = (period.toDouble()/MS).toString().removeSuffix(".0")
        val symbols = if (tones==8) Trellis.steps(bytes)*2/3 else Trellis.steps(bytes)
        init {
            require(tones in listOf(0,4,8) && khz>=1 && khz+maxOf(1,tones)-1<=22)
            require(tones!=8 || Trellis.steps(bytes)%3==0)
        }
    }

    private val quick = listOf(1,2,5).flatMap { k -> listOf(48,96).map { Profile(4,k,it) } } +
        listOf(2,4,6).flatMap { k -> listOf(24,48,96).map { Profile(0,k,it) } }
    private val speed = listOf(24,96).flatMap { bytes ->
        listOf(4,8).flatMap { tones ->
            listOf(60,72,84,96).map { Profile(tones,if (tones==4) 2 else 1,it,bytes) }
        }
    }
    private val high = listOf(2,14,16,17,18).flatMap { k ->
        listOf(72,96).map { Profile(4,k,it,96) }
    }
    private val payloads = listOf(24,96).associateWith { size ->
        List(TRIALS) { Random(850+it).nextBytes(size) }
    }
    private fun profiles(test: Test) = when (test) {
        Test.QUICK -> quick
        Test.SPEED -> speed
        Test.HIGH -> high
    }

    // Distinct rising and falling chirps mark the sweep and each short packet.
    internal class Marker(ms: Int, private val from: Int, private val to: Int) {
        val length = ms*MS
        // Near-ultrasound chirps need full-rate correlation to avoid folding into lower bands.
        private val stride = if (maxOf(from,to)>6000) 1 else 4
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
                for (i in 0 until length step stride) {
                    val sample = input[at+i].toDouble()
                    x += sample*re[i]
                    y += sample*im[i]
                    energy += sample*sample
                }
                val score = 2*stride*(x*x+y*y)/(energy*length)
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
    private val speedStart = Marker(80,850,5600)
    private val highStart = Marker(80,5100,1650)
    private val highMarkers = high.filter { it.khz>8 }.associate {
        it.khz to Marker(24,(it.khz+3)*1000,it.khz*1000)
    }
    internal fun marker(p: Profile) = highMarkers[p.khz] ?: sync
    internal val sync = Marker(24,4400,1400)
    private val sweepAt = start.length+QUIET
    private fun packetsAt(test: Test) = sweepAt+test.sweep.count()*SLOT
    internal fun span(p: Profile) = sync.length + GAP + (p.symbols+1)*p.period + GAP
    private fun length(test: Test) = packetsAt(test) + TRIALS*profiles(test).sumOf(::span) + 200*MS
    fun seconds(test: Test) = ceil((length(test)+LEAD).toDouble()/RATE).toInt()

    private val cosine = Array(23) { k -> DoubleArray(96) { cos(2*PI*k*it/MS) } }
    private val sine = Array(23) { k -> DoubleArray(96) { sin(2*PI*k*it/MS) } }

    fun signal(test: Test = Test.QUICK): ShortArray {
        val pcm = ShortArray(LEAD+length(test))
        val marker = when (test) {
            Test.QUICK -> start
            Test.SPEED -> speedStart
            Test.HIGH -> highStart
        }
        marker.pcm.copyInto(pcm,LEAD)
        for ((index,k) in test.sweep.withIndex()) {
            val at = LEAD+sweepAt+index*SLOT
            for (i in 0 until SLOT-GAP) {
                val envelope = minOf(1.0,i/240.0,(SLOT-GAP-i)/240.0)
                pcm[at+i] = (14000*envelope*sine[k][i%MS]).roundToInt().toShort()
            }
        }
        var at = LEAD+packetsAt(test)
        for (p in profiles(test)) for (payload in payloads.getValue(p.bytes)) {
            writePacket(pcm,at,p,payload)
            if (test==Test.HIGH) fadePacket(pcm,at,p)
            at += span(p)
        }
        if (test==Test.HIGH) for (i in pcm.indices) pcm[i] = (pcm[i]/3).toShort()
        return pcm
    }

    data class Tone(val khz: Int, val dbfs: Int, val rise: Int)
    data class Score(val profile: Profile, val passed: Int, val missed: Int, val errors: Int) {
        val bytesPerSecond get() = passed.toDouble()*profile.bytes*RATE/(TRIALS*span(profile))
    }
    data class Report(val test: Test, val tones: List<Tone>, val scores: List<Score>, val clipped: Boolean)

    /** Locate the sweep once. Keep just the test interval in RAM, including a drift margin. */
    class Capture {
        private val pcm = ShortArray(Test.values().maxOf(::length)+8192)
        var test: Test? = null
            private set
        private var required = 0
        private var end = 0
        var locked = false
            private set
        val progress get() = if (locked) minOf(100,end*100/required) else 0
        fun feed(chunk: ShortArray, count: Int): Boolean {
            require(count in 0..chunk.size && count<=8192)
            val n = minOf(count,pcm.size-end)
            chunk.copyInto(pcm,end,0,n)
            end += n
            if (!locked && end>=start.length+96) {
                val last = end-start.length
                val speedAt = speedStart.find(pcm,0,last)
                val quickAt = if (speedAt<0) start.find(pcm,0,last) else -1
                val found = when {
                    speedAt>=0 -> speedAt
                    quickAt>=0 -> quickAt
                    else -> highStart.find(pcm,0,last)
                }
                if (found>=0) {
                    val detected = when {
                        speedAt>=0 -> Test.SPEED
                        quickAt>=0 -> Test.QUICK
                        else -> Test.HIGH
                    }
                    test = detected
                    required = length(detected)
                }
                val remove = if (found>=0) found else end-start.length-96
                pcm.copyInto(pcm,0,remove,end)
                end -= remove
                locked = found>=0
            }
            return locked && end>=required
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
            check(locked && end>=required)
            val detected = checkNotNull(test)
            val tones = detected.sweep.mapIndexed { index,k ->
                val power = level(sweepAt+index*SLOT+50*MS,k)
                val floor = level(start.length+50*MS,k)
                Tone(k,(10*log10(power/1073741824)).roundToInt(),(10*log10(power/floor)).roundToInt())
            }
            var at = packetsAt(detected)
            var drift = 0
            val scores = profiles(detected).map { p ->
                var passed = 0
                var missed = 0
                var errors = 0
                for (payload in payloads.getValue(p.bytes)) {
                    val predicted = at+drift
                    val mark = marker(p).find(pcm,predicted-6*MS,predicted+6*MS)
                    if (mark<0 || mark+span(p)>end) missed++ else {
                        drift = (mark-at).coerceIn(-100*MS,100*MS)
                        val result = demodulate(pcm,mark,p)
                        if (result.contentEquals(payload)) passed++
                        for (i in payload.indices) {
                            errors += ((payload[i].toInt() xor result[i].toInt()) and 255).countOneBits()
                        }
                    }
                    at += span(p)
                }
                Score(p,passed,missed,errors)
            }
            return Report(detected,tones,scores,pcm.count { abs(it.toInt())>=32760 }>RATE/100)
        }

    }

    internal fun fadePacket(pcm: ShortArray, at: Int, p: Profile) {
        // Soften starts and stops without changing the timing or data symbols.
        fun fade(pos: Int, i: Int) { pcm[pos] = (pcm[pos]*i/MS).toShort() }
        for (i in 0 until MS) {
            fade(at+i,i)
            fade(at+sync.length-1-i,i)
            fade(at+sync.length+GAP+i,i)
            fade(at+span(p)-GAP-1-i,i)
        }
    }

    internal fun writePacket(pcm: ShortArray, at: Int, p: Profile, payload: ByteArray) {
        require(payload.size==p.bytes)
        marker(p).pcm.copyInto(pcm,at)
        var cursor = at+sync.length+GAP
        val pairs = Trellis.encode(payload)
        val turns = if (p.tones==8) EightFsk.pack(pairs) else pairs
        var phase = 0
        for (t in -1 until p.symbols) {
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
            // All periods are multiples of a quarter cycle at 1 kHz.
            if (p.fsk) phase = (phase+k*(p.period/12)) and 3
        }
    }

    internal fun demodulate(pcm: ShortArray, mark: Int, p: Profile, weights: DoubleArray? = null,
                            observe: ((Int,DoubleArray) -> Unit)? = null): ByteArray {
        val at = mark+sync.length+GAP
        val decoder = Trellis.Decoder(p.bytes)
        val metric = DoubleArray(maxOf(4,p.tones))
        val eight = if (p.tones==8) EightFsk(decoder) else null
        var lastX = 0.0
        var lastY = 0.0
        for (t in -1 until p.symbols) {
            val pos = at+(t+1)*p.period
            var sum = 1.0
            for (k in p.khz..(if (p.fsk) p.khz+p.tones-1 else p.khz)) {
                var x = 0.0
                var y = 0.0
                for (j in 0 until p.period) {
                    val s = pcm[pos+j]
                    x += s*cosine[k][j]
                    y -= s*sine[k][j]
                }
                if (p.fsk) {
                    val power = (x*x+y*y)*(weights?.get(k-p.khz) ?: 1.0)
                    metric[k-p.khz] = power
                    sum += power
                } else {
                    metric[0] = lastX*x+lastY*y
                    metric[1] = lastX*y-lastY*x
                    metric[2] = -metric[0]
                    metric[3] = -metric[1]
                    lastX = x
                    lastY = y
                }
            }
            if (p.fsk) for (k in metric.indices) metric[k] /= sum
            if (t>=0) {
                observe?.invoke(t,metric)
                if (eight!=null) eight.push(t,metric) else decoder.push(t,metric)
            }
        }
        return decoder.result()
    }
}
