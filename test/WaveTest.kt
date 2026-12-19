package acoup

import acoup.digital.Tones
import java.io.ByteArrayOutputStream
import java.io.File

fun main(args: Array<String>) {
    val reference = File(args[0]).inputStream().use(Wave::readFixture)
    val packets = mutableListOf<Digital.Packet>()
    val join = Robust.Join { id, bytes -> packets.add(Digital.Packet(id,bytes)) }
    val reader = Tones.Reader(join::accept)
    reader.feed(reference)
    check(reader.valid == 20 && packets.size == 6)
    val frame = Digital.Transfer(Digital.Frame(packets),true)
    val stream = ByteArrayOutputStream()
    Wave.write(frame,stream) { true }
    val actual = Wave.readFixture(stream.toByteArray().inputStream())
    check(actual.contentEquals(reference))
    println("PCM identical, ${actual.size} samples, ${reader.valid} verified blocks")
}
