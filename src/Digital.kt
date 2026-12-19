package acoup

import acoup.digital.Modem
import acoup.digital.Tones
import java.util.zip.CRC32

/** A frame has a shared JPEG prefix, one packet per strip, then a backup prefix. */
object Digital {
    const val ROWS = 16
    const val GAP = 960
    private const val BACKUP = 255
    private const val META = 8
    data class Packet(val id: Int, val data: ByteArray) {
        fun pcm() = Modem.encode(id,data)
    }
    data class Frame(val packets: List<Packet>) {
        val samples = 16800 + packets.sumOf { Modem.samples(it.data.size) + GAP }
        val seconds = (samples + Modem.RATE - 1) / Modem.RATE
    }

    class Transfer(frame: Frame, val robust: Boolean) {
        private val packets = frame.packets
        private val blocks = if (robust) packets.flatMap(Robust::split) else emptyList()
        val count = if (robust) blocks.size else packets.size
        val intro = if (robust) Tones.leadIn else ShortArray(0)
        val samples = if (robust) 16800 + intro.size + count*(Tones.samples+GAP) else frame.samples
        val seconds = (samples + Modem.RATE - 1) / Modem.RATE
        fun emit(active: () -> Boolean, play: (ShortArray) -> Unit, progress: (Int) -> Unit) {
            play(intro)
            val gap = ShortArray(GAP)
            for (i in 0 until count) {
                if (!active()) break
                play(pcm(i))
                play(gap)
                progress(i+1)
            }
        }

        fun pcm(i: Int) = if (robust) Tones.encode(blocks[i]) else packets[i].pcm()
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
            if (id == BACKUP) finish()
        }
    }
}
