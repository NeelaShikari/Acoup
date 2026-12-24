package acoup

import android.Manifest.permission.RECORD_AUDIO
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioFormat
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.*
import acoup.Calibration.Test
import java.util.Locale
import java.util.concurrent.Executors

class CalibrationActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0
    private var running = false
    private val mint = Color.rgb(165,239,205)
    private val dark = Color.rgb(16,18,22)
    private val panel = Color.rgb(34,38,45)
    private lateinit var status: TextView
    private lateinit var report: TextView
    private lateinit var listen: Button
    private lateinit var speed: Button
    private lateinit var high: Button
    private lateinit var quick: Button
    private lateinit var copy: Button
    private lateinit var progress: ProgressBar
    private val mode by lazy {
        Audio.Mode.values().getOrNull(intent.getIntExtra("mic",-1)) ?: Audio.Mode.MIC
    }
    private val support by lazy {
        val audio = getSystemService(AudioManager::class.java)
        fun flag(key: String) = when (audio.getProperty(key)) {
            "true" -> "yes"
            "false" -> "no"
            else -> "unknown"
        }
        val mic = flag(AudioManager.PROPERTY_SUPPORT_MIC_NEAR_ULTRASOUND)
        val speaker = flag(AudioManager.PROPERTY_SUPPORT_SPEAKER_NEAR_ULTRASOUND)
        "18–21 kHz · Mic $mic · Speaker $speaker"
    }
    private fun dp(n: Int) = (n*resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val scroll = ScrollView(this).apply { fitsSystemWindows = true }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20),dp(12),dp(20),dp(32))
        }
        scroll.addView(body)
        fun add(v: View) {
            body.addView(v,LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(12) })
        }
        fun label(value: String, size: Float, color: Int = Color.WHITE) =
            TextView(this).apply { text = value; textSize = size; setTextColor(color); add(this) }
        fun button(value: String, primary: Boolean = false, action: () -> Unit) =
            Button(this).apply {
                setAllCaps(false)
                text = value
                textSize = 16f
                minHeight = dp(48)
                background = GradientDrawable().apply {
                    cornerRadius = dp(13).toFloat()
                    setColor(if (primary) mint else panel)
                }
                setTextColor(if (primary) dark else Color.WHITE)
                UiMotion.decorate(this,dp(13).toFloat())
                setOnClickListener { action() }
                add(this)
            }

        label("‹  Acoup",16f,mint).apply {
            minHeight = dp(40)
            setOnClickListener { finish() }
        }
        label("Dev Tools",27f)
        label("Sound calibration",17f,mint)
        label(support,14f,mint)
        label("Start the receiver first. Play a test on the other phone at low volume. Keep both phones still.",15f)
        label("Mic · ${mode.title}   /   Audio stays in memory",13f,mint)
        listen = button("Start receiver",true) {
            when {
                running -> stop()
                checkSelfPermission(RECORD_AUDIO) == 0 -> receive()
                else -> requestPermissions(arrayOf(RECORD_AUDIO),1)
            }
        }
        speed = button("Play speed test · ${Calibration.seconds(Test.SPEED)} s") { send(Test.SPEED) }
        quick = button("Play quick test · ${Calibration.seconds(Test.QUICK)} s") { send(Test.QUICK) }
        high = button("Play high band test · ${Calibration.seconds(Test.HIGH)} s") {
            android.app.AlertDialog.Builder(this)
                .setTitle("High band test")
                .setMessage("Use the phone speaker at low volume, away from ears. Disconnect headphones. Some tones may be hard to hear. Keep the volume low throughout and stop if uncomfortable.")
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Play test") { _,_ -> send(Test.HIGH) }
                .show()
        }
        progress = ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            add(this)
        }
        status = label("Ready to start. Use the speaker, and keep earphones out of your ears.",15f)
        copy = button("Copy results") {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(
                ClipData.newPlainText("Acoup calibration",report.text))
            Toast.makeText(this,"Results copied",Toast.LENGTH_SHORT).show()
        }
        copy.visibility = View.GONE
        report = label("",14f).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setLineSpacing(dp(3).toFloat(),1f)
        }
        setContentView(scroll)
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code,names,results)
        if (code==1 && results.firstOrNull()==0) receive()
        else status.text = "Microphone access is needed to measure the signal."
    }

    private fun post(id: Int, fn: () -> Unit) {
        runOnUiThread { if (id==generation) fn() }
    }

    private fun finishTest(message: String) {
        running = false
        listen.text = "Start receiver"
        speed.visibility = View.VISIBLE
        quick.visibility = View.VISIBLE
        high.visibility = View.VISIBLE
        status.text = message
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun start(message: String, task: (Int) -> Unit) {
        val id = ++generation
        running = true
        report.text = ""
        copy.visibility = View.GONE
        listen.text = "Stop"
        speed.visibility = View.GONE
        quick.visibility = View.GONE
        high.visibility = View.GONE
        status.text = message
        progress.progress = 0
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        worker.execute {
            try {
                task(id)
            } catch (e: Exception) {
                android.util.Log.e("Acoup","Calibration failed",e)
                post(id) { finishTest("Audio unavailable. Close other audio apps and retry.") }
            }
        }
    }

    private fun send(test: Test) = start("Playing the level sweep and packet tests…") { id ->
        val data = Calibration.signal(test)
        val gaps = Audio.playFixture(data, { id==generation }) { percent ->
            post(id) { progress.progress = percent }
        }
        post(id) {
            finishTest(if (gaps==0) "Finished. Check results on the receiving phone."
                else "Playback stalled $gaps times. Repeat before comparing results.")
        }
    }

    private fun receive() = start("Opening microphone…") { id ->
        val capture = Calibration.Capture()
        val recorder = AudioRecord(mode.source,Calibration.RATE,AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,Calibration.RATE)
        val chunk = ShortArray(2048)
        var waited = 0
        try {
            recorder.startRecording()
            check(recorder.recordingState==AudioRecord.RECORDSTATE_RECORDING)
            post(id) { status.text = "Listening. Play the test on the other phone now." }
            var last = -1
            while (id==generation) {
                val n = recorder.read(chunk,0,chunk.size)
                check(n>0)
                if (capture.feed(chunk,n)) break
                if (!capture.locked) {
                    waited += n
                    if (waited > 45*Calibration.RATE) {
                        post(id) { finishTest("Start signal missed. Move closer and start the receiver first.") }
                        return@start
                    }
                } else if (last != capture.progress) {
                    last = capture.progress
                    val pct = last
                    post(id) {
                        progress.progress = pct
                        val name = capture.test?.title
                        status.text = "$name test · $pct%   Keep both phones still."
                    }
                }
            }
        } finally { recorder.release() }
        if (id!=generation) return@start
        post(id) { status.text = "Checking received packets…" }
        val result = capture.report()
        post(id) {
            progress.progress = 100
            val summary = summarize(result)
            report.text = formatReport(result,summary)
            copy.visibility = View.VISIBLE
            finishTest(summary)
        }
    }

    private fun rate(score: Calibration.Score) = String.format(Locale.US,"%.1f",score.bytesPerSecond)

    private fun summarize(result: Calibration.Report): String {
        if (result.clipped) return "Clipping detected. Lower playback volume and retry."
        if (result.test==Test.HIGH) {
            val reference = result.scores.filter { it.profile.khz==2 }.sumOf { it.passed }
            val top = result.scores.filter { it.profile.khz>8 && it.passed==Calibration.TRIALS }
                .maxWithOrNull(compareBy<Calibration.Score> { it.profile.khz }.thenBy { it.bytesPerSecond })
            val summary = when {
                reference==0 -> "Reference failed. Move closer and retry."
                top==null -> "No high band passed all five packets."
                else -> "Highest 5/5 · ${top.profile.label} kHz · ${top.profile.duration} ms"
            }
            return "2–5 kHz reference · $reference/10\n$summary"
        }
        val best = result.scores.maxOf { it.passed }
        if (best==0) return "No complete packets. Try a shorter distance."
        val leaders = result.scores.filter { it.passed==best }
        if (result.test==Test.SPEED) {
            if (best<Calibration.TRIALS) return "No setting passed all five packets. Best this run · $best/5."
            val top = leaders.maxBy { it.bytesPerSecond }
            val p = top.profile
            return "Fastest at 5/5 · ${rate(top)} B/s\n${p.label} kHz · ${p.duration} ms · ${p.bytes} B"
        }
        if (leaders.size>1) return "${leaders.size} settings tied at $best/5. See results below."
        return leaders.first().profile.let { "Best this run · ${it.label} kHz · ${it.duration} ms · $best/5" }
    }

    private fun formatReport(result: Calibration.Report, summary: String) = buildString {
        appendLine("Acoup ${this@CalibrationActivity.appVersion}  ·  ${mode.title} mic")
        appendLine("${result.test}  ·  $summary\n")
        if (result.test==Test.HIGH) appendLine("Receiver · $support\n")
        appendLine("TONE     LEVEL       RISE")
        for (t in result.tones) {
            appendLine("${t.khz} kHz  ${t.dbfs.toString().padStart(4)} dBFS  ${t.rise.toString().padStart(4)} dB")
        }
        if (result.test!=Test.QUICK) {
            for (group in result.scores.groupBy { it.profile.bytes to it.profile.label }.values) {
                val p = group.first().profile
                appendLine("\n${p.label} kHz · ${p.bytes} B")
                appendLine("  ms   OK  Miss    B/s")
                for (s in group) {
                    appendLine("${s.profile.duration.padStart(4)}  ${s.passed}/5    ${s.missed}  ${rate(s).padStart(5)}")
                }
            }
            appendLine("\nB/s counts exact payload bytes per second including packet timing and failed attempts.")
        } else {
            appendLine("\n24 B packets")
            appendLine("MODE         ms   OK   Miss")
            for (s in result.scores) {
                appendLine("${s.profile.label.padEnd(11)} ${s.profile.duration.padStart(3)}  ${s.passed}/5    ${s.missed}")
            }
        }
        appendLine("\nFrequencies in kHz. Rise compares each tone with background at the same frequency.")
        appendLine("\nOK counts exact packets. Miss counts missing timing signals. Other failures had data errors.")
        append("Short tests only. Image settings stay unchanged.")
    }

    private fun stop() {
        generation++
        finishTest("Stopped")
    }

    override fun onStop() {
        if (running) stop()
        super.onStop()
    }

    override fun onDestroy() {
        generation++
        worker.shutdown()
        super.onDestroy()
    }
}
