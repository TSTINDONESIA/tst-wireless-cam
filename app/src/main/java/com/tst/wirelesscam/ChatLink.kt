package com.tst.wirelesscam

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.core.widget.TextViewCompat
import java.io.BufferedInputStream
import java.net.*
import java.text.SimpleDateFormat
import java.util.*
import kotlin.concurrent.thread

/** Pesan operator <-> kameramen lewat LAN. Operator cukup membuka http://IP-HP:8088 di browser. */
object ChatLink {
    private const val PORT = 8088
    private var server: ServerSocket? = null
    private var overlay: View? = null
    private var button: View? = null
    private var message: TextView? = null
    private var host: Activity? = null
    private var last = ""
    private val log = mutableListOf<String>()

    private fun add(who: String, text: String) = synchronized(log) {
        log.add("${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())}  $who: $text")
        if (log.size > 50) log.removeAt(0)
    }

    fun attach(a: Activity) {
        host = a
        fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isClickable = true
            visibility = View.GONE
        }
        val msg = TextView(a).apply {
            setTextColor(Color.YELLOW); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        }
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(msg, 28, 160, 2, android.util.TypedValue.COMPLEX_UNIT_SP)
        box.addView(msg, LinearLayout.LayoutParams(-1, 0, 1f))
        val row = LinearLayout(a)
        for (reply in listOf("OK", "ULANGI", "TUNGGU", "TUTUP")) {
            row.addView(Button(a).apply {
                text = reply; textSize = 18f
                setOnClickListener { if (reply != "TUTUP") add("KAMERAMEN", reply); box.visibility = View.GONE }
            }, LinearLayout.LayoutParams(0, dp(64), 1f))
        }
        box.addView(row, LinearLayout.LayoutParams(-1, -2))
        // margin agar warna/bingkai tally tetap terlihat di tepi layar
        a.addContentView(box, FrameLayout.LayoutParams(-1, -1).apply { setMargins(dp(18), dp(18), dp(18), dp(18)) })

        val open = Button(a).apply {
            text = "PESAN"; alpha = 0.8f
            setOnClickListener {
                msg.text = (if (last.isEmpty()) "Belum ada pesan" else last) + "\nOperator buka:\nhttp://${ip()}:$PORT"
                box.visibility = View.VISIBLE
            }
        }
        a.addContentView(open, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL))
        box.bringToFront()
        overlay = box; button = open; message = msg
        start()
    }

    fun detach() {
        try { server?.close() } catch (_: Exception) {}
        server = null
        listOfNotNull(overlay, button).forEach { (it.parent as? ViewGroup)?.removeView(it) }
        overlay = null; button = null; message = null; host = null
    }

    private fun show(text: String) {
        val a = host ?: return
        last = text
        message?.text = text
        overlay?.visibility = View.VISIBLE
        @Suppress("DEPRECATION")
        (a.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.let {
            if (android.os.Build.VERSION.SDK_INT >= 26) it.vibrate(VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE))
            else it.vibrate(500)
        }
    }

    private fun ip(): String = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .sortedByDescending { it.name.startsWith("wlan") }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address }?.hostAddress ?: "tidak-ada-wifi"
    } catch (_: Exception) { "tidak-ada-wifi" }

    private fun start() {
        try {
            val s = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT)) }
            server = s
            thread { while (!s.isClosed) try { val c = s.accept(); thread { handle(c) } } catch (_: Exception) {} }
        } catch (_: Exception) {
            Toast.makeText(host, "Port pesan $PORT tidak bisa dibuka", Toast.LENGTH_LONG).show()
        }
    }

    private fun handle(c: Socket) {
        try {
            c.use {
                c.soTimeout = 3000
                val input = BufferedInputStream(c.getInputStream())
                fun line(): String {
                    val sb = StringBuilder()
                    while (sb.length < 4096) { val b = input.read(); if (b < 0 || b == '\n'.code) break; sb.append(b.toChar()) }
                    return sb.toString().trim()
                }
                val request = line()
                var length = 0
                var trusted = false
                var headers = 0
                while (headers++ < 60) {
                    val h = line()
                    if (h.isEmpty()) break
                    if (h.startsWith("content-length:", true)) length = h.substringAfter(':').trim().toIntOrNull() ?: 0
                    if (h.startsWith("x-tst:", true)) trusted = true
                }
                var type = "text/plain"
                val body = when {
                    request.startsWith("POST /send") && trusted && length in 1..600 -> {
                        val bytes = ByteArray(length)
                        var n = 0
                        while (n < length) { val r = input.read(bytes, n, length - n); if (r < 0) break; n += r }
                        val text = String(bytes, 0, n, Charsets.UTF_8).trim()
                        val a = host
                        if (text.isNotEmpty() && a != null) { add("OPERATOR", text); a.runOnUiThread { show(text) } }
                        "ok"
                    }
                    request.startsWith("GET /log") -> synchronized(log) { log.asReversed().joinToString("\n") }
                    else -> { type = "text/html"; PAGE }
                }.toByteArray(Charsets.UTF_8)
                c.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    write(body); flush()
                }
            }
        } catch (_: Exception) {}
    }

    private const val PAGE = """<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Pesan ke Kameramen</title>
<style>body{font:18px sans-serif;background:#040914;color:#fff;max-width:600px;margin:auto;padding:16px}
input,button{font-size:22px;padding:14px;margin:4px 0;border-radius:8px;border:0}input{width:100%;box-sizing:border-box}
pre{white-space:pre-wrap;font-size:18px}</style>
<h2>Pesan ke Kameramen</h2>
<input id="t" maxlength="120" placeholder="Ketik pesan lalu Enter"><button onclick="send(t.value)">KIRIM</button><div id="q"></div>
<p id="s"></p><pre id="l"></pre>
<script>
for(const m of ["ZOOM IN","ZOOM OUT","GESER KIRI","GESER KANAN","NAIK","TURUN","FOKUS!","TAHAN","SIAP LIVE"]){
const b=document.createElement("button");b.textContent=m;b.onclick=()=>send(m);q.append(b," ")}
async function send(m){if(!m.trim())return;try{await fetch("/send",{method:"POST",headers:{"X-Tst":"1"},body:m});t.value="";poll()}catch(e){s.textContent="Gagal terkirim. Cek Wi-Fi dan aplikasi di HP."}}
async function poll(){try{l.textContent=await(await fetch("/log")).text();s.textContent="Tersambung"}catch(e){s.textContent="HP kameramen tidak tersambung"}}
t.onkeydown=e=>{if(e.key=="Enter")send(t.value)};setInterval(poll,1500);poll()
</script>"""
}
