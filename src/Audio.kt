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

    enum class Reply(val note: String) {
        NONE(""), MISSED("Request missed"), PLAYED("Reply played"), FAILED("Reply playback failed")
    }

    fun listen(mode: Mode, active: () -> Boolean,
               meter: (InputMonitor.Reading, String, String) -> Unit,
               assembler: Digital.Assembler, details: () -> Boolean,
               line: (Scan.Size, Int, IntArray, Analog.Passes) -> Unit): Reply {
        var replyId: ByteArray? = null
        var probe: ByteArray? = null
        var replyBand = Fsk.Band.STANDARD
        val channel = AudioFormat.CHANNEL_IN_MONO
        val recorder = AudioRecord(mode.source, Scan.RATE, channel, PCM, Scan.RATE)
        try {
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            var analog = false
            val scan = Analog.Reader(line)
            val decoder = Scan.Decoder { size, y, pixels ->
                if (assembler.packets == 0) {
                    analog = true
                    line(size,y,pixels,Analog.Passes.TWO)
                }
            }
            var robust = false
            val fsk = Fsk.Reader { id, data ->
                probe = if (assembler.packets==0) Digital.probeId(id,data) else null
                if (probe==null) assembler.accept(id,data)
            }
            val digital = Modem.Reader(assembler::accept)
            val join = Robust.Join(assembler::accept)
            val tones = Tones.Reader {
                robust = true
                join.accept(it)
            }
            val chunk = ShortArray(2048)
            var calibration: String? = null
            var samples = 0
            val monitor = InputMonitor()
            while (active()) {
                val count = recorder.read(chunk, 0, chunk.size)
                check(count > 0)
                // Digital demodulation uses unfiltered PCM. The analog decoder uses the high-pass filter.
                if (!analog && !robust && fsk.timing==null && assembler.packets==0) {
                    scan.feed(chunk,count)
                }
                if (!analog && scan.band==null) {
                    if (!robust && (fsk.timing!=null || assembler.packets==0)) fsk.feed(chunk,count)
                    val advice = fsk.takeAdvice()
                    if (advice!=null && active()) {
                        val quality = if (advice.verified) "Probe passed" else "No probe passed"
                        calibration = "Auto · ${advice.band.title} · Suggested ${advice.timing.label} · $quality"
                        meter(monitor.read(),calibration,"Mic")
                        recorder.stop()
                        try {
                            playback(active,padded=false) { play ->
                                play(ShortArray(Receipt.BEFORE_REPLY))
                                play(Adaptive.reply(advice))
                                play(ShortArray(2400))
                            }
                            calibration += " · Reply played"
                        } catch (e: RuntimeException) {
                            android.util.Log.w("Acoup","Speed reply failed",e)
                            calibration += " · Reply failed"
                        }
                        if (!active()) return Reply.NONE
                        recorder.startRecording()
                        check(recorder.recordingState==AudioRecord.RECORDSTATE_RECORDING)
                        continue
                    }
                    if (fsk.timing==null) {
                        if (!robust) digital.feed(chunk,count)
                        if (robust || assembler.packets==0) tones.feed(chunk,count)
                    }
                }
                if (assembler.complete || probe!=null) {
                    val timing = fsk.timing
                    if (timing!=null && !assembler.backupReceived) {
                        replyBand = checkNotNull(fsk.band)
                        val key = probe ?: assembler.imageId
                        val detector = Receipt.Detector(key,false,replyBand)
                        if (!awaitSignal(recorder,detector,timing.length+Receipt.REQUEST_MARGIN,active)) {
                            return Reply.MISSED
                        }
                        replyId = key
                    }
                    break
                }
                val detailsOn = details()
                monitor.process(chunk, count, detailsOn)
                if (scan.band==null && fsk.timing==null && !robust && assembler.packets == 0) decoder.feed(chunk, count)

                samples += count
                if (samples >= Scan.RATE / 5) {
                    val route = if (!detailsOn) "Mic" else when (recorder.routedDevice?.type) {
                        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Phone mic"
                        null -> "Mic"
                        else -> "External mic"
                    }
                    val stats = when {
                        scan.band!=null -> "Analog · ${scan.band?.title} · ${scan.speed?.title}"
                        fsk.timing!=null -> "4-FSK ${fsk.band?.title} ${fsk.timing?.label} · Valid ${fsk.valid} · Failed ${fsk.failed}"
                        calibration!=null -> calibration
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
        val key = replyId ?: return Reply.NONE
        if (!active()) return Reply.NONE
        return try {
            playReply(key,replyBand,active)
            if (active()) Reply.PLAYED else Reply.NONE
        } catch (e: RuntimeException) {
            android.util.Log.w("Acoup","Could not play confirmation",e)
            Reply.FAILED
        }
    }

    private fun playReply(key: ByteArray, band: Fsk.Band, active: () -> Boolean) {
        playback(active,padded=false) { play ->
            play(ShortArray(Receipt.BEFORE_REPLY))
            play(Receipt.replyBurst(key,band))
            play(ShortArray(2400))
        }
    }

    private fun awaitSignal(recorder: AudioRecord, detector: Receipt.Detector,
                            samples: Int, active: () -> Boolean): Boolean {
        val chunk = ShortArray(2048)
        var remaining = samples
        while (active() && remaining>0) {
            val n = recorder.read(chunk,0,minOf(remaining,chunk.size))
            check(n>0) { "No microphone samples" }
            if (detector.feed(chunk,n)) return true
            remaining -= n
        }
        return false
    }

    data class Negotiation(val timing: Fsk.Timing?, val note: String)

    fun negotiate(band: Fsk.Band, active: () -> Boolean): Negotiation {
        val token = kotlin.random.Random.nextBytes(3)
        val answers = Adaptive.Answers(token,band)
        playback(active) { play -> play(Adaptive.signal(band,token)) }
        if (!active()) return Negotiation(null,"Cancelled")
        val start = android.os.SystemClock.elapsedRealtime()
        val result = try {
            recordReply { recorder ->
                val chunk = ShortArray(2048)
                var remaining = Adaptive.REPLY_LISTEN
                var found: Fsk.Timing? = null
                while (active() && remaining>0 && found==null) {
                    val n = recorder.read(chunk,0,minOf(chunk.size,remaining))
                    if (n<=0) break
                    found = answers.feed(chunk,n)
                    remaining -= n
                }
                Negotiation(found,when {
                    found!=null -> "Reply received"
                    answers.heardMarker -> "Reply data invalid"
                    !answers.hasSamples -> "No microphone samples"
                    else -> "No reply detected"
                })
            }
        } catch (e: RuntimeException) {
            android.util.Log.w("Acoup","Auto speed unavailable",e)
            Negotiation(null,"Microphone unavailable")
        }
        // The receiver is still playing the remaining copies after the first valid reply.
        while (active() && android.os.SystemClock.elapsedRealtime()-start<Adaptive.REPLY_LISTEN/48) {
            Thread.sleep(20)
        }
        return result
    }

    private fun waitForReplyWindow(start: Long, active: () -> Boolean) {
        while (active() && android.os.SystemClock.elapsedRealtime()-start<Receipt.LISTEN/48) {
            Thread.sleep(20)
        }
    }

    private fun <T> recordReply(read: (AudioRecord) -> T): T {
        val recorder = AudioRecord(Mode.MIC.source,Scan.RATE,AudioFormat.CHANNEL_IN_MONO,PCM,Scan.RATE)
        try {
            recorder.startRecording()
            check(recorder.recordingState==AudioRecord.RECORDSTATE_RECORDING)
            return read(recorder)
        } finally {
            recorder.release()
        }
    }

    private fun confirmation(image: ByteArray, band: Fsk.Band, active: () -> Boolean) =
        recordReply { recorder ->
            val detector = Receipt.Detector(image,true,band)
            when {
                awaitSignal(recorder,detector,Receipt.LISTEN,active) -> Delivery.CONFIRMED
                detector.heardMarker -> Delivery.UNREADABLE
                !detector.hasSamples -> Delivery.SILENT
                else -> Delivery.MISSED
            }
        }

    enum class Delivery(val note: String) {
        ONE_WAY("One-way"), CONFIRMED("Reply received"),
        UNREADABLE("Reply signal detected but mismatched or damaged"),
        MISSED("No reply tone detected"), SILENT("Microphone returned silence"),
        UNAVAILABLE("Microphone unavailable")
    }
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
            confirmation(frame.imageId,frame.band,active)
        } catch (e: RuntimeException) {
            android.util.Log.w("Acoup","Confirmation microphone unavailable",e)
            Delivery.UNAVAILABLE
        }
        if (received==Delivery.CONFIRMED || frame.isProbe) return Result(received,gaps)

        waitForReplyWindow(start,active)
        if (!active()) return Result(Delivery.ONE_WAY,gaps)
        val extra = playback(active) { play ->
            frame.emitRange(frame.backupAt,frame.count,active,play,progress)
        }
        return Result(received,gaps+extra)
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

    fun send(size: Scan.Size, pixels: IntArray, speed: Analog.Speed?, band: Fsk.Band, passes: Analog.Passes,
             active: () -> Boolean, progress: (Int) -> Unit) {
        playback(active) { play ->
            for (i in 0 until size.height) {
                if (!active()) break
                val y = if (speed==null) size.rowAt(i) else passes.rowAt(i,size.height)
                play(if (speed==null) Scan.encode(y,pixels,size) else Analog.encode(size,y,pixels,speed,band,passes))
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
