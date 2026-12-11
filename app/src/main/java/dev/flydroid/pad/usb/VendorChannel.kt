package dev.flydroid.pad.usb

import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.os.SystemClock
import dev.flydroid.pad.AppLog
import dev.flydroid.pad.proto.Packets
import dev.flydroid.pad.u
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Flydigi の設定用インターフェース(HID、usage page 0xFFA0)を USB で直接読み書きする。
 *
 * Android ではこのインターフェースをカーネルの HID ドライバーから切り離して(claim)、
 * 割り込みエンドポイントを直接使う。返信と入力レポート(0xEF)は同じエンドポイントから
 * 来るので、読み取りスレッドで振り分ける。
 *
 * [numbered] は出力レポートの先頭にレポートID 0x03 を付ける機種(Apex 5 など)用。
 * Vader 5 Pro は付けない。
 */
class VendorChannel(
    private val connection: UsbDeviceConnection,
    private val epIn: UsbEndpoint,
    private val epOut: UsbEndpoint,
    private val numbered: Boolean,
) {
    private val replies = LinkedBlockingQueue<ByteArray>(512)
    private val lock = ReentrantLock()

    @Volatile private var running = false
    private var reader: Thread? = null

    /** 入力レポート(5A A5 EF ...)。ジャイロ・拡張ボタン */
    @Volatile var onInputReport: ((ByteArray) -> Unit)? = null

    fun start() {
        if (running) return
        running = true
        reader = Thread({ readLoop() }, "flydigi-vendor").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        reader?.interrupt()
        reader = null
    }

    private fun readLoop() {
        val size = maxOf(64, epIn.maxPacketSize)
        val buf = ByteArray(size)
        while (running) {
            val started = SystemClock.uptimeMillis()
            val n = try {
                connection.bulkTransfer(epIn, buf, buf.size, 250)
            } catch (t: Throwable) {
                -1
            }
            if (!running) break
            if (n <= 0) {
                // タイムアウトでも -1 が返る。すぐ失敗が返る(抜かれた)ときは空回りしないよう少し待つ
                if (SystemClock.uptimeMillis() - started < 5) {
                    try {
                        Thread.sleep(20)
                    } catch (e: InterruptedException) {
                        break
                    }
                }
                continue
            }
            var data = buf.copyOf(n)
            // レポートIDが付いて届いた場合は外す(SDL と同じ扱い)
            if (data.size > 1 && data.u(0) != Packets.MAGIC1 && data.u(1) == Packets.MAGIC1) {
                data = data.copyOfRange(1, data.size)
            }
            if (!Packets.isFlydigi(data)) continue
            if (data.u(2) == Packets.INPUT_REPORT) {
                onInputReport?.invoke(data)
                continue
            }
            AppLog.traffic("RX", data)
            if (!replies.offer(data)) {
                replies.poll()
                replies.offer(data)
            }
        }
    }

    /** パケットを1つ送る。返信は待たない */
    fun write(packet: ByteArray): Boolean {
        val out = if (numbered) {
            ByteArray(Packets.LEN).also {
                it[0] = 0x03
                packet.copyInto(it, 1, 0, Packets.LEN - 1)
            }
        } else {
            packet
        }
        AppLog.traffic("TX", packet)
        val r = try {
            connection.bulkTransfer(epOut, out, out.size, 500)
        } catch (t: Throwable) {
            -1
        }
        if (r < 0) AppLog.w("送信に失敗しました (cmd ${packet.u(2)})")
        return r >= 0
    }

    /**
     * 送って、同じコマンド番号の返信を集める。[until] が true を返したらすぐ終わる。
     *
     * 返信がなければ最大 [attempts] 回まで送り直す。Vader 5 Pro は同じ読み取りコマンドが
     * 続くと無視することがあるので(OpenFlydigi PR #3 の計測)、読み取りの再送の前には
     * 別のコマンドを1つ挟む。
     */
    fun exchange(
        packet: ByteArray,
        timeoutMs: Long = 600,
        attempts: Int = 3,
        until: (List<ByteArray>) -> Boolean = { it.isNotEmpty() },
    ): List<ByteArray> {
        lock.withLock {
            val cmd = packet.u(2)
            for (attempt in 0 until attempts) {
                val got = sendOnce(packet, timeoutMs, until)
                if (got.isNotEmpty()) return got
                if (attempt == 0 && attempts > 1 && cmd in READ_COMMANDS) {
                    val separator = Packets.build(if (cmd == 16) 1 else 16)
                    sendOnce(separator, 250) { it.isNotEmpty() }
                }
            }
            return emptyList()
        }
    }

    /** 複数のパケットのやり取りを、他の通信に割り込まれないようにまとめて行う */
    fun <T> session(block: () -> T): T = lock.withLock { block() }

    /** 返信を待たずに送る(振動など頻繁に送るもの) */
    fun fire(packet: ByteArray): Boolean = lock.withLock { write(packet) }

    private fun sendOnce(packet: ByteArray, timeoutMs: Long, until: (List<ByteArray>) -> Boolean): List<ByteArray> {
        replies.clear()
        if (!write(packet)) return emptyList()
        val cmd = packet.u(2)
        val out = ArrayList<ByteArray>()
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            val left = deadline - SystemClock.uptimeMillis()
            if (left <= 0) break
            val r = try {
                replies.poll(left, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                null
            } ?: break
            if (r.size < 3 || r.u(2) != cmd) continue
            out.add(r)
            if (until(out)) break
        }
        return out
    }

    companion object {
        // 副作用のない読み取りコマンド(再送前に区切りを挟む対象)
        private val READ_COMMANDS = setOf(1, 2, 3, 4, 7, 16, 161, 163, 167, 172)
    }
}
