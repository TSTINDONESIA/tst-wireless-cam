package com.tst.wirelesscam

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * Tally langsung dari RGBlink mini-pro (UDP port 1000, tanpa PC).
 * Format perintah status mengikuti proyek MultiTally (github.com/RedyAu/multitally).
 * Balasan status berupa byte: [0] = Preview, [2] = Program, mulai dari 0 (HDMI 1 = 0).
 */
object RgbLinkTally {
    const val PORT = 1000

    private fun command(seq: Int, cmd: Int, d1: Int, d2: Int): ByteArray {
        val v = intArrayOf(0, seq and 0xFF, cmd, d1, d2, 0, 0)
        val body = v.joinToString("") { it.toString(16).padStart(2, '0').uppercase() }
        val sum = (v.sum() and 0xFF).toString(16).padStart(2, '0').uppercase()
        return "<T$body$sum>".toByteArray(Charsets.US_ASCII)
    }

    /** Loop blocking; berhenti saat alive() false. onTally(program, preview) memakai nomor HDMI 1-4. */
    fun run(
        host: String, port: Int, alive: () -> Boolean,
        onTally: (Int, Int) -> Unit, onLost: () -> Unit,
        onStatus: (String) -> Unit = {}, bind: (DatagramSocket) -> Unit = {}
    ) {
        var attempt = 0
        while (alive()) {
            var sock: DatagramSocket? = null
            attempt++
            try {
                sock = DatagramSocket()
                if (attempt % 2 == 1) bind(sock)
                sock.soTimeout = 500
                val address = InetAddress.getByName(host)
                fun send(b: ByteArray) = sock.send(DatagramPacket(b, b.size, address, port))
                send(command(0, 0x68, 0x66, 0x01))
                var seq = 0
                var lastRx = System.currentTimeMillis()
                val buf = ByteArray(128)
                while (alive()) {
                    seq++
                    send(command(seq, 0xF1, 0x40, 0x01))
                    try {
                        // Lewati balasan teks "<F...>", ambil balasan status berupa byte.
                        for (i in 0 until 4) {
                            val p = DatagramPacket(buf, buf.size)
                            sock.receive(p)
                            if (p.length >= 3 && buf[0] != '<'.code.toByte() &&
                                buf[0].toInt() in 0..3 && buf[2].toInt() in 0..3
                            ) {
                                lastRx = System.currentTimeMillis()
                                onStatus("")
                                onTally(buf[2].toInt() + 1, buf[0].toInt() + 1)
                                break
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                    }
                    if (System.currentTimeMillis() - lastRx > 3000) {
                        onStatus("Status mini-pro tidak terbaca di $host:$port. Cek IP dan Wi-Fi")
                        break
                    }
                    Thread.sleep(300)
                }
            } catch (_: InterruptedException) {
                return
            } catch (e: Exception) {
                onStatus("Error jaringan: ${e.javaClass.simpleName} ${e.message ?: ""}".trim())
            } finally {
                try { sock?.close() } catch (_: Exception) {}
            }
            if (!alive()) return
            onLost()
            try { Thread.sleep(2000) } catch (_: InterruptedException) { return }
        }
    }
}
