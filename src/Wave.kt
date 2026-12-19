package acoup

import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Mono signed 16-bit PCM. The bundled test file has a canonical 44-byte header. */
object Wave {
    fun write(frame: Digital.Transfer, output: OutputStream, active: () -> Boolean) {
        val bytes = frame.samples * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(bytes+36).put("WAVEfmt ".toByteArray())
        header.putInt(16).putShort(1).putShort(1).putInt(Scan.RATE).putInt(Scan.RATE*2)
        header.putShort(2).putShort(16).put("data".toByteArray()).putInt(bytes)
        output.write(header.array())
        val buf = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
        fun writeChunk(data: ShortArray) {
            var i = 0
            while (i<data.size) {
                val n = minOf(data.size-i,buf.capacity()/2)
                buf.asShortBuffer().put(data,i,n)
                output.write(buf.array(),0,n*2)
                i += n
            }
        }
        writeChunk(ShortArray(12000))
        frame.emit(active,::writeChunk) {}
        writeChunk(ShortArray(4800))
    }

    fun readFixture(input: InputStream): ShortArray {
        val data = input.readBytes()
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        require(buf.getInt(24)==Scan.RATE && buf.getInt(40)==data.size-44)
        buf.position(44)
        return ShortArray((data.size-44)/2).also { buf.asShortBuffer().get(it) }
    }
}
