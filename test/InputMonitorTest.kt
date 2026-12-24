package acoup

import kotlin.math.PI
import kotlin.math.sin

fun main() {
    val rate = Scan.RATE
    fun samples(start: Int, count: Int) = ShortArray(count) {
        (4000 * sin(2 * PI * 2000 * (start + it) / rate)).toInt().toShort()
    }
    val measured = InputMonitor()
    val quiet = InputMonitor()
    var offset = 0
    repeat(24) {
        val a = samples(offset, rate / 50)
        val b = a.copyOf()
        measured.process(a, a.size, true)
        quiet.process(b, b.size, false)
        check(a.contentEquals(b)) { "Diagnostics changed decoder input" }
        val m = measured.read()
        val q = quiet.read()
        check(m.peak == q.peak && m.ready == q.ready)
        check(q.hz == 0 && q.rise == null)
        offset += a.size
    }
    val enabled = samples(offset, rate / 50)
    quiet.process(enabled, enabled.size, true)
    val first = quiet.read()
    check(first.ready && first.hz == 2000 && first.rise == null)
    repeat(19) {
        val chunk = samples(offset, rate / 50)
        quiet.process(chunk, chunk.size, true)
        offset += chunk.size
    }
    check(quiet.read().rise != null) { "Diagnostics did not restart" }
    println("Input monitor checks passed")
}
