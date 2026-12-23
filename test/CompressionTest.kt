package acoup

fun main() {
    val size = Scan.Size(32,32)
    val jpeg = List(2) { row ->
        byteArrayOf(0xff.toByte(),0xd8.toByte()) + ByteArray(650+row*31) { (it+row).toByte() }
    }
    val smaller = List(2) { row ->
        byteArrayOf(0xff.toByte(),0xd8.toByte()) + ByteArray(300+row*31) { (it+row).toByte() }
    }
    val baseline = Digital.pack(size,jpeg)
    val candidate = Digital.pack(size,smaller)
    for ((frame,strips) in listOf(baseline to jpeg,candidate to smaller)) {
        val seen = mutableSetOf<Int>()
        var finished = false
        val assembler = Digital.Assembler({ check(it==size) }, { _, y, data ->
            check(data.contentEquals(strips[y/Digital.ROWS]))
            check(seen.add(y))
            true
        }, { finished = true })
        for (packet in frame.packets) {
            val join = Robust.Join(assembler::accept)
            val blocks = Robust.split(packet,Fsk.BLOCK)
            // Repair one missing data block in each packet.
            for (block in blocks.drop(1)) join.accept(block)
        }
        check(assembler.complete && assembler.backupReceived && finished && seen.size==2)
    }
    check(CompressionPolicy.stripFits(1000,1200,100))
    check(!CompressionPolicy.stripFits(1000,3000,100))
    check(CompressionPolicy.savings(1000,1000,1024,baseline,candidate)>0)
    check(CompressionPolicy.savings(1000,10000,1024,baseline,candidate)==0)
    check(CompressionPolicy.savings(1000,1000,1024,baseline,baseline)==0)
    println("Compression policy and JPEG framing passed")
}
