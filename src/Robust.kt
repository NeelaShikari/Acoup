package acoup

import acoup.digital.Tones
import java.util.zip.CRC32

/** Split each JPEG packet into small blocks with one XOR repair block per group. */
object Robust {
    private const val CHUNK = Tones.BYTES-8
    private fun checksum(id: Int, data: ByteArray) = CRC32().apply { update(id); update(data) }.value
    private fun xor(dest: ByteArray, source: ByteArray) {
        for (i in dest.indices) dest[i] = (dest[i].toInt() xor source[i].toInt()).toByte()
    }

    fun split(packet: Digital.Packet): List<ByteArray> {
        val data = packet.data
        val n = (data.size+CHUNK-1)/CHUNK
        val crc = checksum(packet.id,data)
        val header = ByteArray(4) { (crc ushr (8*it)).toByte() } +
            byteArrayOf(packet.id.toByte(),(data.size shr 8).toByte(),data.size.toByte())
        val parity = ByteArray(CHUNK)
        return List(n+1) { i ->
            val block = if (i==n) parity else {
                val part = ByteArray(CHUNK)
                data.copyInto(part,0,i*CHUNK,minOf(data.size,(i+1)*CHUNK))
                xor(parity,part)
                part
            }
            header + i.toByte() + block
        }
    }

    class Join(private val deliver: (Int,ByteArray) -> Unit) {
        private var key = byteArrayOf()
        private var parts = arrayOfNulls<ByteArray>(0)
        private var done = false
        fun accept(data: ByteArray) {
            val id = data[4].toInt() and 255
            val size = (data[5].toInt() and 255)*256 + (data[6].toInt() and 255)
            val i = data[7].toInt() and 255
            val n = (size+CHUNK-1)/CHUNK
            if (size !in 1..8192 || i>n) return
            val tag = data.copyOf(7)
            if (!key.contentEquals(tag)) {
                key = tag
                parts = arrayOfNulls(n+1)
                done = false
            }
            if (done) return
            parts[i] = data.copyOfRange(8,data.size)
            if (parts.count { it!=null } < n) return
            val missing = (0 until n).firstOrNull { parts[it]==null }
            if (missing != null) {
                val recovered = parts[n]!!.copyOf()
                for (j in 0 until n) parts[j]?.let { xor(recovered,it) }
                parts[missing] = recovered
            }
            val payload = ByteArray(size) { parts[it/CHUNK]!![it%CHUNK] }
            val crc = checksum(id,payload)
            if ((0..3).any { key[it]!=(crc ushr (8*it)).toByte() }) return
            done = true
            deliver(id,payload)
        }
    }
}
