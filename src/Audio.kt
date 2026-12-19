package acoup

import android.media.*

object Audio {
    private const val PCM = AudioFormat.ENCODING_PCM_16BIT

    enum class Mode(val title: String, val source: Int) {
        RAW("Unprocessed", MediaRecorder.AudioSource.UNPROCESSED),
        MIC("Standard", MediaRecorder.AudioSource.MIC),
        VOICE("Voice recognition", MediaRecorder.AudioSource.VOICE_RECOGNITION)
    }

    fun listen(mode: Mode, active: () -> Boolean,
               meter: (InputMonitor.Reading, Int, String) -> Unit, line: (Scan.Size, Int, IntArray) -> Unit) {
        val channel = AudioFormat.CHANNEL_IN_MONO
        val recorder = AudioRecord(mode.source, Scan.RATE, channel, PCM, Scan.RATE)
        try {
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val decoder = Scan.Decoder(line)
            val chunk = ShortArray(2048)
            var samples = 0
            val monitor = InputMonitor()
            while (active()) {
                val count = recorder.read(chunk, 0, chunk.size)
                check(count > 0)
                monitor.process(chunk, count)
                decoder.feed(chunk, count)

                samples += count
                if (samples >= Scan.RATE / 5) {
                    val device = recorder.routedDevice
                    val route = when (device?.type) {
                        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Phone mic"
                        null -> "Mic"
                        else -> "External mic"
                    }
                    meter(monitor.read(), decoder.syncCount, route)
                    samples = 0

                }
            }
        } finally {
            recorder.release()
        }
    }

    fun send(size: Scan.Size, pixels: IntArray, active: () -> Boolean, progress: (Int) -> Unit) {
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
            repeat(size.height) {
                if (!active()) return
                play(Scan.encode(size.rowAt(it), pixels, size))
                progress(it + 1)
            }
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
