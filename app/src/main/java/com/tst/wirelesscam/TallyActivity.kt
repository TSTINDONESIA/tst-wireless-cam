package com.tst.wirelesscam

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tally Only: layar penuh merah (LIVE) / hijau (PREVIEW) dari vMix TCP API.
 * Tanpa kamera & tanpa kirim video; cocok untuk HP kedua di kamera pro (HDMI).
 *
 * Fitur: getar + bunyi, border berdenyut saat LIVE, timer on-air, nama kamera besar,
 * transisi warna halus, senter berkedip, standby meredup, indikator baterai/koneksi,
 * dan kunci pengaturan (tahan ⚙).
 */
class TallyActivity : AppCompatActivity() {

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private val BG = Color.parseColor("#040914")
        private val PANEL_2 = Color.parseColor("#16243F")
        private val CYAN = Color.parseColor("#18D8FF")
        private val MUTED = Color.parseColor("#91A2BD")
        private val AMBER = Color.parseColor("#FFB547")
        private val STROKE = Color.parseColor("#263858")
        private val RED = Color.parseColor("#FF1F3D")
        private val GREEN = Color.parseColor("#1FE06B")
        private const val T_NOCONFIG = 0
        private const val T_OFFLINE = 1
        private const val T_IDLE = 2
        private const val T_PREVIEW = 3
        private const val T_PROGRAM = 4
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var root: FrameLayout
    private lateinit var nameView: TextView
    private lateinit var statusLine: TextView
    private lateinit var big: TextView
    private lateinit var timerView: TextView
    private lateinit var sub: TextView
    private lateinit var border: View
    private lateinit var panel: ScrollView
    private lateinit var etName: EditText
    private lateinit var etIp: EditText
    private lateinit var etPort: EditText
    private lateinit var etInput: EditText
    private lateinit var spSrc: Spinner
    @Volatile private var atemInfo = ""
    private lateinit var swDirect: SwitchCompat
    private lateinit var swVibrate: SwitchCompat
    private lateinit var swBeep: SwitchCompat
    private lateinit var swFlash: SwitchCompat

    private val ui = Handler(Looper.getMainLooper())
    private val gen = AtomicInteger(0)
    @Volatile private var sock: Socket? = null
    @Volatile private var thread: Thread? = null

    private var curState = -1
    private var curBg = BG
    private var bgAnim: ValueAnimator? = null
    private var pulse: ObjectAnimator? = null
    private var liveSince = 0L
    private var torchOn = false
    private var torchId: String? = null
    private var tone: ToneGenerator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        prefs = getSharedPreferences("tst_cam", MODE_PRIVATE)
        setContentView(buildUi())
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (panel.visibility == View.VISIBLE) panel.visibility = View.GONE
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })
        start()
        ui.post(ticker)
    }

    override fun onResume() { super.onResume(); ChatLink.attach(this) }

    override fun onPause() { super.onPause(); ChatLink.detach() }

    override fun onDestroy() {
        stop()
        ui.removeCallbacksAndMessages(null)
        pulse?.cancel(); bgAnim?.cancel()
        setTorch(false)
        try { tone?.release() } catch (_: Exception) {}
        super.onDestroy()
    }

    // ───────────────────────── UI ─────────────────────────
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun rounded(color: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(12).toFloat(); if (stroke > 0) setStroke(dp(1), stroke)
    }
    private fun label(v: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = v; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun field(parent: LinearLayout, title: String, value: String, type: Int): EditText {
        parent.addView(label(title, 10f, CYAN, true).apply { setPadding(0, dp(10), 0, dp(4)) })
        return EditText(this).apply {
            setText(value); setTextColor(Color.WHITE); inputType = type; setSingleLine()
            background = rounded(PANEL_2, STROKE); setPadding(dp(12), 0, dp(12), 0)
            parent.addView(this, LinearLayout.LayoutParams(MATCH, dp(44)))
        }
    }
    private fun switchRow(parent: LinearLayout, title: String, checked: Boolean): SwitchCompat =
        SwitchCompat(this).apply {
            text = title; setTextColor(Color.WHITE); isChecked = checked
            parent.addView(this, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }

    private fun buildUi(): View {
        root = FrameLayout(this).apply { setBackgroundColor(BG) }

        // Center: big word + on-air timer + info
        val center = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        big = label("", 72f, Color.WHITE, true).apply { gravity = Gravity.CENTER; letterSpacing = 0.05f }
        timerView = label("00:00", 40f, Color.WHITE, true).apply { gravity = Gravity.CENTER; typeface = Typeface.MONOSPACE; visibility = View.GONE }
        sub = label("", 13f, MUTED, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) }
        center.addView(big, LinearLayout.LayoutParams(MATCH, WRAP))
        center.addView(timerView, LinearLayout.LayoutParams(MATCH, WRAP))
        center.addView(sub, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(center, FrameLayout.LayoutParams(MATCH, MATCH))

        // Top-left: big camera name + small status line
        val tl = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        nameView = label("CAM 1", 30f, Color.WHITE, true)
        statusLine = label("", 11f, MUTED, true).apply { typeface = Typeface.MONOSPACE }
        tl.addView(nameView); tl.addView(statusLine)
        root.addView(tl, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).apply { setMargins(dp(24), dp(22), 0, 0) })

        // Pulsing border for LIVE
        border = View(this).apply {
            visibility = View.GONE; isClickable = false; isFocusable = false
            background = GradientDrawable().apply { setColor(Color.TRANSPARENT); setStroke(dp(10), Color.WHITE) }
        }
        pulse = ObjectAnimator.ofFloat(border, "alpha", 1f, 0.15f).apply {
            duration = 700; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.REVERSE; interpolator = LinearInterpolator()
        }
        root.addView(border, FrameLayout.LayoutParams(MATCH, MATCH))

        // Settings lock: hold the gear to open
        val gear = label("⚙", 22f, Color.WHITE, true).apply {
            alpha = 0.45f; setPadding(dp(14), dp(8), dp(14), dp(8)); background = rounded(Color.argb(90, 0, 0, 0))
            setOnClickListener { Toast.makeText(this@TallyActivity, "Tahan ⚙ untuk membuka pengaturan", Toast.LENGTH_SHORT).show() }
            setOnLongClickListener { panel.visibility = if (panel.visibility == View.VISIBLE) View.GONE else View.VISIBLE; true }
        }
        root.addView(gear, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(22), dp(16), 0) })

        // Settings panel
        panel = ScrollView(this).apply { background = rounded(Color.argb(250, 8, 16, 31), STROKE); visibility = View.GONE }
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)) }
        form.addView(label("TALLY ONLY", 15f, CYAN, true))
        form.addView(label("Terhubung ke vMix atau ATEM Mini lewat Wi-Fi/LAN yang sama", 10f, MUTED))
        etName = field(form, "Nama Kamera (tampil besar)", prefs.getString("tally_name", "") ?: "", InputType.TYPE_CLASS_TEXT)
        form.addView(label("Sumber Tally", 10f, CYAN, true).apply { setPadding(0, dp(10), 0, dp(4)) })
        spSrc = Spinner(this).apply {
            adapter = ArrayAdapter(this@TallyActivity, android.R.layout.simple_spinner_dropdown_item, listOf("vMix (TCP API)", "ATEM Mini (langsung, tanpa PC)", "RGBlink mini-pro (langsung, tanpa PC)"))
            background = rounded(PANEL_2, STROKE)
            setSelection(prefs.getInt("tally_src", 0).coerceIn(0, 2))
            form.addView(this, LinearLayout.LayoutParams(MATCH, dp(44)))
        }
        etIp = field(form, "IP ATEM / mini-pro / PC vMix", tallyHost(), InputType.TYPE_CLASS_TEXT)
        etPort = field(form, "Port Tally (vMix 8099 / ATEM 9910 / RGBlink 1000)", prefs.getString("apiport", "8099") ?: "8099", InputType.TYPE_CLASS_NUMBER)
        spSrc.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                etIp.setText(tallyHost(pos))
                val cur = etPort.text.toString().trim()
                if (cur.isEmpty() || cur == "8099" || cur == "9910" || cur == "1000") etPort.setText(defaultPort(pos).toString())
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        etInput = field(form, "Nomor Input kamera (HDMI 1 = 1)", prefs.getString("input", "1") ?: "1", InputType.TYPE_CLASS_NUMBER)
        swVibrate = switchRow(form, "Getar saat Preview / LIVE", prefs.getBoolean("t_vib", true))
        swBeep = switchRow(form, "Bunyi beep saat Preview / LIVE", prefs.getBoolean("t_beep", false))
        swFlash = switchRow(form, "Senter berkedip saat LIVE", prefs.getBoolean("t_flash", false))
        swDirect = switchRow(form, "Langsung buka mode Tally saat aplikasi dibuka", prefs.getBoolean("tally_only", false))
        val save = Button(this).apply {
            text = "SIMPAN & SAMBUNGKAN"; setTextColor(Color.WHITE); background = rounded(Color.parseColor("#1688FF"))
            setOnClickListener { save(); panel.visibility = View.GONE }
        }
        form.addView(save, LinearLayout.LayoutParams(MATCH, dp(48)).apply { topMargin = dp(14) })
        val close = Button(this).apply {
            text = "TUTUP"; setTextColor(Color.WHITE); background = rounded(Color.parseColor("#243653"), STROKE)
            setOnClickListener { panel.visibility = View.GONE }
        }
        form.addView(close, LinearLayout.LayoutParams(MATCH, dp(44)).apply { topMargin = dp(8) })
        val exit = Button(this).apply {
            text = "KELUAR KE MODE KAMERA"; setTextColor(Color.WHITE); background = rounded(Color.parseColor("#243653"), STROKE)
            setOnClickListener {
                prefs.edit().putBoolean("tally_only", false).apply()
                startActivity(Intent(this@TallyActivity, MainActivity::class.java)); finish()
            }
        }
        form.addView(exit, LinearLayout.LayoutParams(MATCH, dp(44)).apply { topMargin = dp(8) })
        panel.addView(form)
        root.addView(panel, FrameLayout.LayoutParams(dp(340), MATCH, Gravity.END).apply { setMargins(0, dp(22), dp(76), dp(16)) })
        return root
    }

    // IP vMix dan IP ATEM disimpan terpisah supaya tidak saling menimpa.
    private fun pref(key: String) = prefs.getString(key, "")?.trim().orEmpty()
    private fun tallyHost(src: Int = prefs.getInt("tally_src", 0)): String =
        if (src != 0) pref("tally_ip").ifEmpty { pref("ip") }
        else pref("tally_vmix_ip").ifEmpty { pref("ip") }.ifEmpty { pref("tally_ip") }

    private fun defaultPort(src: Int) = when (src) { 1 -> 9910; 2 -> RgbLinkTally.PORT; else -> 8099 }

    private fun baseSub(input: Int, host: String, port: Int) = "INPUT $input  •  $host:$port"

    private fun save() {
        prefs.edit().putString("tally_name", etName.text.toString().trim()).putString(if (spSrc.selectedItemPosition != 0) "tally_ip" else "tally_vmix_ip", etIp.text.toString().trim())
            .putString("apiport", etPort.text.toString().trim()).putString("input", etInput.text.toString().trim())
            .putInt("tally_src", spSrc.selectedItemPosition)
            .putBoolean("t_vib", swVibrate.isChecked).putBoolean("t_beep", swBeep.isChecked).putBoolean("t_flash", swFlash.isChecked)
            .putBoolean("tally_only", swDirect.isChecked).apply()
        curState = -1
        start()
    }

    // ───────────────────────── Connection ─────────────────────────
    private fun start() {
        stop()
        val host = tallyHost()
        val src = prefs.getInt("tally_src", 0)
        val typed = pref("apiport").toIntOrNull()
        val port = if (typed == null || typed in listOf(8099, 9910, RgbLinkTally.PORT)) defaultPort(src) else typed
        val input = prefs.getString("input", "1")?.trim()?.toIntOrNull() ?: 0
        val name = prefs.getString("tally_name", "")?.trim().orEmpty()
        nameView.text = name.ifEmpty { if (input > 0) "CAM $input" else "CAM" }
        if (host.isEmpty() || input < 1) { apply(T_NOCONFIG); panel.visibility = View.VISIBLE; return }
        sub.text = baseSub(input, host, port)
        apply(T_OFFLINE)
        val g = gen.get()
        atemInfo = ""
        thread = Thread {
            when (src) {
                1 -> atemLoop(g, host, port, input)
                2 -> rgbLoop(g, host, port, input)
                else -> loop(g, host, port, input)
            }
        }.apply { isDaemon = true; start() }
    }

    private fun stop() {
        gen.incrementAndGet()
        try { sock?.close() } catch (_: Exception) {}
        sock = null
        thread?.interrupt(); thread = null
    }

    private fun post(g: Int, state: Int) {
        if (g != gen.get()) return
        runOnUiThread { if (g == gen.get()) apply(state) }
    }

    // ATEM Mini langsung (UDP 9910). Input HDMI N = sumber N.
    private fun atemLoop(g: Int, host: String, port: Int, input: Int) {
        AtemTally.run(host, port, { g == gen.get() },
            { pgm, pvw ->
                atemInfo = "PGM $pgm • PVW $pvw"
                post(g, when (input) { pgm -> T_PROGRAM; pvw -> T_PREVIEW; else -> T_IDLE })
            },
            { atemInfo = ""; post(g, T_OFFLINE) },
            { msg ->
                if (g == gen.get()) runOnUiThread {
                    if (g == gen.get() && curState == T_OFFLINE)
                        sub.text = baseSub(input, host, port) + (if (msg.isEmpty()) "" else "\n$msg")
                }
            },
            { s -> AtemTally.bindToWifi(this@TallyActivity, s) })
    }

    // RGBlink mini-pro langsung (UDP 1000). Input HDMI N = nomor N.
    private fun rgbLoop(g: Int, host: String, port: Int, input: Int) {
        RgbLinkTally.run(host, port, { g == gen.get() },
            { pgm, pvw ->
                atemInfo = "PGM $pgm • PVW $pvw"
                post(g, when (input) { pgm -> T_PROGRAM; pvw -> T_PREVIEW; else -> T_IDLE })
            },
            { atemInfo = ""; post(g, T_OFFLINE) },
            { msg ->
                if (g == gen.get()) runOnUiThread {
                    if (g == gen.get() && curState == T_OFFLINE)
                        sub.text = baseSub(input, host, port) + (if (msg.isEmpty()) "" else "\n$msg")
                }
            },
            { s -> AtemTally.bindToWifi(this@TallyActivity, s) })
    }

    private fun loop(g: Int, host: String, port: Int, input: Int) {
        var useWifi = true
        while (g == gen.get()) {
            var s: Socket? = null
            try {
                s = Socket()
                if (useWifi) AtemTally.bindToWifi(this, s)
                s.keepAlive = true; s.tcpNoDelay = true
                s.connect(InetSocketAddress(host, port), 3000)
                sock = s
                s.getOutputStream().apply { write("SUBSCRIBE TALLY\r\n".toByteArray(Charsets.US_ASCII)); flush() }
                val r = s.getInputStream().bufferedReader(Charsets.US_ASCII)
                var gotTally = false
                runOnUiThread { if (g == gen.get()) sub.text = baseSub(input, host, port) }
                while (g == gen.get()) {
                    val line = r.readLine() ?: break
                    when {
                        line.startsWith("TALLY OK ") -> {
                            val d = line.removePrefix("TALLY OK ").trim()
                            gotTally = true
                            post(g, when (d.getOrNull(input - 1)) { '1' -> T_PROGRAM; '2' -> T_PREVIEW; else -> T_IDLE })
                        }
                        line.startsWith("SUBSCRIBE OK") && !gotTally -> post(g, T_IDLE)
                    }
                }
            } catch (_: InterruptedException) { return } catch (_: Exception) {
                runOnUiThread {
                    if (g == gen.get()) sub.text = baseSub(input, host, port) + "\nCek: TCP API vMix aktif, firewall port $port, Wi-Fi sama"
                }
            } finally { try { s?.close() } catch (_: Exception) {} }
            if (g != gen.get()) return
            post(g, T_OFFLINE)
            useWifi = !useWifi
            try { Thread.sleep(2000) } catch (_: InterruptedException) { return }
        }
    }

    // ───────────────────────── State rendering ─────────────────────────
    private fun apply(state: Int) {
        if (state == curState) return
        val prev = curState
        curState = state

        val bg: Int; val fg: Int; val word: String
        when (state) {
            T_PROGRAM -> { bg = RED; fg = Color.WHITE; word = "LIVE" }
            T_PREVIEW -> { bg = GREEN; fg = Color.BLACK; word = "PREVIEW" }
            T_IDLE -> { bg = BG; fg = MUTED; word = "STANDBY" }
            T_OFFLINE -> { bg = BG; fg = AMBER; word = "OFFLINE" }
            else -> { bg = BG; fg = AMBER; word = "ISI PENGATURAN"; sub.text = "Tahan ⚙ lalu isi IP vMix & nomor input" }
        }

        // smooth colour fade
        bgAnim?.cancel()
        bgAnim = ValueAnimator.ofArgb(curBg, bg).apply {
            duration = 250
            addUpdateListener { curBg = it.animatedValue as Int; root.setBackgroundColor(curBg) }
            start()
        }
        big.text = word
        for (t in listOf(big, nameView, timerView)) t.setTextColor(fg)
        sub.setTextColor(fg); statusLine.setTextColor(fg)

        // dim screen on standby / offline, full brightness otherwise
        val bright = if (state == T_IDLE || state == T_OFFLINE) 0.15f else 1f
        window.attributes = window.attributes.apply { screenBrightness = bright }

        // LIVE: pulsing border + timer + flashing torch
        if (state == T_PROGRAM) {
            liveSince = SystemClock.elapsedRealtime()
            timerView.text = "00:00"; timerView.visibility = View.VISIBLE
            border.visibility = View.VISIBLE; pulse?.start()
        } else {
            timerView.visibility = View.GONE
            pulse?.cancel(); border.alpha = 1f; border.visibility = View.GONE
        }
        ui.removeCallbacks(flashTick)
        if (state == T_PROGRAM && swFlash.isChecked) ui.post(flashTick) else setTorch(false)

        // haptic + beep on change
        if (prev != -1) {
            if (state == T_PROGRAM) feedback(2)
            else if (state == T_PREVIEW) feedback(1)
            else if (prev == T_PROGRAM) feedback(0)
        }
        updateStatusLine()
    }

    private fun feedback(level: Int) {
        if (swVibrate.isChecked) try {
            @Suppress("DEPRECATION")
            val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (v != null && v.hasVibrator()) {
                val pattern = when (level) { 2 -> longArrayOf(0, 250, 100, 250); 1 -> longArrayOf(0, 120); else -> longArrayOf(0, 40) }
                @Suppress("DEPRECATION")
                if (android.os.Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(pattern, -1)) else v.vibrate(pattern, -1)
            }
        } catch (_: Exception) {}
        if (swBeep.isChecked && level > 0) try {
            if (tone == null) tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
            tone?.startTone(if (level == 2) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP, 200)
        } catch (_: Exception) {}
    }

    private val flashTick = object : Runnable {
        override fun run() {
            if (curState == T_PROGRAM && swFlash.isChecked) { setTorch(!torchOn); ui.postDelayed(this, 600) } else setTorch(false)
        }
    }

    private fun setTorch(on: Boolean) {
        try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            var id = torchId
            if (id == null) {
                id = cm.cameraIdList.firstOrNull {
                    val c = cm.getCameraCharacteristics(it)
                    c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                        c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                }
                torchId = id
            }
            if (id == null) return
            if (on != torchOn) { cm.setTorchMode(id, on); torchOn = on }
        } catch (_: Exception) {}
    }

    private fun updateStatusLine() {
        val bat: Intent? = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bat?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) "${level * 100 / scale}%" else "?"
        val online = curState == T_IDLE || curState == T_PREVIEW || curState == T_PROGRAM
        val src = prefs.getInt("tally_src", 0)
        statusLine.text = "BAT $pct   •   ${when (src) { 1 -> "ATEM"; 2 -> "RGBlink"; else -> "vMix" }} ${if (online) "● ONLINE" else "○ OFFLINE"}" +
            (if (src != 0 && online && atemInfo.isNotEmpty()) "   •   $atemInfo" else "")
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (curState == T_PROGRAM) {
                val sec = (SystemClock.elapsedRealtime() - liveSince) / 1000
                timerView.text = String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60)
            }
            updateStatusLine()
            ui.postDelayed(this, 500)
        }
    }
}
