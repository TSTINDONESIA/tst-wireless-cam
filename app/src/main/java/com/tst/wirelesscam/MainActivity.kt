package com.tst.wirelesscam

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Range
import android.hardware.camera2.CaptureRequest
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.media.AudioManager
import android.media.ToneGenerator
import android.view.animation.LinearInterpolator
import android.text.InputType
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.sources.video.Camera2Source
import com.pedro.library.srt.SrtStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * TST Wireless Cam
 * Android camera -> SRT -> vMix.
 *
 * UI is intentionally built in code so the project remains small and easy to edit.
 * Camera controls use RootEncoder Camera2Source where the Android device exposes them.
 */
class MainActivity : AppCompatActivity(), ConnectChecker, SurfaceHolder.Callback {

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private val BG = Color.parseColor("#040914")
        private val PANEL = Color.parseColor("#101A2E")
        private val PANEL_2 = Color.parseColor("#16243F")
        private val BLUE = Color.parseColor("#1688FF")
        private val CYAN = Color.parseColor("#18D8FF")
        private val WHITE = Color.WHITE
        private val MUTED = Color.parseColor("#91A2BD")
        private val GREEN = Color.parseColor("#24D47B")
        private val RED = Color.parseColor("#FF5264")
        private val AMBER = Color.parseColor("#FFB547")
        private val STROKE = Color.parseColor("#263858")
        private val TALLY_RED = Color.parseColor("#FF1F3D")
        private val TALLY_GREEN = Color.parseColor("#1FE06B")

        // Tally states
        private const val T_OFF = 0        // tally disabled
        private const val T_OFFLINE = 1    // enabled, not connected to vMix
        private const val T_IDLE = 2       // connected, camera not on PGM/PVW
        private const val T_PREVIEW = 3    // camera in Preview
        private const val T_PROGRAM = 4    // camera in Program (LIVE)
    }

    private val resNames = listOf("720p", "1080p", "1440p", "4K")
    private val resSizes = listOf(1280 to 720, 1920 to 1080, 2560 to 1440, 3840 to 2160)
    private val fpsList = listOf(25, 30, 50, 60)
    private val modeNames = listOf("ULTRA LOW LATENCY", "BALANCED", "HIGH QUALITY")
    private val modeFactor = listOf(0.05, 0.08, 0.13)

    private lateinit var stream: SrtStream
    private lateinit var surface: SurfaceView
    private lateinit var prefs: SharedPreferences
    private val ui = Handler(Looper.getMainLooper())
    private val retryHandler = Handler(Looper.getMainLooper())

    private var surfaceReady = false
    private var prepared = false
    private var wantStreaming = false
    private var autoStartPending = false
    private var torchOn = false
    private var lastBitrateBps = 0L
    private var status = "READY"
    private var manualCamera = false
    private var manualIso = 400
    private var manualShutterNs = 10_000_000L
    private var manualFocus = 0f
    // video / camera state (applied live from the KAMERA panel)
    private var resIdx = 1
    private var fpsIdx = 1
    private var wbIdx = 0
    private var evIdx = 0
    private var focusAuto = true
    private var stabIdx = 0
    private val stabChips = mutableListOf<Button>()
    private val stabLabels = listOf("MATI", "STABIL", "ULTRA STABIL")
    private var appliedKey = ""
    private val wbLabels = listOf("AUTO", "SIANG", "MENDUNG", "TEDUH", "LAMPU", "NEON")
    private val wbNames = listOf("Auto (otomatis)", "Daylight  ±5500K  (siang / outdoor cerah)", "Cloudy  ±6500K  (mendung)", "Shade  ±7500K  (teduh / bayangan)", "Tungsten  ±3000K  (lampu kuning / indoor)", "Fluorescent  ±4000K  (lampu neon / TL)")
    private val wbModes = listOf(
        CaptureRequest.CONTROL_AWB_MODE_AUTO, CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT, CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
        CaptureRequest.CONTROL_AWB_MODE_SHADE, CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT, CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT
    )
    private val fpsChips = mutableListOf<Button>()
    private val resChips = mutableListOf<Button>()
    private val wbChips = mutableListOf<Button>()
    private val tabButtons = mutableListOf<Button>()
    private val tabPanels = mutableListOf<View>()
    private lateinit var wbCaption: TextView
    private lateinit var stabCaption: TextView
    private lateinit var zoomLabel: TextView
    private lateinit var mainBtn: Button
    private lateinit var controlsPanel: ScrollView
    private lateinit var settingsInfo: TextView

    private lateinit var statusView: TextView
    private lateinit var infoView: TextView
    private lateinit var settingsPanel: ScrollView
    private lateinit var etName: EditText
    private lateinit var etIp: EditText
    private lateinit var etPort: EditText
    private lateinit var spMode: Spinner
    private lateinit var swAuto: SwitchCompat
    private lateinit var swAutoStart: SwitchCompat
    private lateinit var swManual: SwitchCompat
    private lateinit var isoValue: TextView
    private lateinit var shutterValue: TextView
    private lateinit var exposureValue: TextView
    private lateinit var focusValue: TextView
    private lateinit var zoomSeek: SeekBar

    // vMix tally
    private lateinit var etApiPort: EditText
    private lateinit var spTallySrc: Spinner
    private lateinit var etTallyIp: EditText
    private lateinit var etInput: EditText
    private lateinit var swTally: SwitchCompat
    private lateinit var tallyBorder: View
    private lateinit var tallyBadge: TextView
    private lateinit var swTallyVib: SwitchCompat
    private lateinit var swTallyBeep: SwitchCompat
    private var tallyState = -1
    private var tallyLiveSince = 0L
    private var tallyPulse: ObjectAnimator? = null
    private var tallyTone: ToneGenerator? = null
    private val tallyGen = AtomicInteger(0)
    @Volatile private var tallySocket: Socket? = null
    @Volatile private var tallyThread: Thread? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("tst_cam", MODE_PRIVATE)
        if (prefs.getBoolean("tally_only", false)) {
            startActivity(Intent(this, TallyActivity::class.java)); finish(); return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        surface = SurfaceView(this)
        surface.holder.addCallback(this)
        stream = SrtStream(this, this)
        setContentView(buildUi())
        loadConfig()
        refreshChips()
        restartTally()
        autoStartPending = swAutoStart.isChecked
        ensurePermissions()
        setStatus("READY")
        ui.post(ticker)
    }

    override fun onResume() { super.onResume(); ChatLink.attach(this) }

    override fun onPause() { super.onPause(); ChatLink.detach() }

    override fun onDestroy() {
        stopTally()
        tallyPulse?.cancel()
        try { tallyTone?.release() } catch (_: Exception) {}
        ui.removeCallbacksAndMessages(null)
        retryHandler.removeCallbacksAndMessages(null)
        try {
            if (stream.isStreaming) stream.stopStream()
            if (stream.isOnPreview) stream.stopPreview()
            stream.release()
        } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surfaceReady = true
        startPreviewIfPossible()
    }
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        try { if (stream.isOnPreview) stream.stopPreview() } catch (_: Exception) {}
    }

    private fun hasPerms(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun ensurePermissions() {
        if (!hasPerms()) ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), 10)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (hasPerms()) startPreviewIfPossible() else setStatus("CAMERA / MIC PERMISSION DENIED")
    }

    private fun selRes() = resSizes[resIdx.coerceIn(0, resSizes.lastIndex)]
    private fun selFps() = fpsList[fpsIdx.coerceIn(0, fpsList.lastIndex)]
    private fun videoKey() = "$resIdx/$fpsIdx/${spMode.selectedItemPosition}"
    private fun selMode() = spMode.selectedItemPosition.coerceAtLeast(0)
    private fun targetBitrate(): Int {
        val (w, h) = selRes()
        return (w.toLong() * h * selFps() * modeFactor[selMode()]).toLong().coerceIn(1_500_000L, 25_000_000L).toInt()
    }

    private fun prepare(): Boolean {
        val (w, h) = selRes()
        return try {
            stream.prepareVideo(w, h, targetBitrate(), selFps()) && stream.prepareAudio(44100, true, 128 * 1000)
        } catch (_: Exception) { false }
    }

    private fun startPreviewIfPossible() {
        if (!surfaceReady || !hasPerms() || stream.isStreaming) return
        try {
            if (!prepared) {
                prepared = prepare()
                if (!prepared) {
                    setStatus("${resNames[resIdx]} ${selFps()}FPS TIDAK DIDUKUNG")
                    toast("HP ini tidak mendukung ${resNames[resIdx]} ${selFps()} FPS. Turunkan resolusi atau FPS.")
                    return
                }
                appliedKey = videoKey()
            }
            if (!stream.isOnPreview) stream.startPreview(surface)
            applyCameraControls()
        } catch (e: Exception) {
            setStatus("CAMERA ERROR: ${e.message}")
            return
        }
        if (wantStreaming) startNow() else if (autoStartPending) { autoStartPending = false; clickStart() }
    }

    private fun clickStart() {
        if (!hasPerms()) { ensurePermissions(); return }
        val ip = etIp.text.toString().trim()
        val port = etPort.text.toString().trim().toIntOrNull()
        if (ip.isEmpty() || port == null) { toast("Isi IP PC vMix dan port di SETTINGS"); showSettings(true); return }
        saveConfig(); wantStreaming = true; startNow()
    }

    private fun startNow() {
        if (stream.isStreaming || !surfaceReady) return
        val ip = etIp.text.toString().trim()
        val port = etPort.text.toString().trim().toIntOrNull() ?: return
        if (!prepared) { startPreviewIfPossible(); if (!prepared) return }
        setStatus("CONNECTING  •  $ip:$port")
        try { stream.startStream("srt://$ip:$port/live") } catch (e: Exception) { setStatus("START FAILED: ${e.message}"); scheduleReconnect() }
    }

    private fun clickStop() {
        wantStreaming = false; retryHandler.removeCallbacksAndMessages(null)
        try { if (stream.isStreaming) stream.stopStream() } catch (_: Exception) {}
        lastBitrateBps = 0; setStatus("STOPPED")
    }

    private fun onReconnect() {
        retryHandler.removeCallbacksAndMessages(null)
        try { if (stream.isStreaming) stream.stopStream() } catch (_: Exception) {}
        wantStreaming = true; retryHandler.postDelayed({ startNow() }, 500)
    }

    private fun scheduleReconnect() {
        if (!wantStreaming || !swAuto.isChecked) return
        retryHandler.removeCallbacksAndMessages(null)
        retryHandler.postDelayed({ if (wantStreaming && !stream.isStreaming) startNow() }, 2000)
    }

    override fun onConnectionStarted(url: String) {}
    override fun onConnectionSuccess() = runOnUiThread { setStatus("LIVE  •  SENDING TO vMix") }
    override fun onConnectionFailed(reason: String) = runOnUiThread {
        try { if (stream.isStreaming) stream.stopStream() } catch (_: Exception) {}
        lastBitrateBps = 0; setStatus("FAILED: $reason"); scheduleReconnect()
    }
    override fun onNewBitrate(bitrate: Long) { lastBitrateBps = bitrate }
    override fun onDisconnect() = runOnUiThread {
        lastBitrateBps = 0
        if (wantStreaming && !status.startsWith("FAILED")) setStatus("DISCONNECTED")
        scheduleReconnect()
    }
    override fun onAuthError() = runOnUiThread { setStatus("AUTH ERROR") }
    override fun onAuthSuccess() {}

    // ───────────────────────── vMix TALLY ─────────────────────────
    // Connects to the vMix TCP API (default port 8099) and sends "SUBSCRIBE TALLY".
    // vMix answers "TALLY OK 0120..." : one digit per input (0 = off, 1 = Program, 2 = Preview).
    // Sumber tally: 0 = vMix (TCP API 8099), 1 = ATEM Mini langsung (UDP 9910, input HDMI N = nomor N).
    private fun tallyDefaultPort(src: Int) = when (src) { 1 -> AtemTally.PORT; 2 -> RgbLinkTally.PORT; else -> 8099 }

    private fun atemLoop(gen: Int, host: String, port: Int, input: Int) {
        AtemTally.run(host, port, { gen == tallyGen.get() },
            { pgm, pvw -> postTally(gen, when (input) { pgm -> T_PROGRAM; pvw -> T_PREVIEW; else -> T_IDLE }) },
            { postTally(gen, T_OFFLINE) },
            {},
            { s -> AtemTally.bindToWifi(this, s) })
    }

    private fun rgbLoop(gen: Int, host: String, port: Int, input: Int) {
        RgbLinkTally.run(host, port, { gen == tallyGen.get() },
            { pgm, pvw -> postTally(gen, when (input) { pgm -> T_PROGRAM; pvw -> T_PREVIEW; else -> T_IDLE }) },
            { postTally(gen, T_OFFLINE) },
            {},
            { s -> AtemTally.bindToWifi(this, s) })
    }

    private fun restartTally() {
        stopTally()
        if (!::swTally.isInitialized || !swTally.isChecked) { applyTally(T_OFF); return }
        // vMix selalu memakai IP PC vMix. Kolom IP ATEM hanya berlaku untuk sumber ATEM.
        val pcIp = etIp.text.toString().trim()
        val host = if (spTallySrc.selectedItemPosition != 0) etTallyIp.text.toString().trim().ifEmpty { pcIp } else pcIp
        val src = spTallySrc.selectedItemPosition
        val typed = etApiPort.text.toString().trim().toIntOrNull()
        // Port bawaan sumber lain yang tertinggal (8099 / 9910) diabaikan.
        val apiPort = if (typed == null || typed in listOf(8099, AtemTally.PORT, RgbLinkTally.PORT)) tallyDefaultPort(src) else typed
        val input = etInput.text.toString().trim().toIntOrNull() ?: 0
        if (host.isEmpty() || input < 1) { applyTally(T_OFF); return }
        val gen = tallyGen.get()
        applyTally(T_OFFLINE)
        tallyThread = Thread {
            when (src) {
                1 -> atemLoop(gen, host, apiPort, input)
                2 -> rgbLoop(gen, host, apiPort, input)
                else -> tallyLoop(gen, host, apiPort, input)
            }
        }.apply { isDaemon = true; start() }
    }

    private fun stopTally() {
        tallyGen.incrementAndGet()
        try { tallySocket?.close() } catch (_: Exception) {}
        tallySocket = null
        tallyThread?.interrupt()
        tallyThread = null
    }

    private fun postTally(gen: Int, state: Int) {
        if (gen != tallyGen.get()) return
        runOnUiThread { if (gen == tallyGen.get()) applyTally(state) }
    }

    private fun tallyLoop(gen: Int, host: String, port: Int, input: Int) {
        var useWifi = true
        while (gen == tallyGen.get()) {
            var sock: Socket? = null
            try {
                sock = Socket()
                if (useWifi) AtemTally.bindToWifi(this, sock)
                sock.keepAlive = true
                sock.tcpNoDelay = true
                sock.connect(InetSocketAddress(host, port), 3000)
                tallySocket = sock
                sock.getOutputStream().apply { write("SUBSCRIBE TALLY\r\n".toByteArray(Charsets.US_ASCII)); flush() }
                val reader = sock.getInputStream().bufferedReader(Charsets.US_ASCII)
                var gotTally = false
                while (gen == tallyGen.get()) {
                    val line = reader.readLine() ?: break
                    when {
                        line.startsWith("TALLY OK ") -> {
                            val digits = line.removePrefix("TALLY OK ").trim()
                            val state = when (digits.getOrNull(input - 1)) {
                                '1' -> T_PROGRAM
                                '2' -> T_PREVIEW
                                else -> T_IDLE
                            }
                            gotTally = true
                            postTally(gen, state)
                        }
                        line.startsWith("SUBSCRIBE OK") && !gotTally -> postTally(gen, T_IDLE)
                    }
                }
            } catch (_: InterruptedException) {
                return
            } catch (_: Exception) {
            } finally {
                try { sock?.close() } catch (_: Exception) {}
            }
            if (gen != tallyGen.get()) return
            postTally(gen, T_OFFLINE)
            useWifi = !useWifi // coba bergantian: lewat Wi-Fi, lalu rute biasa
            try { Thread.sleep(2000) } catch (_: InterruptedException) { return }
        }
    }

    private fun tallyName(): String = etName.text.toString().trim().ifEmpty { "CAM" }

    private fun tallyBadgeText(state: Int): String = when (state) {
        T_PROGRAM -> {
            val sec = (SystemClock.elapsedRealtime() - tallyLiveSince) / 1000
            "●  LIVE  •  ${tallyName()}  •  " + String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60)
        }
        T_PREVIEW -> "●  PREVIEW  •  ${tallyName()}"
        T_IDLE -> "TALLY  •  ${tallyName()}  •  STANDBY"
        else -> "TALLY  •  OFFLINE"
    }

    private val tallyTicker = object : Runnable {
        override fun run() {
            if (tallyState == T_PROGRAM) {
                tallyBadge.text = tallyBadgeText(T_PROGRAM)
                ui.postDelayed(this, 500)
            }
        }
    }

    private fun tallyFeedback(level: Int) {
        if (::swTallyVib.isInitialized && swTallyVib.isChecked) try {
            @Suppress("DEPRECATION")
            val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (v != null && v.hasVibrator()) {
                val pattern = when (level) { 2 -> longArrayOf(0, 250, 100, 250); 1 -> longArrayOf(0, 120); else -> longArrayOf(0, 40) }
                @Suppress("DEPRECATION")
                if (android.os.Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(pattern, -1)) else v.vibrate(pattern, -1)
            }
        } catch (_: Exception) {}
        if (::swTallyBeep.isInitialized && swTallyBeep.isChecked && level > 0) try {
            if (tallyTone == null) tallyTone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
            tallyTone?.startTone(if (level == 2) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP, 200)
        } catch (_: Exception) {}
    }

    private fun applyTally(state: Int) {
        if (!::tallyBorder.isInitialized) return
        if (state == tallyState) return
        val prev = tallyState
        tallyState = state
        val border = android.graphics.drawable.GradientDrawable().apply { setColor(Color.TRANSPARENT) }
        val badgeBg = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(10).toFloat() }
        ui.removeCallbacks(tallyTicker)
        tallyPulse?.cancel(); tallyBorder.alpha = 1f
        when (state) {
            T_PROGRAM -> {
                tallyLiveSince = SystemClock.elapsedRealtime()
                border.setStroke(dp(10), TALLY_RED)
                tallyBorder.background = border; tallyBorder.visibility = View.VISIBLE
                badgeBg.setColor(TALLY_RED); tallyBadge.setTextColor(WHITE)
                if (tallyPulse == null) tallyPulse = ObjectAnimator.ofFloat(tallyBorder, "alpha", 1f, 0.2f).apply {
                    duration = 700; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; interpolator = LinearInterpolator()
                }
                tallyPulse?.start()
                ui.post(tallyTicker)
            }
            T_PREVIEW -> {
                border.setStroke(dp(10), TALLY_GREEN)
                tallyBorder.background = border; tallyBorder.visibility = View.VISIBLE
                badgeBg.setColor(TALLY_GREEN); tallyBadge.setTextColor(Color.BLACK)
            }
            T_IDLE -> {
                tallyBorder.visibility = View.GONE
                badgeBg.setColor(Color.argb(200, 8, 17, 34)); badgeBg.setStroke(dp(1), STROKE)
                tallyBadge.setTextColor(MUTED)
            }
            T_OFFLINE -> {
                tallyBorder.visibility = View.GONE
                badgeBg.setColor(Color.argb(200, 8, 17, 34)); badgeBg.setStroke(dp(1), AMBER)
                tallyBadge.setTextColor(AMBER)
            }
            else -> { tallyBorder.visibility = View.GONE; tallyBadge.visibility = View.GONE; return }
        }
        tallyBadge.text = tallyBadgeText(state)
        tallyBadge.background = badgeBg
        tallyBadge.visibility = View.VISIBLE

        if (prev != -1) {
            if (state == T_PROGRAM) tallyFeedback(2)
            else if (state == T_PREVIEW) tallyFeedback(1)
            else if (prev == T_PROGRAM) tallyFeedback(0)
        }
    }

    private fun camSource(): Camera2Source? = stream.videoSource as? Camera2Source
    private fun flip() { try { camSource()?.switchCamera(); torchOn = false; resetCameraControlsUi(); applyCameraControls() } catch (_: Exception) { toast("Ganti kamera gagal") } }
    private fun torch() { try { val src = camSource() ?: return; if (torchOn) src.disableLantern() else src.enableLantern(); torchOn = !torchOn } catch (_: Exception) { toast("Senter tidak tersedia") } }
    private fun zoom(level: Float) { try { camSource()?.setZoom(level) } catch (_: Exception) {} }

    // what the (back) camera really supports, used to grey out chips that would not work
    private fun backCamera(): CameraCharacteristics? = try {
        val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        cm.cameraIdList.map { cm.getCameraCharacteristics(it) }.firstOrNull { it.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
    } catch (_: Exception) { null }
    private val maxFps: Int by lazy { backCamera()?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.maxOfOrNull { it.upper } ?: 60 }
    private val fpsRanges: List<Range<Int>> by lazy { backCamera()?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList() ?: emptyList() }
    /** Best AE range that runs at exactly `fps` (e.g. [60,60]); null if the phone does not expose one. */
    private fun pickFpsRange(fps: Int): Range<Int>? =
        fpsRanges.filter { it.upper == fps }.maxByOrNull { it.lower } ?: fpsRanges.filter { it.upper > fps && it.lower <= fps }.minByOrNull { it.upper }
    private val eisModes: Set<Int> by lazy { backCamera()?.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.toSet() ?: emptySet() }
    private val oisModes: Set<Int> by lazy { backCamera()?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.toSet() ?: emptySet() }
    private val hasEis get() = eisModes.contains(1)            // VIDEO_STABILIZATION_MODE_ON
    private val hasPreviewStab get() = eisModes.contains(2)    // PREVIEW_STABILIZATION (Android 13+)
    private val hasOis get() = oisModes.contains(1)            // OPTICAL_STABILIZATION_MODE_ON
    private val awbSupported: Set<Int> by lazy { backCamera()?.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.toSet() ?: wbModes.toSet() }
    private val minFocusDiopter: Float by lazy { backCamera()?.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 10f }

    /** Applies white balance / exposure / focus in ONE capture request so nothing overrides anything else. */
    private fun applyCameraControls() {
        val src = camSource() ?: return
        try {
            if (manualCamera) { src.disableAutoExposure() } else { src.enableAutoExposure(); src.setExposure(evIdx) }
            if (focusAuto) src.enableAutoFocus() else src.disableAutoFocus()
        } catch (_: Exception) {}
        try {
            val wb = wbModes[wbIdx.coerceIn(0, wbModes.lastIndex)]
            val manual = manualCamera; val iso = manualIso; val shutter = manualShutterNs
            val af = focusAuto; val focus = manualFocus
            val fpsRange = pickFpsRange(selFps())
            val stab = stabIdx; val eis = hasEis; val pv = hasPreviewStab; val ois = hasOis
            src.setCustomRequest { b ->
                b.set(CaptureRequest.CONTROL_AWB_MODE, wb)
                if (fpsRange != null) b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                // Stabilisasi: MATI / STABIL (OIS + EIS) / ULTRA (OIS + preview stabilization Android 13+, fallback EIS)
                if (stab == 0) {
                    if (eis || pv) b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
                    if (ois) b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF)
                } else {
                    if (ois) b.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
                    val mode = if (stab == 2 && pv) 2 else if (eis) CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON else -1
                    if (mode >= 0) b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, mode)
                }
                if (manual) {
                    b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                    b.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
                    b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, shutter)
                } else b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                if (!af) {
                    b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                    b.set(CaptureRequest.LENS_FOCUS_DISTANCE, focus)
                }
            }
        } catch (_: Exception) {
            // Device-specific Camera2 capabilities vary; keep stream alive.
        }
    }

    /** Resolution / FPS / latency changes: re-prepare the encoder + camera right now (restarts the stream if it was live). */
    private fun applyVideoSettings() {
        saveConfig()
        val keepLive = wantStreaming || stream.isStreaming
        retryHandler.removeCallbacksAndMessages(null)
        try { if (stream.isStreaming) stream.stopStream() } catch (_: Exception) {}
        try { if (stream.isOnPreview) stream.stopPreview() } catch (_: Exception) {}
        prepared = false; lastBitrateBps = 0
        wantStreaming = keepLive
        setStatus("MENERAPKAN  ${resNames[resIdx]}  •  ${selFps()} FPS")
        startPreviewIfPossible()
    }

    private fun updateInfo() {
        val bat: Intent? = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bat?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val temp = (bat?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
        val mbps = lastBitrateBps / 1_000_000.0
        infoView.text = "${resNames[resIdx]} • ${selFps()}fps • ${String.format(Locale.US, "%.1f", mbps)} Mbps • BAT ${if (pct >= 0) "$pct%" else "?"}"
        if (::settingsInfo.isInitialized) settingsInfo.text = "HP ${phoneIp()}  →  vMix ${etIp.text.toString().ifBlank { "-" }}:${etPort.text.toString().ifBlank { "-" }}   •   ${String.format(Locale.US, "%.0f", temp)}°C"
        if (temp >= 43.0) setStatus("HP PANAS")
    }

    @Suppress("DEPRECATION")
    private fun phoneIp(): String = try {
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
        val ip = wm.connectionInfo.ipAddress
        if (ip == 0) "NO WI-FI" else "${ip and 0xff}.${(ip shr 8) and 0xff}.${(ip shr 16) and 0xff}.${(ip shr 24) and 0xff}"
    } catch (_: Exception) { "?" }

    private fun setStatus(s: String) { status = s; if (::statusView.isInitialized) statusView.text = "●  $s"; updateMainButton() }

    private fun updateMainButton() {
        if (!::mainBtn.isInitialized || !::stream.isInitialized) return
        val on = wantStreaming || stream.isStreaming
        mainBtn.text = if (on) "■  STOP" else "▶  START"
        mainBtn.background = rounded(if (on) Color.parseColor("#B3263A") else Color.parseColor("#0B8A55"))
    }

    private fun saveConfig() {
        prefs.edit().putString("name", etName.text.toString()).putString("ip", etIp.text.toString().trim()).putString("port", etPort.text.toString().trim())
            .putInt("res", resIdx).putInt("fps", fpsIdx).putInt("wb", wbIdx).putInt("stab", stabIdx).putInt("mode", spMode.selectedItemPosition)
            .putBoolean("auto", swAuto.isChecked).putBoolean("autostart", swAutoStart.isChecked)
            .putString("apiport", etApiPort.text.toString().trim()).putString("input", etInput.text.toString().trim()).putBoolean("tally", swTally.isChecked)
            .putInt("tally_src", spTallySrc.selectedItemPosition).putString("tally_ip", etTallyIp.text.toString().trim())
            .putBoolean("t_vib", swTallyVib.isChecked).putBoolean("t_beep", swTallyBeep.isChecked).apply()
        // IP PC vMix di mode kamera menggantikan IP vMix lama dari mode Tally Only.
        if (etIp.text.toString().trim().isNotEmpty()) prefs.edit().remove("tally_vmix_ip").apply()
    }

    private fun loadConfig() {
        etName.setText(prefs.getString("name", "TST CAM 01")); etIp.setText(prefs.getString("ip", "")); etPort.setText(prefs.getString("port", "9001"))
        resIdx = prefs.getInt("res", 1).coerceIn(0, resNames.lastIndex); fpsIdx = prefs.getInt("fps", 1).coerceIn(0, fpsList.lastIndex); wbIdx = prefs.getInt("wb", 0).coerceIn(0, wbModes.lastIndex); stabIdx = prefs.getInt("stab", 0).coerceIn(0, 2); spMode.setSelection(prefs.getInt("mode", 1).coerceIn(0, modeNames.lastIndex))
        swAuto.isChecked = prefs.getBoolean("auto", true); swAutoStart.isChecked = prefs.getBoolean("autostart", false)
        spTallySrc.setSelection(prefs.getInt("tally_src", 0).coerceIn(0, 2)); etTallyIp.setText(prefs.getString("tally_ip", ""))
        etApiPort.setText(prefs.getString("apiport", "8099")); etInput.setText(prefs.getString("input", "1")); swTally.isChecked = prefs.getBoolean("tally", true)
        swTallyVib.isChecked = prefs.getBoolean("t_vib", true); swTallyBeep.isChecked = prefs.getBoolean("t_beep", false)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView = TextView(this).apply {
        text = value; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun rounded(color: Int, stroke: Int = 0): android.graphics.drawable.GradientDrawable = android.graphics.drawable.GradientDrawable().apply {
        setColor(color); cornerRadius = dp(12).toFloat(); if (stroke > 0) setStroke(dp(1), stroke)
    }

    private fun sliderCard(title: String, value: TextView, max: Int, progress: Int, onChange: (Int) -> Unit): LinearLayout {
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rounded(PANEL, STROKE); setPadding(dp(12), dp(9), dp(12), dp(7)) }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(title, 12f, WHITE, true), LinearLayout.LayoutParams(0, WRAP, 1f)); head.addView(value)
        card.addView(head)
        val bar = SeekBar(this).apply { this.max = max; this.progress = progress; setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) onChange(p) }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        }) }
        card.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
        return card
    }

    // ───────────────────────── UI (simple: preview + 1 bottom bar + 2 drawers) ─────────────────────────
    private fun buildUi(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(BG) }
        root.addView(surface, FrameLayout.LayoutParams(MATCH, MATCH))

        // Top-left: small logo + status
        val topLeft = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        topLeft.addView(ImageView(this).apply { setImageResource(R.drawable.wc_logo); scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = "TST Indonesia Wireless Cam vMix" },
            LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(8) })
        statusView = text("●  READY", 12f, CYAN, true).apply { setPadding(dp(12), dp(7), dp(12), dp(7)); background = rounded(Color.argb(215, 5, 12, 28)) }
        topLeft.addView(statusView)
        root.addView(topLeft, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).apply { setMargins(dp(12), dp(10), 0, 0) })

        // Top-right: one compact line
        infoView = text("", 11f, WHITE, true).apply { typeface = Typeface.MONOSPACE; setPadding(dp(12), dp(7), dp(12), dp(7)); background = rounded(Color.argb(215, 5, 12, 28)); setSingleLine() }
        root.addView(infoView, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(10), dp(12), 0) })

        // ── KAMERA drawer (3 simple tabs) ──
        controlsPanel = ScrollView(this).apply { background = rounded(Color.argb(244, 8, 15, 30), STROKE); visibility = View.GONE }
        val ctl = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(12)) }
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("VIDEO", "CAHAYA", "FOKUS").forEachIndexed { i, name ->
            val b = Button(this).apply { text = name; textSize = 12f; setTextColor(WHITE); setTypeface(Typeface.DEFAULT, Typeface.BOLD); setOnClickListener { showTab(i) } }
            tabButtons.add(b); tabs.addView(b, LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        ctl.addView(tabs)

        // VIDEO: frame rate + resolution
        val videoP = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        videoP.addView(text("FRAME RATE", 11f, CYAN, true).apply { setPadding(dp(4), dp(14), 0, dp(4)) })
        chipGroup(videoP, fpsList.map { "$it FPS" }, fpsChips, 4, { true }) { i ->
            fpsIdx = i
            if (fpsList[i] > maxFps) toast("Kamera HP ini melaporkan maks $maxFps FPS di mode biasa. ${fpsList[i]} FPS tetap dicoba, hasil bisa turun.")
            refreshChips(); applyVideoSettings()
        }
        videoP.addView(text("Kamera HP melaporkan maks $maxFps FPS (mode biasa). Semua pilihan tetap bisa dicoba.", 10f, MUTED).apply { setPadding(dp(4), dp(2), 0, 0) })
        videoP.addView(text("RESOLUSI", 11f, CYAN, true).apply { setPadding(dp(4), dp(14), 0, dp(4)) })
        chipGroup(videoP, resNames, resChips, 4, { true }) { i -> resIdx = i; refreshChips(); applyVideoSettings() }
        videoP.addView(text("STABILISASI (anti goyang)", 11f, CYAN, true).apply { setPadding(dp(4), dp(14), 0, dp(4)) })
        chipGroup(videoP, stabLabels, stabChips, 3, { true }) { i ->
            stabIdx = i
            if (i > 0 && !hasEis && !hasPreviewStab && !hasOis) toast("HP ini tidak melaporkan stabilisasi hardware. Efeknya mungkin tidak terasa.")
            refreshChips(); saveConfig(); applyVideoSettings()
        }
        stabCaption = text("", 10f, MUTED).apply { setPadding(dp(4), dp(2), 0, 0) }
        videoP.addView(stabCaption)
        videoP.addView(text("Langsung diterapkan. Saat LIVE, stream restart sebentar.", 10f, MUTED).apply { setPadding(dp(4), dp(10), 0, 0) })
        ctl.addView(videoP)

        // CAHAYA: white balance + exposure
        val lightP = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lightP.addView(text("WHITE BALANCE  (pilih sesuai situasi)", 11f, CYAN, true).apply { setPadding(dp(4), dp(14), 0, dp(4)) })
        chipGroup(lightP, wbLabels, wbChips, 3, { awbSupported.contains(wbModes[it]) }) { i -> wbIdx = i; refreshChips(); applyCameraControls(); saveConfig() }
        wbCaption = text("", 10f, MUTED).apply { setPadding(dp(4), dp(2), 0, dp(8)) }
        lightP.addView(wbCaption)

        val manualRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = rounded(PANEL_2, STROKE); setPadding(dp(12), dp(8), dp(12), dp(8)) }
        manualRow.addView(text("EXPOSURE MANUAL", 12f, WHITE, true), LinearLayout.LayoutParams(0, WRAP, 1f))
        swManual = SwitchCompat(this).apply { isChecked = false; setOnCheckedChangeListener { _, v -> manualCamera = v; applyCameraControls(); refreshManualUi() } }
        manualRow.addView(swManual); lightP.addView(manualRow)

        exposureValue = text("0 EV", 11f, CYAN, true)
        lightP.addView(sliderCard("Terang / Gelap (EV)", exposureValue, 24, 12 + evIdx) { p -> evIdx = p - 12; exposureValue.text = "${if (evIdx >= 0) "+" else ""}$evIdx EV"; if (!manualCamera) try { camSource()?.setExposure(evIdx) } catch (_: Exception) {} },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        isoValue = text("ISO 400", 11f, CYAN, true)
        lightP.addView(sliderCard("ISO", isoValue, 15, 6) { p -> manualIso = listOf(100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200).getOrElse(p) { 400 }; isoValue.text = "ISO $manualIso"; applyCameraControls() },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
        shutterValue = text("1/100", 11f, CYAN, true)
        lightP.addView(sliderCard("Shutter", shutterValue, 10, 6) { p -> val ns = listOf(1_000_000_000L, 500_000_000L, 250_000_000L, 125_000_000L, 66_666_666L, 33_333_333L, 10_000_000L, 5_000_000L, 2_500_000L, 1_000_000L, 500_000L)[p]; manualShutterNs = ns; shutterValue.text = shutterText(ns); applyCameraControls() },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
        lightP.addView(text("ISO & Shutter aktif jika EXPOSURE MANUAL dinyalakan.", 10f, MUTED).apply { setPadding(dp(4), dp(6), 0, 0) })
        ctl.addView(lightP)

        // FOKUS
        val focusP = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        focusP.addView(toggleRow("AUTO FOCUS", true) { v -> focusAuto = v; applyCameraControls(); refreshManualUi() }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) })
        focusValue = text("AUTO", 11f, CYAN, true)
        focusP.addView(sliderCard("Jarak Fokus (manual)", focusValue, 100, 0) { p ->
            if (focusAuto) { toast("Matikan AUTO FOCUS dulu"); return@sliderCard }
            manualFocus = p / 100f * minFocusDiopter; focusValue.text = if (p == 0) "∞" else String.format(Locale.US, "%d%%", p); applyCameraControls()
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        ctl.addView(focusP)

        tabPanels.addAll(listOf(videoP, lightP, focusP))
        controlsPanel.addView(ctl)
        root.addView(controlsPanel, FrameLayout.LayoutParams(dp(340), MATCH, Gravity.END).apply { setMargins(0, dp(54), dp(10), dp(84)) })
        showTab(0); refreshManualUi()

        // ── Bottom bar: START/STOP · zoom · KAMERA · FLIP · SENTER · SETTING ──
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = rounded(Color.argb(238, 7, 15, 30), STROKE); setPadding(dp(10), dp(8), dp(10), dp(8)) }
        mainBtn = Button(this).apply { text = "▶  START"; setTextColor(WHITE); textSize = 13f; setTypeface(Typeface.DEFAULT, Typeface.BOLD); setOnClickListener { if (wantStreaming || stream.isStreaming) clickStop() else clickStart(); updateMainButton() } }
        bottom.addView(mainBtn, LinearLayout.LayoutParams(dp(130), dp(48)))
        updateMainButton()
        val zoomBox = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        zoomBox.addView(text("ZOOM", 10f, CYAN, true))
        zoomSeek = SeekBar(this).apply { max = 40; progress = 0; setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) { if (f) { zoom(1f + p / 10f); zoomLabel.text = String.format(Locale.US, "%.1f×", 1f + p / 10f) } }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        }) }
        zoomBox.addView(zoomSeek, LinearLayout.LayoutParams(0, WRAP, 1f))
        zoomLabel = text("1.0×", 11f, WHITE, true); zoomBox.addView(zoomLabel, LinearLayout.LayoutParams(dp(40), WRAP))
        bottom.addView(zoomBox, LinearLayout.LayoutParams(0, WRAP, 1f).apply { setMargins(dp(12), 0, dp(8), 0) })
        fun small(label: String, action: () -> Unit) { val b = Button(this); b.text = label; b.setTextColor(WHITE); b.textSize = 11f; b.setTypeface(Typeface.DEFAULT, Typeface.BOLD); b.background = rounded(Color.parseColor("#243653"), STROKE); b.setOnClickListener { action() }; bottom.addView(b, LinearLayout.LayoutParams(dp(78), dp(48)).apply { leftMargin = dp(6) }) }
        small("KAMERA") { showControls(controlsPanel.visibility != View.VISIBLE) }
        small("FLIP") { flip() }
        small("SENTER") { torch() }
        small("SETTING") { showSettings(settingsPanel.visibility != View.VISIBLE) }
        root.addView(bottom, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply { setMargins(dp(10), 0, dp(10), dp(10)) })

        // ── SETTING drawer ──
        settingsPanel = ScrollView(this).apply { background = rounded(Color.argb(248, 8, 16, 31), STROKE); visibility = View.GONE }
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(16)) }
        form.addView(text("KONEKSI vMix", 14f, CYAN, true))
        settingsInfo = text("", 10f, MUTED); form.addView(settingsInfo)
        etName = field(form, "Nama Kamera", "TST CAM 01", InputType.TYPE_CLASS_TEXT); etIp = field(form, "IP PC vMix", "192.168.1.10", InputType.TYPE_CLASS_TEXT); etPort = field(form, "SRT Port", "9001", InputType.TYPE_CLASS_NUMBER)
        form.addView(text("TALLY", 14f, CYAN, true).apply { setPadding(0, dp(20), 0, 0) })
        form.addView(text("vMix: aktifkan TCP API (port 8099).  ATEM Mini: port 9910.  RGBlink mini-pro: port 1000.", 10f, MUTED))
        spTallySrc = spinner(form, "Sumber Tally", listOf("vMix (TCP API)", "ATEM Mini (langsung, tanpa PC)", "RGBlink mini-pro (langsung, tanpa PC)"))
        etTallyIp = field(form, "IP ATEM / mini-pro (vMix memakai IP PC vMix)", "mis. 192.168.1.240", InputType.TYPE_CLASS_TEXT)
        etInput = field(form, "Nomor input kamera ini (HDMI 1 = 1)", "1", InputType.TYPE_CLASS_NUMBER); etApiPort = field(form, "Port Tally (vMix 8099 / ATEM 9910 / RGBlink 1000)", "8099", InputType.TYPE_CLASS_NUMBER)
        spTallySrc.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val cur = etApiPort.text.toString().trim()
                if (cur.isEmpty() || cur == "8099" || cur == "9910" || cur == "1000") etApiPort.setText(tallyDefaultPort(pos).toString())
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        swTally = toggle(form, "Aktifkan Tally")
        swTallyVib = toggle(form, "Getar saat Preview / LIVE"); swTallyBeep = toggle(form, "Bunyi beep saat Preview / LIVE")
        form.addView(text("STREAM", 14f, CYAN, true).apply { setPadding(0, dp(20), 0, 0) })
        spMode = spinner(form, "Latency / Kualitas", modeNames)
        swAuto = toggle(form, "Auto reconnect"); swAutoStart = toggle(form, "Auto start")
        val save = Button(this).apply {
            text = "SIMPAN & TERAPKAN"; setTextColor(WHITE); background = rounded(BLUE)
            setOnClickListener {
                saveConfig(); restartTally(); refreshChips()
                if (videoKey() != appliedKey) applyVideoSettings() else startPreviewIfPossible()
                showSettings(false)
            }
        }
        val tallyOnly = Button(this).apply {
            text = "MODE TALLY ONLY (tanpa kamera)"; setTextColor(WHITE); background = rounded(PANEL_2, STROKE)
            setOnClickListener { saveConfig(); startActivity(Intent(this@MainActivity, TallyActivity::class.java)) }
        }
        form.addView(save, LinearLayout.LayoutParams(MATCH, dp(48)).apply { topMargin = dp(18) })
        form.addView(tallyOnly, LinearLayout.LayoutParams(MATCH, dp(44)).apply { topMargin = dp(8) })
        settingsPanel.addView(form)
        root.addView(settingsPanel, FrameLayout.LayoutParams(dp(340), MATCH, Gravity.END).apply { setMargins(0, dp(54), dp(10), dp(84)) })

        // ── Tally badge + screen border (top of everything, never intercepts touches) ──
        tallyBadge = text("", 13f, WHITE, true).apply { setPadding(dp(14), dp(7), dp(14), dp(7)); visibility = View.GONE; letterSpacing = 0.05f }
        root.addView(tallyBadge, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).apply { setMargins(dp(12), dp(52), 0, 0) })
        tallyBorder = View(this).apply { visibility = View.GONE; isClickable = false; isFocusable = false }
        root.addView(tallyBorder, FrameLayout.LayoutParams(MATCH, MATCH))
        return root
    }

    private fun showSettings(show: Boolean) { settingsPanel.visibility = if (show) View.VISIBLE else View.GONE; if (show) controlsPanel.visibility = View.GONE }
    private fun showControls(show: Boolean) { controlsPanel.visibility = if (show) View.VISIBLE else View.GONE; if (show) settingsPanel.visibility = View.GONE }

    private fun showTab(i: Int) {
        tabPanels.forEachIndexed { k, v -> v.visibility = if (k == i) View.VISIBLE else View.GONE }
        tabButtons.forEachIndexed { k, b -> b.background = rounded(if (k == i) BLUE else PANEL_2, if (k == i) CYAN else STROKE) }
    }

    private fun chipGroup(parent: LinearLayout, labels: List<String>, buttons: MutableList<Button>, perRow: Int, enabled: (Int) -> Boolean, onPick: (Int) -> Unit) {
        buttons.clear()
        labels.chunked(perRow).forEachIndexed { r, row ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.forEachIndexed { j, label ->
                val i = r * perRow + j
                val b = Button(this).apply {
                    text = label; textSize = 11f; setTextColor(WHITE); setTypeface(Typeface.DEFAULT, Typeface.BOLD); isAllCaps = false
                    alpha = if (enabled(i)) 1f else .35f
                    setOnClickListener { if (!enabled(i)) toast("Tidak didukung kamera HP ini") else onPick(i) }
                }
                buttons.add(b)
                line.addView(b, LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            }
            parent.addView(line)
        }
    }

    private fun markChips(buttons: List<Button>, selected: Int) {
        buttons.forEachIndexed { i, b -> b.background = rounded(if (i == selected) BLUE else PANEL_2, if (i == selected) CYAN else STROKE) }
    }

    private fun refreshChips() {
        markChips(fpsChips, fpsIdx); markChips(resChips, resIdx); markChips(wbChips, wbIdx); markChips(stabChips, stabIdx)
        if (::stabCaption.isInitialized) stabCaption.text = when (stabIdx) {
            0 -> "Stabilisasi mati: gambar paling lebar, tanpa potongan."
            1 -> "OIS + EIS${if (hasOis) "" else " (OIS tidak ada)"}: goyang berkurang, gambar terpotong ±5-10%."
            else -> (if (hasPreviewStab) "Stabilisasi preview HP (Android 13+) + OIS" else "OIS + EIS (mode preview tidak ada di HP ini)") + ": paling stabil, gambar terpotong ±10-20%. Tripod atau gimbal tetap paling bagus."
        }
        if (::wbCaption.isInitialized) wbCaption.text = wbNames[wbIdx.coerceIn(0, wbNames.lastIndex)]
    }

    private fun toggleRow(label: String, checked: Boolean, action: (Boolean) -> Unit): LinearLayout = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; background = rounded(PANEL, STROKE); setPadding(dp(12), dp(4), dp(12), dp(4)); addView(text(label, 12f, WHITE, true), LinearLayout.LayoutParams(0, WRAP, 1f)); val sw = SwitchCompat(this@MainActivity).apply { isChecked = checked; setOnCheckedChangeListener { _, v -> action(v) } }; addView(sw)
    }

    private fun refreshManualUi() {
        val m = manualCamera
        isoValue.alpha = if (m) 1f else .4f; shutterValue.alpha = if (m) 1f else .4f
        focusValue.alpha = if (focusAuto) .4f else 1f
        focusValue.text = if (focusAuto) "AUTO" else if (manualFocus <= 0f) "∞" else String.format(Locale.US, "%d%%", Math.round(manualFocus / minFocusDiopter * 100))
    }
    private fun resetCameraControlsUi() { manualFocus = 0f; refreshManualUi() }
    private fun shutterText(ns: Long): String { val denom = (1_000_000_000L / ns.toDouble()).let { if (it >= 1) Math.round(it).toInt() else 0 }; return if (denom > 0) "1/$denom" else "${ns / 1_000_000}ms" }

    private fun field(parent: LinearLayout, title: String, hint: String, type: Int): EditText { parent.addView(text(title, 10f, CYAN, true).apply { setPadding(0, dp(12), 0, dp(4)) }); return EditText(this).apply { this.hint = hint; setHintTextColor(MUTED); setTextColor(WHITE); inputType = type; setSingleLine(); background = rounded(PANEL_2, STROKE); setPadding(dp(12), 0, dp(12), 0); parent.addView(this, LinearLayout.LayoutParams(MATCH, dp(44)).apply { bottomMargin = dp(3) }) } }
    private fun spinner(parent: LinearLayout, title: String, items: List<String>): Spinner { parent.addView(text(title, 10f, CYAN, true).apply { setPadding(0, dp(10), 0, dp(4)) }); return Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items); background = rounded(PANEL_2, STROKE); parent.addView(this, LinearLayout.LayoutParams(MATCH, dp(44)).apply { bottomMargin = dp(3) }) } }
    private fun toggle(parent: LinearLayout, title: String): SwitchCompat = SwitchCompat(this).apply { text = title; setTextColor(WHITE); parent.addView(this, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) }) }

    private val ticker = object : Runnable { override fun run() { if (::infoView.isInitialized) updateInfo(); ui.postDelayed(this, 1500) } }
}
