package acoup

fun main() {
    for (height in 2..192) for (passes in Analog.Passes.values()) {
        val rows = (0 until height).map { passes.rowAt(it,height) }
        check(rows.sorted()==(0 until height).toList())
        val groups = rows.map { passes.passOf(it,height) }
        check(groups==groups.sorted())
        check(groups.first()==1 && groups.last()==passes.total(height))
        if (passes==Analog.Passes.TWO && height%2==0) {
            val size = Scan.Size(2,height)
            check(rows==(0 until height).map(size::rowAt))
        }
    }
    val size = Scan.Size(12,10)
    val pixels = IntArray(size.width*size.height) { 0xff557799.toInt() }
    check(Analog.encode(size,0,pixels,Analog.Speed.BALANCED,Fsk.Band.STANDARD).contentEquals(
        Analog.encode(size,0,pixels,Analog.Speed.BALANCED,Fsk.Band.STANDARD,Analog.Passes.FIVE)))
    for (band in Fsk.Band.values()) for (passes in Analog.Passes.values()) {
        val received = mutableListOf<Int>()
        val reader = Analog.Reader { shape,y,row,detected ->
            check(shape==size && row.size==size.width && detected==passes)
            received.add(y)
        }
        val expected = (0 until size.height).map { passes.rowAt(it,size.height) }
        for (y in expected) {
            val pcm = Analog.encode(size,y,pixels,Analog.Speed.BALANCED,band,passes)
            for (i in pcm.indices step 1024) reader.feed(pcm.copyOfRange(i,minOf(i+1024,pcm.size)))
        }
        reader.feed(ShortArray(5000))
        check(received==expected)
    }
    println("Two-pass and five-pass ordering and audio decoding passed")
}
