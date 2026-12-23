package acoup

import acoup.digital.Modem
import acoup.digital.Tones
import java.util.zip.CRC32

/** A frame has a shared JPEG prefix, one packet per strip, then a backup prefix. */
object Digital {
    const val ROWS = 16
    const val GAP = 960
    private const val PROBE = 254
    private val probeTag = byteArrayOf(65,67,75,1)
    private const val BACKUP = 255
    private const val META = 8
    data class Packet(val id: Int, val data: ByteArray) {
        fun pcm() = Modem.encode(id,data)
    }
    data class Frame(val packets: List<Packet>, val quality: Int = 85, val savingsPercent: Int = 0) {
        val samples = 16800 + packets.sumOf { Modem.samples(it.data.size) + GAP }
        val seconds = (samples + Modem.RATE - 1) / Modem.RATE
    }

    fun replyTest(timing: Fsk.Timing, band: Fsk.Band): Transfer {
        val id = kotlin.random.Random.nextBytes(4)
        return Transfer(Frame(listOf(Packet(PROBE,probeTag+id))),false,timing,band)
    }

    fun probeId(id: Int, data: ByteArray): ByteArray? =
        if (id==PROBE && data.size==META && data.copyOf(4).contentEquals(probeTag))
            data.copyOfRange(4,META) else null

    class Transfer(private val frame: Frame, val robust: Boolean, val timing: Fsk.Timing? = null,
                   val band: Fsk.Band = Fsk.Band.STANDARD) {
        init { require(!robust || timing==null) }
        private val packets = frame.packets
        private val blocks = when {
            timing!=null -> packets.flatMap { Robust.split(it,Fsk.BLOCK) }
            robust -> packets.flatMap { Robust.split(it) }
            else -> emptyList()
        }
        val count = if (blocks.isEmpty()) packets.size else blocks.size
        val isProbe = packets.size==1 && packets.first().id==PROBE
        val backupAt = if (timing==null || isProbe) count else count-Robust.split(packets.last(),Fsk.BLOCK).size
        val imageId get() = packets.first().data.copyOfRange(4,META)
        val intro = when {
            timing!=null && band==Fsk.Band.QUIET -> Fsk.quietIntro
            robust || timing!=null -> Tones.leadIn
            else -> ShortArray(0)
        }
        private val gapSamples = if (timing!=null) 0 else GAP
        val samples = when {
            timing!=null -> 16800 + intro.size + count*timing.length
            robust -> 16800 + intro.size + count*(Tones.samples+GAP)
            else -> frame.samples
        }
        val seconds = (samples + Modem.RATE - 1) / Modem.RATE
        val confirmedSeconds = if (timing==null) seconds else
            (samples-(count-backupAt)*timing.length+Modem.RATE-1)/Modem.RATE+2

        fun atTiming(choice: Fsk.Timing) =
            if (choice==timing) this else Transfer(frame,false,choice,band)

        fun autoRange(): String {
            val base = 16800+intro.size
            fun secondsAt(blocks: Int, rate: Fsk.Timing) =
                (base+blocks*rate.length+Modem.RATE-1)/Modem.RATE
            val fast = secondsAt(backupAt,Fsk.Timing.MS125)+5
            val slow = secondsAt(count,Fsk.Timing.MS200)+7
            return "$fast–$slow"
        }

        fun emit(active: () -> Boolean, play: (ShortArray) -> Unit, progress: (Int) -> Unit) {
            emitRange(0,count,active,play,progress)
        }

        fun emitRange(from: Int, end: Int, active: () -> Boolean,
                      play: (ShortArray) -> Unit, progress: (Int) -> Unit) {
            if (from==0) play(intro)
            val gap = ShortArray(gapSamples)
            for (i in from until end) {
                if (!active()) break
                play(pcm(i))
                play(gap)
                progress(i+1)
            }
        }

        fun pcm(i: Int) = when {
            timing!=null -> Fsk.encode(blocks[i],timing,band)
            robust -> Tones.encode(blocks[i])
            else -> packets[i].pcm()
        }
    }

    fun pack(size: Scan.Size, strips: List<ByteArray>): Frame {
        require(strips.size == (size.height+ROWS-1)/ROWS)
        val first = strips.first()
        // Android JPEG encoders can produce different Huffman tables on different strips.
        // Share only identical bytes and leave the remaining tables with each strip.
        var common = minOf(640, strips.minOf { it.size }-2)
        require(common >= 2)
        for (strip in strips) {
            var n = 0
            while (n < common && strip[n] == first[n]) n++
            common = n
        }
        require(common >= 2)
        val hash = CRC32().apply { strips.forEach { update(it) } }.value
        val tag = byteArrayOf(65, 5, size.width.toByte(), size.height.toByte()) +
            ByteArray(4) { (hash ushr (8*it)).toByte() }
        val prefix = tag + first.copyOf(common)
        val packets = mutableListOf(Packet(0,prefix))
        for ((i, bytes) in strips.withIndex()) {
            val data = tag + bytes.copyOfRange(common,bytes.size)
            require(data.size <= 8192)
            packets.add(Packet(i+1,data))
        }
        packets.add(Packet(BACKUP,prefix))
        return Frame(packets)
    }

    class Assembler(
        val begin: (Scan.Size) -> Unit,
        val strip: (Scan.Size, Int, ByteArray) -> Boolean,
        val finish: () -> Unit
    ) {
        private var tag = byteArrayOf()
        private var prefix: ByteArray? = null
        private var parts = arrayOfNulls<ByteArray>(0)
        private var drawn = BooleanArray(0)
        val complete get() = drawn.isNotEmpty() && drawn.all { it }
        val imageId get() = tag.copyOfRange(4,META)
        var backupReceived = false
            private set
        var packets = 0
            private set

        fun accept(id: Int, data: ByteArray) {
            if (data.size <= META || data[0].toInt()!=65 || data[1].toInt()!=5) return
            val w = data[2].toInt() and 255
            val h = data[3].toInt() and 255
            if (w !in 2..192 || h !in 2..192 || w%2!=0 || h%2!=0) return
            val size = Scan.Size(w,h)
            val count = (h+ROWS-1)/ROWS
            if (id !in 0..count && id != BACKUP) return
            val key = data.copyOf(META)
            if (!key.contentEquals(tag)) {
                if (id == BACKUP) return
                backupReceived = false
                tag = key
                prefix = null
                parts = arrayOfNulls(count)
                drawn = BooleanArray(count)
                packets = 0
                begin(size)
            }
            packets++
            val content = data.copyOfRange(META,data.size)
            if (id == 0 || id == BACKUP) prefix = content else parts[id-1] = content
            val header = prefix ?: return
            for (i in parts.indices) {
                val bytes = parts[i] ?: continue
                if (!drawn[i]) drawn[i] = strip(size, i*ROWS, header+bytes)
            }
            if (id == BACKUP) {
                backupReceived = true
                finish()
            }
        }
    }
}
