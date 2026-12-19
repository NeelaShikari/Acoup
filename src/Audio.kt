package acoup

import android.media.*
import acoup.digital.Modem

object Audio {
    private const val PCM = AudioFormat.ENCODING_PCM_16BIT

    enum class Mode(val title: String, val source: Int) {
        RAW("Unprocessed", MediaRecorder.AudioSource.UNPROCESSED),
        MIC("Standard", MediaRecorder.AudioSource.MIC),
        VOICE("Voice recognition", MediaRecorder.AudioSource.VOICE_RECOGNITION)
    }

    fun listen(mode: Mode, active: () -> Boolean,
               meter: (InputMonitor.Reading, String, String) -> Unit,
               assembler: Digital.Assembler, line: (Scan.Size, Int, IntArray) -> Unit) {
        val channel = AudioFormat.CHANNEL_IN_MONO
        val recorder = AudioRecord(mode.source, Scan.RATE, channel, PCM, Scan.RATE)
        try {
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            var analog = false
            val decoder = Scan.Decoder { size, y, pixels ->
                if (assembler.packets == 0) {
                    analog = true
                    line(size,y,pixels)
                }
            }
            val digital = Modem.Reader(assembler::accept)
            val chunk = ShortArray(2048)
            var samples = 0
            val monitor = InputMonitor()
            while (active()) {
                val count = recorder.read(chunk, 0, chunk.size)
                check(count > 0)
                // Digital demodulation uses unfiltered PCM. The analog decoder uses the high-pass filter.
                if (!analog) digital.feed(chunk,count)
                monitor.process(chunk, count)
                if (assembler.packets == 0) decoder.feed(chunk, count)

                samples += count
                if (samples >= Scan.RATE / 5) {
                    val device = recorder.routedDevice
                    val route = when (device?.type) {
                        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Phone mic"
                        null -> "Mic"
                        else -> "External mic"
                    }
                    val stats = "Analog ${decoder.syncCount} · Digital ${digital.syncs} · Valid ${assembler.packets}"
                    meter(monitor.read(), stats, route)
                    samples = 0

                }
            }
        } finally {
            recorder.release()
        }
    }

    fun sendDigital(frame: Digital.Frame, active: () -> Boolean, progress: (Int) -> Unit) {
        playback(active) { play ->
            val gap = ShortArray(Digital.GAP)
            for ((i, packet) in frame.packets.withIndex()) {
                if (!active()) break
                play(packet.pcm())
                play(gap)
                progress(i+1)
            }
        }
    }

    fun send(size: Scan.Size, pixels: IntArray, active: () -> Boolean, progress: (Int) -> Unit) {
        playback(active) { play ->
            for (i in 0 until size.height) {
                if (!active()) break
                play(Scan.encode(size.rowAt(i),pixels,size))
                progress(i+1)
            }
        }
    }

    private fun playback(active: () -> Boolean, emit: ((ShortArray) -> Unit) -> Unit) {
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(Scan.RATE)
                .setEncoding(PCM).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(24000).build()
        try {
            track.play()
            var written = 0
            fun play(data: ShortArray) {
                var pos = 0
                while (active() && pos < data.size) {
                    val n = track.write(data, pos, minOf(2048, data.size - pos))
                    check(n > 0)
                    pos += n
                    written += n
                }
            }
            play(ShortArray(12000))
            emit(::play)
            play(ShortArray(4800))
            val deadline = android.os.SystemClock.elapsedRealtime() + 2500
            while (active() && track.playbackHeadPosition < written) {
                check(android.os.SystemClock.elapsedRealtime() < deadline)
                Thread.sleep(20)
            }
        } finally {
            track.release()
        }
    }
}
