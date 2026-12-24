package acoup

import android.Manifest.permission.RECORD_AUDIO
import android.app.Activity
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.*
import android.widget.*
import java.util.concurrent.Executors
import acoup.digital.Modem
import acoup.digital.Tones

class Main : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0
    private var busy = false
    private var sending = true
    private var source: Bitmap? = null
    private var detailed = false
    private var adaptiveCompression = true
    private enum class Engine(val title: String) {
        FSK("Digital · Quality"), ROBUST("Digital · Robust"), FAST("Digital · Fast"), ANALOG("Analog"),
        CLASSIC("Analog · Classic")
    }
    private val availableEngines = listOf(Engine.FSK,Engine.FAST,Engine.ANALOG)
    private var selected = Engine.FSK
    private var band = Fsk.Band.STANDARD
    private lateinit var frequency: Button
    private var scanSpeed = Analog.Speed.BALANCED
    private var scanPasses = Analog.Passes.FIVE
    private lateinit var passesButton: Button
    private var timing = Fsk.Timing.MS150
    private var autoSpeed = true
    private val timingTitle get() = if (autoSpeed) "Auto" else timing.label
    private lateinit var durationButton: Button
    private val digital get() = selected!=Engine.ANALOG && selected!=Engine.CLASSIC
    private val adjustable get() = selected==Engine.FSK || selected==Engine.ANALOG
    private var transfer: Digital.Transfer? = null
    private var transferSource: Digital.Frame? = null
    private var transferMode: Engine? = null
    private var transferTiming: Fsk.Timing? = null
    private var transferBand: Fsk.Band? = null
    private var encoded: Digital.Frame? = null
    private lateinit var settings: Button
    private lateinit var tools: Button
    private lateinit var estimate: TextView
    private var expanded = false
    private var showTools = false
    private var listening = false
    @Volatile private var showSignal = false
    private lateinit var transferHeading: TextView
    private lateinit var imageHeading: TextView
    private lateinit var micHeading: TextView
    private lateinit var engine: Button
    private lateinit var devTools: Button
    private lateinit var bars: Button
    private lateinit var export: Button
    private lateinit var replyTest: Button
    private lateinit var selfTest: Button
    private lateinit var quality: Button
    private lateinit var compression: Button
    private var picture: Bitmap? = null
    private var received: Bitmap? = null
    private var pendingSave: Bitmap? = null
    private lateinit var preview: ImageView
    private lateinit var empty: TextView
    private lateinit var status: TextView
    private lateinit var action: Button
    private lateinit var secondary: Button
    private lateinit var sendTab: Button
    private lateinit var receiveTab: Button
    private lateinit var micMode: Button
    private var mode = Audio.Mode.MIC
    private lateinit var signal: TextView
    private lateinit var signalToggle: Button
    private lateinit var bar: ProgressBar
    private val mint = Color.rgb(165,239,205)
    private val dark = Color.rgb(16,18,22)
    private val panel = Color.rgb(34,38,45)
    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
    private fun shape(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(14).toFloat()
    }

    private fun options(title: String, names: List<String>, current: Int, pick: (Int) -> Unit) {
        android.app.AlertDialog.Builder(this,android.app.AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle(title)
            .setSingleChoiceItems(names.toTypedArray(),current) { dialog,index ->
                dialog.dismiss()
                if (index!=current) pick(index)
            }
            .setNegativeButton("Cancel",null).show()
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
            setAllCaps(false)
            setTextColor(Color.WHITE)
            textSize = 16f
            UiMotion.decorate(this,dp(14).toFloat())
            setOnClickListener { click() }
        }
        val heading = LinearLayout(this)
        heading.addView(label("Acoup", 34f), LinearLayout.LayoutParams(0, -1, 1f))
        devTools = button("Dev Tools") {
            startActivity(Intent(this, CalibrationActivity::class.java).putExtra("mic",mode.ordinal))
        }
        devTools.background = shape(panel)
        devTools.setTextColor(mint)
        devTools.setPadding(dp(14),0,dp(14),0)
        heading.addView(devTools, LinearLayout.LayoutParams(-2, -1))
        add(heading, 50, 0)
        add(label("Images over sound   ·   v$appVersion", 12f).apply { setTextColor(mint) }, 24, 0)
        val tabs = LinearLayout(this)
        sendTab = button("Send") { sending = true; expanded = false; showTools = false; refresh() }
        receiveTab = button("Receive") { sending = false; expanded = false; showTools = false; refresh() }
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
        empty = label("",15f).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.LTGRAY)
            background = shape(Color.rgb(25,28,34))
            setPadding(dp(16),dp(12),dp(16),dp(12))
        }
        add(empty,120,18)
        estimate = label("",15f).apply { gravity = Gravity.CENTER; setTextColor(mint) }
        box.addView(estimate,LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(8) })
        status = label("",15f).apply { gravity = Gravity.CENTER }
        status.minHeight = dp(48)
        box.addView(status,LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(4) })
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 96 }
        add(bar, 8)
        val manager = getSystemService(android.media.AudioManager::class.java)
        val raw = manager.getProperty(android.media.AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val modes = Audio.Mode.values().filter { raw || it != Audio.Mode.RAW }

        action = button("") {
            when {
                busy -> stop()
                sending && picture == null -> choose()
                sending && selected==Engine.FSK && checkSelfPermission(RECORD_AUDIO)!=0 ->
                    requestPermissions(arrayOf(RECORD_AUDIO),4)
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
        signalToggle = button("") {
            UiMotion.expand(box)
            showSignal = !showSignal
            signal.visibility = if (showSignal) View.VISIBLE else View.GONE
            signalToggle.text = if (showSignal) "Hide signal details" else "Signal details"
        }
        signalToggle.background = shape(panel)
        signalToggle.setTextColor(mint)
        add(signalToggle,48,8)
        signal = label("",13f).apply {
            setTextColor(mint)
            background = shape(panel)
            setPadding(dp(14),dp(10),dp(14),dp(10))
        }
        box.addView(signal,LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(6) })
        settings = button("") {
            UiMotion.expand(box)
            expanded = !expanded
            showTools = false
            refresh()
        }
        settings.background = shape(panel)
        settings.textSize = 15f
        add(settings,60,20)
        micMode = button("") {
            options("Microphone",modes.map { it.title },modes.indexOf(mode)) {
                mode = modes[it]
                refresh()
            }
        }
        engine = button("") {
            val choices = availableEngines
            options("Transfer mode",choices.map { it.title },choices.indexOf(selected)) {
                selected = choices[it]
                refresh()
            }
        }
        frequency = button("") {
            val bands = Fsk.Band.values()
            options("Frequency",bands.map { it.label },band.ordinal) {
                band = bands[it]
                refresh()
            }
        }
        durationButton = button("") {
            if (selected==Engine.ANALOG) {
                val speeds = Analog.Speed.values()
                options("Scan speed",speeds.map { "${it.title} · ${it.cell/48.0} ms" },scanSpeed.ordinal) {
                    scanSpeed = speeds[it]
                    refresh()
                }
                return@button
            }
            val choices = Fsk.Timing.values()
            val labels = listOf("1.25 ms · Fastest","1.5 ms · Default fallback","1.75 ms","2 ms · Slowest",
                "Auto · Default · Fallback ${timing.label}")
            options("Symbol duration",labels,if (autoSpeed) choices.size else timing.ordinal) {
                autoSpeed = it==choices.size
                if (!autoSpeed) timing = choices[it]
                refresh()
            }
        }
        passesButton = button("") {
            val choices = listOf(Analog.Passes.FIVE,Analog.Passes.TWO)
            options("Refresh passes",listOf("5 passes · Faster preview","2 passes · Older receivers"),
                choices.indexOf(scanPasses)) {
                scanPasses = choices[it]
                refresh()
            }
        }
        quality = button("") {
            options("Image size",listOf("Standard · Up to 128 px","Detail · Up to 192 px"),if (detailed) 1 else 0) {
                detailed = it==1
                source?.let { original -> prepare(original) } ?: refresh()
            }
        }
        compression = button("") {
            options("Compression",listOf("Adaptive · Slight loss","Original · JPEG 85"),
                if (adaptiveCompression) 0 else 1) {
                adaptiveCompression = it==0
                source?.let { original -> prepare(original) } ?: refresh()
            }
        }
        fun section(title: String) = label(title,13f).apply { setTextColor(Color.LTGRAY) }
        transferHeading = section("Transfer")
        imageHeading = section("Image")
        micHeading = section("Microphone")
        fun addControl(control: Button) {
            control.background = shape(panel)
            control.setTextColor(mint)
            add(control,48,6)
        }
        add(transferHeading,24,12)
        for (control in listOf(engine,durationButton,frequency,passesButton)) addControl(control)
        add(imageHeading,24,12)
        for (control in listOf(quality,compression)) addControl(control)
        add(micHeading,24,12)
        addControl(micMode)
        tools = button("") {
            UiMotion.expand(box)
            showTools = !showTools
            expanded = false
            refresh()
        }
        tools.background = shape(dark)
        tools.setTextColor(Color.LTGRAY)
        add(tools,48)
        replyTest = button("") {
            if (checkSelfPermission(RECORD_AUDIO)==0) testReply()
            else requestPermissions(arrayOf(RECORD_AUDIO),5)
        }
        replyTest.background = shape(panel)
        add(replyTest,48)
        selfTest = button("Test digital audio silently") { testDigital() }
        selfTest.background = shape(panel)
        add(selfTest,48)
        bars = button("Send test bars · 26 s") {
            runJob("Playing the reference WAV…") { id ->
                val pcm = assets.open("bars.wav").use(Wave::readFixture)
                val gaps = Audio.playFixture(pcm) { generation == id }
                post(id) { refresh("Test finished · Android buffer underruns $gaps") }
            }
        }
        export = button("Save WAV for PC comparison") {
            val frame = transfer ?: return@button
            runJob("Saving the exact digital signal…") { id ->
                val dir = checkNotNull(getExternalFilesDir(null))
                val temp = java.io.File(dir,"signal.tmp")
                try {
                    temp.outputStream().buffered().use { Wave.write(frame,it) { generation == id } }
                    if (generation == id) {
                        check(temp.renameTo(java.io.File(dir,"signal.wav")))
                        post(id) { refresh("WAV saved in app storage. Run Copy-Acoup-WAV on the PC.") }
                    }
                } finally { temp.delete() }
            }
        }
        for (control in listOf(bars,export)) {
            control.background = shape(panel)
            add(control,48)
        }
        setContentView(root)
        refresh()
    }

    private fun refresh(message: String? = null) {
        busy = false
        listening = false
        showSignal = false
        signal.visibility = View.GONE
        signalToggle.visibility = View.GONE
        bar.visibility = View.GONE
        bar.isIndeterminate = false
        settings.visibility = View.VISIBLE
        val speed = when (selected) {
            Engine.FSK -> " · ${band.title} · $timingTitle"
            Engine.ANALOG -> " · ${band.title} · ${scanSpeed.title} · ${scanPasses.count} passes"
            else -> ""
        }
        val summary = if (sending) "${selected.title}$speed" else "Microphone · ${mode.title}"
        settings.text = (if (expanded) "Hide settings  ▴" else "Settings  ▾") + "\n" + summary
        tools.visibility = if (sending) View.VISIBLE else View.GONE
        tools.text = if (showTools) "Hide test tools  ▴" else "Test tools  ▾"
        engine.visibility = if (expanded && sending) View.VISIBLE else View.GONE
        transferHeading.visibility = engine.visibility
        imageHeading.visibility = engine.visibility
        micHeading.visibility = if (expanded && !sending) View.VISIBLE else View.GONE
        engine.text = "Mode · ${selected.title}   ›"
        durationButton.visibility = if (expanded && sending && adjustable) View.VISIBLE else View.GONE
        passesButton.visibility = if (expanded && sending && selected==Engine.ANALOG) View.VISIBLE else View.GONE
        passesButton.text = "Refresh passes · ${scanPasses.count}   ›"
        frequency.visibility = durationButton.visibility
        frequency.text = "Frequency · ${band.title}   ›"
        durationButton.text = if (selected==Engine.ANALOG) "Scan speed · ${scanSpeed.title}   ›"
            else "Symbol duration · $timingTitle   ›"
        val frame = encoded
        val symbol = timing.takeIf { selected==Engine.FSK }
        if (!digital || frame==null) {
            transfer = null
            transferSource = null
        } else if (transfer==null || transferSource!==frame || transferMode!=selected ||
            transferTiming!=symbol || transferBand!=band) {
            transfer = Digital.Transfer(frame,selected==Engine.ROBUST,symbol,band)
            transferSource = frame
            transferMode = selected
            transferTiming = symbol
            transferBand = band
        }
        replyTest.visibility = if (showTools && sending && selected==Engine.FSK) View.VISIBLE else View.GONE
        replyTest.text = "Test reply · ${band.title}"
        selfTest.visibility = if (showTools && sending && digital && encoded != null) View.VISIBLE else View.GONE
        bars.visibility = if (showTools && sending) View.VISIBLE else View.GONE
        export.visibility = selfTest.visibility
        quality.visibility = if (expanded && sending) View.VISIBLE else View.GONE
        quality.text = if (detailed) "Image size · Detail   ›" else "Image size · Standard   ›"
        compression.visibility = if (expanded && sending && digital) View.VISIBLE else View.GONE
        compression.text = if (adaptiveCompression) "Compression · Adaptive   ›" else "Compression · Original   ›"
        estimate.visibility = if (sending && picture!=null) View.VISIBLE else View.GONE
        picture?.let {
            val size = Scan.Size(it.width, it.height)
            val name = if (detailed) "Detail" else "Standard"
            val duration = when {
                selected==Engine.ANALOG -> Analog.seconds(size,scanSpeed).toString()
                selected==Engine.CLASSIC -> size.seconds.toString()
                selected==Engine.FSK && autoSpeed -> transfer?.autoRange()
                selected==Engine.FSK -> transfer?.let { "${it.confirmedSeconds}–${it.seconds+3}" }
                else -> transfer?.seconds?.toString()
            }
            val codec = if (digital) encoded?.let { frame ->
                " · JPEG ${frame.quality}" + if (frame.savingsPercent>0) " · ${frame.savingsPercent}% smaller" else ""
            } ?: "" else ""
            estimate.text = "$name · ${it.width} × ${it.height} · ~${duration ?: "?"} s$codec"
        }
        micMode.visibility = if (expanded && !sending) View.VISIBLE else View.GONE
        micMode.text = "Mic mode · ${mode.title}   ›"
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        devTools.isEnabled = true
        sendTab.isEnabled = true
        receiveTab.isEnabled = true
        sendTab.setTextColor(if (sending) mint else Color.LTGRAY)
        receiveTab.setTextColor(if (sending) Color.LTGRAY else mint)
        sendTab.isSelected = sending
        receiveTab.isSelected = !sending
        sendTab.background = shape(if (sending) panel else dark)
        receiveTab.background = shape(if (sending) dark else panel)
        val bitmap = if (sending) picture else received
        preview.visibility = if (bitmap==null) View.GONE else View.VISIBLE
        preview.setImageBitmap(bitmap)
        empty.visibility = if (bitmap==null) View.VISIBLE else View.GONE
        empty.text = if (sending) "Image preview\nNo photo selected"
            else "Incoming image\nYour received image appears here."
        status.visibility = if (message==null && bitmap==null && !showTools &&
            !(sending && selected==Engine.FSK && autoSpeed) &&
            !(sending && adjustable && band==Fsk.Band.QUIET)) View.GONE else View.VISIBLE
        action.background = shape(mint)
        action.setTextColor(dark)
        action.text = when {
            !sending -> "Start listening"
            picture == null -> "Choose image"
            adjustable && band==Fsk.Band.QUIET -> "Send in Quiet mode"
            else -> "Send with sound"
        }
        secondary.visibility = if (bitmap == null) View.GONE else View.VISIBLE
        secondary.background = shape(panel)
        secondary.text = if (sending) "Change image" else "Save PNG"
        status.text = message ?: when {
            !sending -> "Start listening first. A short sound confirms a complete 4-FSK image."
            adjustable && band==Fsk.Band.QUIET ->
                "Quiet · 18–21 kHz. Lower the volume and keep both phones away from your ears. Still hear it? You’re pretty special!"
            showTools && selected==Engine.FSK -> "Start listening on the other phone, then tap Test reply. No photo needed."
            selected==Engine.FSK && autoSpeed -> "Auto checks the link before sending. If there’s no reply, it uses ${timing.label}."
            picture == null -> "Choose a photo to preview it and see how long sending will take."
            selected==Engine.ANALOG -> "Start listening first. The first pass previews the image. Later passes fill in the detail."
            selected==Engine.FSK -> "Start listening on the other phone first. A reply shortens the transfer."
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

    private fun prepare(original: Bitmap) {
        runJob("Preparing image…") { id -> prepareImage(original,id) }
    }

    private fun prepareImage(original: Bitmap, id: Int) {
        val size = Scan.fit(original.width, original.height, if (detailed) 192 else 128)
        val result = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        Canvas(result).apply {
            drawColor(Color.BLACK)
            drawBitmap(original, null, Rect(0, 0, size.width, size.height), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val frame = runCatching { StripCodec.encode(result,adaptiveCompression) }.getOrNull()
        post(id) {
            source = original
            picture = result
            encoded = frame
            if (frame == null) selected = Engine.ANALOG
            refresh(if (frame == null) "Image encoding failed. Analog is available." else null)
        }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        val uri = data?.data ?: return
        if (result != RESULT_OK) return
        if (request == 1) runJob("Opening image…") { id ->
            prepareImage(PhotoLoader.load(contentResolver, uri), id)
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
        if (code==5 && sending && !busy) {
            if (results.firstOrNull()==0) testReply() else refresh("Allow microphone access to test replies.")
        } else if (code==4 && sending && !busy) transmit()
        else if (code == 3 && results.firstOrNull() == 0 && !sending) listen()
        else refresh("Allow microphone access to receive images.")
    }

    private fun post(id: Int, block: () -> Unit) {
        runOnUiThread { if (generation == id) block() }
    }

    private fun runJob(message: String, task: (Int) -> Unit) {
        val id = ++generation
        busy = true
        status.visibility = View.VISIBLE
        bar.visibility = View.VISIBLE
        bar.isIndeterminate = listening
        if (listening) {
            signalToggle.visibility = View.VISIBLE
            signalToggle.text = "Signal details"
            signal.visibility = View.GONE
            if (received==null) empty.text = "Listening for sound…\nStart sending on the other phone."
        }
        settings.visibility = View.GONE
        tools.visibility = View.GONE
        estimate.visibility = View.GONE
        engine.visibility = View.GONE
        frequency.visibility = View.GONE
        durationButton.visibility = View.GONE
        passesButton.visibility = View.GONE
        replyTest.visibility = View.GONE
        selfTest.visibility = View.GONE
        bars.visibility = View.GONE
        export.visibility = View.GONE
        quality.visibility = View.GONE
        compression.visibility = View.GONE
        transferHeading.visibility = View.GONE
        imageHeading.visibility = View.GONE
        micHeading.visibility = View.GONE
        micMode.visibility = View.GONE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        devTools.isEnabled = false
        sendTab.isEnabled = false
        receiveTab.isEnabled = false
        secondary.visibility = View.GONE
        action.text = "Stop"
        action.background = shape(mint)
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

    private fun testReply() {
        val probe = Digital.replyTest(timing,band)
        bar.max = probe.count
        runJob("Testing the ${band.title} return path…") { id ->
            val result = Audio.sendDigital(probe,true,{ generation==id },{
                post(id) { status.text = "Listening for confirmation…" }
            }) { n -> post(id) { bar.progress = n } }
            post(id) { refresh("Reply test · ${result.delivery.note}") }
        }
    }

    private fun transmit() {
        val bitmap = picture ?: return
        if (digital) {
            val original = transfer ?: return refresh("Choose another photo or switch to Analog.")
            val request = original.timing!=null && checkSelfPermission(RECORD_AUDIO)==0
            val calibrateFirst = autoSpeed && request
            bar.max = if (request) original.backupAt else original.count
            runJob(if (calibrateFirst) "Auto · Checking four speeds…" else "Sending digital audio…") { id ->
                val negotiation = if (calibrateFirst) Audio.negotiate(original.band) { generation==id } else null
                if (generation!=id) return@runJob
                val choice = negotiation?.timing
                val frame = if (choice!=null) original.atTiming(choice) else original
                val prefix = when {
                    choice!=null -> "Auto · ${original.band.title} · ${choice.label}"
                    calibrateFirst -> "Fallback · ${frame.timing?.label} · ${negotiation?.note}"
                    else -> "Digital"
                }
                if (calibrateFirst) post(id) { status.text = "$prefix · About ${frame.confirmedSeconds}–${frame.seconds+3} s left" }
                val result = Audio.sendDigital(frame,request,{ generation==id },{
                    post(id) { status.text = "Listening for confirmation…" }
                }) { n ->
                    post(id) {
                        if (request && n>frame.backupAt) {
                            bar.max = frame.count-frame.backupAt
                            bar.progress = n-frame.backupAt
                            status.text = "Sending backup · ${bar.progress} of ${bar.max}"
                        } else {
                            bar.progress = n
                            status.text = "$prefix · Packet $n of ${bar.max}"
                        }
                    }
                }
                post(id) {
                    val note = when (result.delivery) {
                        Audio.Delivery.CONFIRMED -> "Image confirmed · Backup skipped"
                        Audio.Delivery.ONE_WAY -> if (frame.timing!=null) "Sent full image and header · Mic permission off"
                            else "Playback finished · Android buffer underruns ${result.gaps}"
                        else -> "${result.delivery.note}. Repeated the image header."
                    }
                    refresh(if (calibrateFirst) "$prefix\n$note" else note)
                }
            }
            return
        }
        val size = Scan.Size(bitmap.width, bitmap.height)
        bar.max = size.height
        runJob("Sending…") { id ->
            val pixels = IntArray(size.width * size.height)
            bitmap.getPixels(pixels, 0, size.width, 0, 0, size.width, size.height)
            val passes = if (selected==Engine.ANALOG) scanPasses else Analog.Passes.TWO
            Audio.send(size,pixels,scanSpeed.takeIf { selected==Engine.ANALOG },band,passes,{ generation==id }) { count ->
                post(id) {
                    bar.progress = count
                    val y = if (selected==Engine.ANALOG) passes.rowAt(count-1,size.height) else size.rowAt(count-1)
                    status.text = "Sending · Pass ${passes.passOf(y,size.height)} of ${passes.total(size.height)} · $count / ${size.height}"
                }
            }
            post(id) { refresh("Playback finished. Check the receiving phone.") }
        }
    }

    private fun testDigital() {
        val frame = transfer ?: return
        bar.max = frame.count
        runJob("Testing JPEG and audio locally…") { id ->
            var decoded = 0
            val assembler = Digital.Assembler({}, { size, y, bytes ->
                val pixels = StripCodec.decode(size,y,bytes)
                if (pixels != null) decoded += pixels.size / size.width
                pixels != null
            }, {})
            val feed: (ShortArray) -> Unit = if (frame.timing!=null) {
                val reader = Fsk.Reader(assembler::accept);
                { data: ShortArray -> reader.feed(data) }
            } else if (frame.robust) {
                val reader = Tones.Reader(Robust.Join(assembler::accept)::accept);
                { data: ShortArray -> reader.feed(data) }
            } else {
                val reader = Modem.Reader(assembler::accept);
                { data: ShortArray -> reader.feed(data) }
            }
            frame.emit({ generation==id },feed) { n ->
                post(id) { bar.progress = n }
            }
            post(id) {
                val ok = decoded == picture?.height && assembler.packets == encoded?.packets?.size
                refresh(if (ok) "Local test passed · $decoded rows decoded. Speakers and mic untested."
                        else "Local test failed · $decoded rows decoded.")
            }
        }
    }

    // Only received rows are interpolation anchors. Estimated rows can be replaced at any time.
    private fun interpolatePreview(image: Bitmap, seen: BooleanArray, y: Int, pixels: IntArray) {
        val width = image.width
        var above = y-1
        while (above>=0 && !seen[above]) above--
        var below = y+1
        while (below<seen.size && !seen[below]) below++

        fun fillBetween(top: Int, bottom: Int, a: IntArray, b: IntArray) {
            val span = bottom-top
            if (span<=1) return
            val row = IntArray(width)
            for (r in top+1 until bottom) {
                val left = bottom-r
                val right = r-top
                for (x in row.indices) {
                    fun channel(shift: Int) =
                        (((a[x] ushr shift and 255)*left+(b[x] ushr shift and 255)*right+span/2)/span)
                    row[x] = -0x1000000 or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
                }
                image.setPixels(row,0,width,0,r,width,1)
            }
        }
        fun extend(start: Int, end: Int) {
            if (start>=end) return
            val repeated = IntArray(width*(end-start))
            for (r in start until end) pixels.copyInto(repeated,(r-start)*width)
            image.setPixels(repeated,0,width,0,start,width,end-start)
        }
        if (above<0) {
            extend(0,y)
        } else if (y-above>1) {
            val other = IntArray(width)
            image.getPixels(other,0,width,0,above,width,1)
            fillBetween(above,y,other,pixels)
        }
        if (below==seen.size) {
            extend(y+1,seen.size)
        } else if (below-y>1) {
            val other = IntArray(width)
            image.getPixels(other,0,width,0,below,width,1)
            fillBetween(y,below,pixels,other)
        }
    }

    private fun listen() {
        listening = true
        var frame: Bitmap? = null
        var seen = BooleanArray(0)
        var count = 0
        runJob("Listening for Acoup…") { id ->
            val assembler = Digital.Assembler({ size ->
                post(id) {
                    frame = Bitmap.createBitmap(size.width,size.height,Bitmap.Config.ARGB_8888)
                    frame?.eraseColor(Color.BLACK)
                    count = 0
                    bar.isIndeterminate = false
                    bar.max = size.height
                    preview.setImageBitmap(frame)
                    preview.visibility = View.VISIBLE
                    empty.visibility = View.GONE
                    status.text = "Digital · Waiting for image strips…"
                }
            }, { size, y, bytes ->
                val pixels = StripCodec.decode(size,y,bytes)
                if (pixels != null) post(id) {
                    val image = frame ?: return@post
                    val rows = pixels.size/size.width
                    image.setPixels(pixels,0,size.width,0,y,size.width,rows)
                    count += rows
                    bar.progress = count
                    received = image
                    preview.invalidate()
                    status.text = "Digital · $count of ${size.height} rows"
                    if (count == size.height) {
                        status.text = "All $count rows received · Finishing…"
                    }
                }
                pixels != null
            }, {
                post(id) {
                    if (count==bar.max) return@post
                    generation++
                    refresh(if (count == 0) "No strips decoded. Retry or use Analog."
                        else "Digital · $count of ${bar.max} rows received · Partial image")
                }
            })
            val replied = Audio.listen(mode, { generation == id }, { reading, syncs, route ->
                val peak = reading.peak
                post(id) {
                    if (showSignal) {
                        val level = if (peak == 0) "silent" else {
                            val db = (20 * kotlin.math.log10(peak / 32768.0)).toInt()
                            "$db dBFS"
                        }
                        val tone = if (reading.amplitude < 2) "—" else {
                            val db = (20 * kotlin.math.log10(reading.amplitude / 32768.0)).toInt()
                            "${reading.hz} Hz at $db dBFS"
                        }
                        val peaks = reading.rise?.joinToString(" / ") ?: "Measuring…"
                        signal.text = "$route · $level · ${mode.title}\nStrongest tone · $tone\n1–4 kHz rise (dB) · $peaks\n$syncs"
                    }
                    if (frame == null) {
                        val message = when {
                        peak == 0 -> "No microphone input. Check Android mic access."
                        !reading.ready -> "Measuring background sound…"
                        syncs.startsWith("Auto") -> "$syncs · Waiting for image…"
                        syncs.startsWith("4-FSK") -> "Digital · Receiving image header…"
                        else -> "Ready · Start the sender now."
                        }
                        if (status.text.toString()!=message) status.text = message
                    }
                }
            }, assembler, { showSignal }) { size, y, pixels, passes ->
                post(id) {
                    val (width, height) = size
                    if (frame == null || frame?.width!=width || frame?.height!=height) {
                        frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        frame?.eraseColor(Color.BLACK)
                        seen = BooleanArray(height)
                        bar.isIndeterminate = false
                        bar.max = height
                        count = 0
                    }
                    val image = frame ?: return@post
                    if (image.width != width || image.height != height) return@post
                    if (seen[y]) return@post
                    count++
                    seen[y] = true
                    image.setPixels(pixels, 0, width, 0, y, width, 1)
                    interpolatePreview(image,seen,y,pixels)
                    received = image
                    preview.visibility = View.VISIBLE
                    empty.visibility = View.GONE
                    preview.setImageBitmap(image)
                    preview.invalidate()
                    bar.progress = count
                    status.text = "Receiving · Pass ${passes.passOf(y,height)} of ${passes.total(height)} · $count / $height"
                    if (count == height || y == passes.rowAt(height-1,height)) {
                        generation++
                        refresh(if (count == height) "All rows received" else "$count of $height rows received • Partial image")
                    }
                }
            }
            if (assembler.complete || replied!=Audio.Reply.NONE) post(id) {
                val note = if (replied==Audio.Reply.NONE) "" else " · ${replied.note}"
                val summary = if (assembler.complete) "All $count rows received" else "Reply test"
                refresh("$summary$note")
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
