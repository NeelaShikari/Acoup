package acoup

import android.media.*
import acoup.digital.Modem
import acoup.digital.Tones

object Audio {
    private const val PCM = AudioFormat.ENCODING_PCM_16BIT

    enum class Mode(val title: String, val source: Int) {
        RAW("Unprocessed", MediaRecorder.AudioSource.UNPROCESSED),
        MIC("Standard", MediaRecorder.AudioSource.MIC),
        VOICE("Voice recognition", MediaRecorder.AudioSource.VOICE_RECOGNITION)
    }

    fun listen(mode: Mode, active: () -> Boolean,
               meter: (InputMonitor.Reading, String, String) -> Unit,
               assembler: Digital.Assembler, line: (Scan.Size, Int, IntArray) -> Unit): Boolean {
        var reply = false
        var replyBand = Fsk.Band.STANDARD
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
            var robust = false
            val fsk = Fsk.Reader(assembler::accept)
            val digital = Modem.Reader(assembler::accept)
            val join = Robust.Join(assembler::accept)
            val tones = Tones.Reader {
                robust = true
                join.accept(it)
            }
            val chunk = ShortArray(2048)
            var samples = 0
            val monitor = InputMonitor()
            while (active()) {
                val count = recorder.read(chunk, 0, chunk.size)
                check(count > 0)
                // Digital demodulation uses unfiltered PCM. The analog decoder uses the high-pass filter.
                if (!analog) {
                    if (!robust && (fsk.timing!=null || assembler.packets==0)) fsk.feed(chunk,count)
                    if (fsk.timing==null) {
                        if (!robust) digital.feed(chunk,count)
                        if (robust || assembler.packets==0) tones.feed(chunk,count)
                    }
                }
                if (assembler.complete) {
                    val timing = fsk.timing
                    if (timing!=null && !assembler.backupReceived) {
                        replyBand = checkNotNull(fsk.band)
                        reply = awaitSignal(recorder,Receipt.Detector(assembler.imageId,false,replyBand),
                            timing.length+Receipt.REQUEST_MARGIN,active)
                    }
                    break
                }
                monitor.process(chunk, count)
                if (fsk.timing==null && !robust && assembler.packets == 0) decoder.feed(chunk, count)

                samples += count
                if (samples >= Scan.RATE / 5) {
                    val device = recorder.routedDevice
                    val route = when (device?.type) {
                        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Phone mic"
                        null -> "Mic"
                        else -> "External mic"
                    }
                    val stats = when {
                        fsk.timing!=null -> "4-FSK ${fsk.band?.title} ${fsk.timing?.label} · Valid ${fsk.valid} · Failed ${fsk.failed}"
                        robust || tones.syncs > 0 && !analog && digital.syncs == 0 ->
                            "Valid ${tones.valid} · Failed ${tones.failed}" + if (tones.pending) " · Reading…" else " · Robust"
                        else -> "Analog ${decoder.syncCount} · Fast ${digital.syncs} · Valid ${assembler.packets}"
                    }
                    meter(monitor.read(), stats, route)
                    samples = 0

                }
            }
        } finally {
            recorder.release()
        }
        if (!reply || !active()) return false
        return try {
            playback(active,padded=false) { play ->
                play(ShortArray(Receipt.BEFORE_REPLY))
                play(Receipt.signal(assembler.imageId,true,replyBand))
                play(ShortArray(2400))
            }
            active()
        } catch (e: RuntimeException) {
            android.util.Log.w("Acoup","Could not play confirmation",e)
            false
        }
    }

    private fun awaitSignal(recorder: AudioRecord, detector: Receipt.Detector,
                            samples: Int, active: () -> Boolean): Boolean {
        val chunk = ShortArray(2048)
        var remaining = samples
        while (active() && remaining>0) {
            val n = recorder.read(chunk,0,minOf(remaining,chunk.size))
            if (n<=0) break
            if (detector.feed(chunk,n)) return true
            remaining -= n
        }
        return false
    }

    private fun confirmed(image: ByteArray, band: Fsk.Band, active: () -> Boolean): Boolean {
        val recorder = AudioRecord(Mode.MIC.source,Scan.RATE,AudioFormat.CHANNEL_IN_MONO,PCM,Scan.RATE)
        try {
            recorder.startRecording()
            check(recorder.recordingState==AudioRecord.RECORDSTATE_RECORDING)
            return awaitSignal(recorder,Receipt.Detector(image,true,band),Receipt.LISTEN,active)
        } finally {
            recorder.release()
        }
    }

    enum class Delivery { ONE_WAY, CONFIRMED, BACKUP }
    data class Result(val delivery: Delivery, val gaps: Int)

    fun sendDigital(frame: Digital.Transfer, request: Boolean, active: () -> Boolean,
                    waiting: () -> Unit, progress: (Int) -> Unit): Result {
        if (!request || frame.timing==null) {
            val gaps = playback(active) { play -> frame.emit(active,play,progress) }
            return Result(Delivery.ONE_WAY,gaps)
        }

        val gaps = playback(active) { play ->
            frame.emitRange(0,frame.backupAt,active,play,progress)
            if (active()) {
                play(ShortArray(Receipt.BEFORE_REQUEST))
                play(Receipt.signal(frame.imageId,false,frame.band))
            }
        }
        if (!active()) return Result(Delivery.ONE_WAY,gaps)
        waiting()
        val start = android.os.SystemClock.elapsedRealtime()
        val received = try {
            confirmed(frame.imageId,frame.band,active)
        } catch (e: RuntimeException) {
            android.util.Log.w("Acoup","Confirmation microphone unavailable",e)
            false
        }
        if (received) return Result(Delivery.CONFIRMED,gaps)

        // Even if microphone access fails, keep the reply window clear before resuming.
        while (active() && android.os.SystemClock.elapsedRealtime()-start<Receipt.LISTEN/48) {
            Thread.sleep(20)
        }
        if (!active()) return Result(Delivery.ONE_WAY,gaps)
        val extra = playback(active) { play ->
            frame.emitRange(frame.backupAt,frame.count,active,play,progress)
        }
        return Result(Delivery.BACKUP,gaps+extra)
    }

    fun playFixture(pcm: ShortArray, active: () -> Boolean) =
        playFixture(pcm,active) {}

    fun playFixture(pcm: ShortArray, active: () -> Boolean, progress: (Int) -> Unit) =
        playback(active, padded = false) { play ->
            val chunk = Scan.RATE/5
            for (i in pcm.indices step chunk) {
                if (!active()) break
                val end = minOf(i+chunk,pcm.size)
                play(pcm.copyOfRange(i,end))
                progress(end*100/pcm.size)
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

    private fun playback(active: () -> Boolean, padded: Boolean = true, emit: ((ShortArray) -> Unit) -> Unit): Int {
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(Scan.RATE)
                .setEncoding(PCM).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(24000).build()
        try {
            val before = track.underrunCount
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
            if (padded) play(ShortArray(12000))
            emit(::play)
            if (padded) play(ShortArray(4800))
            val deadline = android.os.SystemClock.elapsedRealtime() + 2500
            while (active() && track.playbackHeadPosition < written) {
                check(android.os.SystemClock.elapsedRealtime() < deadline)
                Thread.sleep(20)
            }
            return track.underrunCount - before
        } finally {
            track.release()
        }
    }
}
