package com.tst.wirelesscam

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.PortUnreachableException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Tally langsung dari ATEM Mini (protokol UDP port 9910, tanpa PC).
 *
 * Alur: kirim "hello" -> ATEM membalas session id -> ATEM mengirim status awal + setiap perubahan
 * (tiap paket yang minta ACK harus kita balas). Dari perintah status kita hanya memakai:
 *   PrgI = input PROGRAM (ME 1), PrvI = input PREVIEW (ME 1).
 * ID sumber ATEM: HDMI 1 = 1, HDMI 2 = 2, dst.
 */
object AtemTally {
    const val PORT = 9910

    private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun ack(session: Int, id: Int): ByteArray {
        val a = ByteArray(12)
        a[0] = 0x80.toByte(); a[1] = 12
        a[2] = (session shr 8).toByte(); a[3] = session.toByte()
        a[4] = (id shr 8).toByte(); a[5] = id.toByte()
        return a
    }

    private fun resend(session: Int, id: Int): ByteArray {
        val a = ByteArray(12)
        a[0] = 0x40; a[1] = 12
        a[2] = (session shr 8).toByte(); a[3] = session.toByte()
        a[6] = (id shr 8).toByte(); a[7] = id.toByte()
        return a
    }

    private val HELLO = byteArrayOf(
        0x10, 0x14, 0x53, 0xAB.toByte(), 0, 0, 0, 0, 0, 0x3A, 0, 0,
        0x01, 0, 0, 0, 0, 0, 0, 0
    )

    /**
     * Paksa socket UDP lewat jaringan Wi-Fi/Ethernet. Tanpa ini, Android bisa mengirim paket lewat data
     * seluler bila Wi-Fi-nya "tanpa internet" (umum di router lokal untuk ATEM), sehingga IP 192.168.x.x
     * tidak pernah terjangkau dan tally selamanya OFFLINE. Harus dipanggil SEBELUM socket di-connect.
     */
    @Suppress("DEPRECATION")
    fun bindToWifi(ctx: Context, s: DatagramSocket) {
        try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.allNetworks.firstOrNull {
                val c = cm.getNetworkCapabilities(it)
                c != null && (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            }
            net?.bindSocket(s)
        } catch (_: Exception) {}
    }

    /** Sama seperti di atas, untuk socket TCP (vMix). Panggil SEBELUM connect. */
    @Suppress("DEPRECATION")
    fun bindToWifi(ctx: Context, s: java.net.Socket) {
        try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.allNetworks.firstOrNull {
                val c = cm.getNetworkCapabilities(it)
                c != null && (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            }
            net?.bindSocket(s)
        } catch (_: Exception) {}
    }

    /**
     * Loop blocking; berhenti saat alive() false. onTally(program, preview) dipanggil tiap berubah
     * (-1 = belum diketahui). onLost() dipanggil saat tidak tersambung / terputus (lalu mencoba lagi).
     * onStatus(teks) melaporkan tahap/penyebab (teks kosong = semua normal) agar OFFLINE bisa didiagnosis.
     * bind(socket) dipanggil sebelum connect (lihat bindToWifi).
     */
    fun run(
        host: String, port: Int, alive: () -> Boolean,
        onTally: (Int, Int) -> Unit, onLost: () -> Unit,
        onStatus: (String) -> Unit = {}, bind: (DatagramSocket) -> Unit = {}
    ) {
        var attempt = 0
        while (alive()) {
            var sock: DatagramSocket? = null
            attempt++
            // Percobaan ganjil: socket dipaksa lewat Wi-Fi; genap: jalur default Android (untuk membandingkan).
            val useBind = attempt % 2 == 1
            try {
                sock = DatagramSocket()
                if (useBind) bind(sock)
                sock.soTimeout = 1000
                sock.connect(InetAddress.getByName(host), port)
                val mode = (if (useBind) "bind Wi-Fi" else "jalur default") +
                    ", IP HP " + (sock.localAddress?.hostAddress ?: "?")
                onStatus("Mengirim hello ke ATEM … ($mode)")
                var session = -1
                var last = 0
                var pgm = -1
                var pvw = -1
                var gotAny = false
                var reported = false
                var lastRx = System.currentTimeMillis()
                var lastHello = 0L
                val buf = ByteArray(2048)
                while (alive()) {
                    val now = System.currentTimeMillis()
                    if (session < 0 && now - lastHello >= 1000) {
                        sock.send(DatagramPacket(HELLO, HELLO.size)); lastHello = now
                    }
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                    } catch (_: SocketTimeoutException) {
                        if (System.currentTimeMillis() - lastRx > 5000) {
                            onStatus(
                                if (!gotAny) "Tidak ada balasan dari $host:$port ($mode). Cek: IP ATEM benar, HP satu Wi-Fi/LAN dengan ATEM, data seluler dimatikan, AP isolation router mati"
                                else "Koneksi terputus (tidak ada paket 5 detik)"
                            )
                            break
                        }
                        continue
                    }
                    gotAny = true
                    lastRx = System.currentTimeMillis()
                    val n = pkt.length
                    if (n < 12) continue
                    val flags = (buf[0].toInt() and 0xFF) shr 3
                    val plen = minOf(n, ((buf[0].toInt() and 0x07) shl 8) or (buf[1].toInt() and 0xFF))
                    if (flags and 0x02 != 0) {                  // hello dibalas: ambil session id
                        if (session < 0 && n >= 13) {
                            if (buf[12].toInt() == 2) {
                                session = u16(buf, 2); last = 0
                                val a = ack(session, 0); sock.send(DatagramPacket(a, a.size))
                                onStatus("Tersambung ke ATEM, menunggu status Program/Preview …")
                            } else {
                                onStatus("ATEM menolak sambungan (kode ${buf[12].toInt() and 0xFF}). Mungkin jumlah koneksi kontrol penuh — tutup klien lain lalu coba lagi")
                            }
                        }
                        continue
                    }
                    if (session < 0 || u16(buf, 2) != session) continue
                    if (flags and 0x01 == 0) continue           // tidak minta ACK
                    val id = u16(buf, 10)
                    val expected = (last + 1) and 0x7FFF
                    if (id == expected) {
                        last = id
                        var p = 12
                        var np = pgm; var nv = pvw
                        while (p + 8 <= plen) {
                            val cl = u16(buf, p)
                            if (cl < 8 || p + cl > plen) break
                            val name = String(buf, p + 4, 4, Charsets.US_ASCII)
                            if (cl >= 12 && buf[p + 8].toInt() == 0) {       // ME 1 saja
                                if (name == "PrgI") np = u16(buf, p + 10)
                                else if (name == "PrvI") nv = u16(buf, p + 10)
                            }
                            p += cl
                        }
                        val a = ack(session, id); sock.send(DatagramPacket(a, a.size))
                        if (np != pgm || nv != pvw) {
                            pgm = np; pvw = nv
                            if (!reported) { reported = true; onStatus("") }
                            onTally(pgm, pvw)
                        }
                    } else if (((last - id) and 0x7FFF) < 0x4000) {     // paket lama: cukup ACK ulang
                        val a = ack(session, id); sock.send(DatagramPacket(a, a.size))
                    } else {                                            // ada paket hilang: minta kirim ulang
                        val r = resend(session, expected); sock.send(DatagramPacket(r, r.size))
                    }
                }
            } catch (_: InterruptedException) {
                return
            } catch (e: UnknownHostException) {
                onStatus("Alamat IP tidak valid: \"$host\"")
            } catch (e: PortUnreachableException) {
                onStatus("Ada perangkat di $host tetapi bukan ATEM (port $port ditolak). Cek IP ATEM")
            } catch (e: Exception) {
                onStatus("Error jaringan: ${e.javaClass.simpleName} ${e.message ?: ""}".trim())
            } finally { try { sock?.close() } catch (_: Exception) {} }
            if (!alive()) return
            onLost()
            try { Thread.sleep(2000) } catch (_: InterruptedException) { return }
        }
    }
}
