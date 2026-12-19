package acoup

import android.Manifest.permission.RECORD_AUDIO
import android.app.Activity
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.*
import android.widget.*
import java.util.concurrent.Executors


class Main : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0
    private var busy = false
    private var sending = true
    private var source: Bitmap? = null
    private var detailed = false
    private lateinit var quality: Button
    private var picture: Bitmap? = null
    private var received: Bitmap? = null
    private var pendingSave: Bitmap? = null
    private lateinit var preview: ImageView
    private lateinit var status: TextView
    private lateinit var action: Button
    private lateinit var secondary: Button
    private lateinit var sendTab: Button
    private lateinit var receiveTab: Button
    private lateinit var micMode: Button
    private var mode = Audio.Mode.MIC
    private lateinit var signal: TextView
    private lateinit var bar: ProgressBar
    private val mint = Color.rgb(165,239,205)
    private val dark = Color.rgb(16,18,22)
    private val panel = Color.rgb(34,38,45)
    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
    private fun shape(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(14).toFloat()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val root = ScrollView(this)
        root.setOnApplyWindowInsetsListener { view, insets ->
            view.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            insets
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(20))
        }
        root.addView(box)
        fun add(view: View, height: Int, gap: Int = 12) {
            box.addView(view, LinearLayout.LayoutParams(-1, dp(height)).apply { topMargin = dp(gap) })
        }
        fun label(value: String, size: Float) = TextView(this).apply {
            text = value
            textSize = size
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(Color.WHITE)
        }
        fun button(title: String, click: () -> Unit) = Button(this).apply {
            text = title
            isAllCaps = false
            textSize = 16f
            setOnClickListener { click() }
        }
        add(label("Acoup", 34f), 50, 0)
        add(label("SOUND   /   IMAGE      •      0.4", 12f).apply { setTextColor(mint) }, 24, 0)
        val tabs = LinearLayout(this)
        sendTab = button("Send") { sending = true; refresh() }
        receiveTab = button("Receive") { sending = false; refresh() }
        for (tab in listOf(sendTab, receiveTab)) {
            tabs.addView(tab, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(3) })
        }
        add(tabs, 48, 20)
        preview = ImageView(this).apply {
            background = shape(Color.rgb(25,28,34))
            scaleType = ImageView.ScaleType.FIT_CENTER
            clipToOutline = true
            contentDescription = "Image preview"
        }
        add(preview, minOf(330, (resources.configuration.screenWidthDp - 44)*3/4), 18)
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 96 }
        add(bar, 8)
        signal = label("", 13f).apply { setTextColor(mint) }
        add(signal, 64, 2)
        val manager = getSystemService(android.media.AudioManager::class.java)
        val raw = manager.getProperty(android.media.AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val modes = Audio.Mode.values().filter { raw || it != Audio.Mode.RAW }

        micMode = button("") {
            mode = modes[(modes.indexOf(mode) + 1) % modes.size]
            refresh()
        }
        micMode.background = shape(panel)
        add(micMode, 48)
        quality = button("") {
            detailed = !detailed
            resize()
            refresh()
        }
        quality.background = shape(panel)
        add(quality, 48)
        status = label("", 15f)
        add(status, 66, 4)
        action = button("") {
            when {
                busy -> stop()
                sending && picture == null -> choose()
                sending -> transmit()
                checkSelfPermission(RECORD_AUDIO) == 0 -> listen()
                else -> requestPermissions(arrayOf(RECORD_AUDIO), 3)
            }
        }
        secondary = button("") {
            if (sending) choose() else {
                pendingSave = received
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_TITLE, "Acoup-${System.currentTimeMillis()}.png")
                }, 2)
            }
        }
        add(action, 54)
        add(secondary, 48)
        setContentView(root)
        refresh()
    }

    private fun refresh(message: String? = null) {
        busy = false
        signal.visibility = View.GONE
        quality.visibility = if (sending && picture != null) View.VISIBLE else View.GONE
        picture?.let {
            val size = Scan.Size(it.width, it.height)
            val name = if (detailed) "Detail" else "Standard"
            quality.text = "$name · ${it.width} × ${it.height} · ~${size.seconds}s   ↻"
        }
        micMode.visibility = if (sending) View.GONE else View.VISIBLE
        micMode.text = "Mic mode · ${mode.title}   ↻"
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sendTab.isEnabled = true
        receiveTab.isEnabled = true
        sendTab.background = shape(if (sending) panel else dark)
        receiveTab.background = shape(if (sending) dark else panel)
        val bitmap = if (sending) picture else received
        preview.setImageBitmap(bitmap)
        action.background = shape(mint)
        action.setTextColor(dark)
        action.text = when {
            !sending -> "Start listening"
            picture == null -> "Choose image"
            else -> "Send with sound"
        }
        secondary.visibility = if (bitmap == null) View.GONE else View.VISIBLE
        secondary.background = shape(panel)
        secondary.text = if (sending) "Change image" else "Save PNG"
        status.text = message ?: when {
            !sending -> "Start listening before the sender plays. Keep Acoup open."
            picture == null -> "Choose a photo for a two-pass sound scan."
            else -> "Use the phone speaker at moderate volume. Start the receiver first."
        }
        bar.progress = 0
    }

    private fun choose() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }, 1)
    }

    private fun load(uri: Uri): Bitmap {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(maxOf(1, maxOf(info.size.width, info.size.height) / 384))
        }
    }

    private fun resize() {
        val original = source ?: return
        val size = Scan.fit(original.width, original.height, if (detailed) 192 else 128)
        val result = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        Canvas(result).apply {
            drawColor(Color.BLACK)
            drawBitmap(original, null, Rect(0, 0, size.width, size.height), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        picture = result
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        val uri = data?.data ?: return
        if (result != RESULT_OK) return
        if (request == 1) runJob("Opening image…") { id ->
            val bitmap = load(uri)
            post(id) { source = bitmap; resize(); refresh() }
        } else if (request == 2) {
            val bitmap = pendingSave ?: return
            runJob("Saving…") { id ->
                check(contentResolver.openOutputStream(uri)?.use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                } == true)
                post(id) { refresh("PNG saved") }
            }
        }
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, names, results)
        if (code == 3 && results.firstOrNull() == 0 && !sending) listen()
        else refresh("Allow microphone access to receive images.")
    }

    private fun post(id: Int, block: () -> Unit) {
        runOnUiThread { if (generation == id) block() }
    }

    private fun runJob(message: String, task: (Int) -> Unit) {
        val id = ++generation
        busy = true
        quality.visibility = View.GONE
        micMode.visibility = View.GONE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sendTab.isEnabled = false
        receiveTab.isEnabled = false
        secondary.visibility = View.GONE
        action.text = "Stop"
        status.text = message
        bar.progress = 0
        worker.execute {
            try {
                task(id)
            } catch (error: Exception) {
                android.util.Log.e("Acoup", message, error)
                post(id) { refresh("Could not finish. Check permissions and try again.") }
            }
        }
    }

    private fun transmit() {
        val bitmap = picture ?: return
        val size = Scan.Size(bitmap.width, bitmap.height)
        bar.max = size.height
        runJob("Sending…") { id ->
            val pixels = IntArray(size.width * size.height)
            bitmap.getPixels(pixels, 0, size.width, 0, 0, size.width, size.height)
            Audio.send(size, pixels, { generation == id }) { count ->
                post(id) {
                    bar.progress = count
                    status.text = "Sending   •   Pass ${if (count <= size.height/2) 1 else 2} of 2   •   $count / ${size.height}"
                }
            }
            post(id) { refresh("Playback finished. Check the receiving phone.") }
        }
    }

    private fun listen() {
        var frame: Bitmap? = null
        var seen = BooleanArray(0)
        var count = 0
        runJob("Listening for Acoup…") { id ->
            Audio.listen(mode, { generation == id }, { reading, syncs, route ->
                val peak = reading.peak
                post(id) {
                    val level = if (peak == 0) "silent" else {
                        val db = (20 * kotlin.math.log10(peak / 32768.0)).toInt()
                        "$db dBFS"
                    }
                    signal.visibility = View.VISIBLE
                    val tone = if (reading.amplitude < 2) "—" else {
                        val db = (20 * kotlin.math.log10(reading.amplitude / 32768.0)).toInt()
                        "${reading.hz} Hz at $db dBFS"
                    }
                    signal.text = "$route · $level · ${mode.title}\nStrongest test tone · $tone\nSync $syncs    •    Rows $count"
                    if (count == 0) status.text = when {
                        peak == 0 -> "No microphone input. Check Android mic access."
                        syncs == 0 -> "Listening for the 1 kHz sync tone…"
                        else -> "Tone detected. Waiting for a valid row…"
                    }
                }
            }) { size, y, pixels ->
                post(id) {
                    val (width, height) = size
                    if (frame == null || y == 0) {
                        frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        frame?.eraseColor(Color.BLACK)
                        seen = BooleanArray(height)
                        bar.max = height
                        count = 0
                    }
                    val image = frame ?: return@post
                    if (image.width != width || image.height != height) return@post
                    if (!seen[y]) count++
                    seen[y] = true
                    image.setPixels(pixels, 0, width, 0, y, width, 1)
                    if (y % 2 == 0 && !seen[y+1]) image.setPixels(pixels, 0, width, 0, y+1, width, 1)
                    received = image
                    preview.setImageBitmap(image)
                    preview.invalidate()
                    bar.progress = count
                    status.text = "Receiving   •   Pass ${y%2+1} of 2   •   $count / $height"
                    if (count == height || y == height - 1) {
                        generation++
                        refresh(if (count == height) "All rows received" else "$count of $height rows received • Partial image")
                    }
                }
            }
        }
    }

    private fun stop() {
        generation++
        refresh("Stopped")
    }

    override fun onStop() {
        if (busy) stop()
        super.onStop()
    }

    override fun onDestroy() {
        generation++
        worker.shutdown()
        super.onDestroy()
    }
}
