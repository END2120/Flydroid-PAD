package dev.flydroid.pad.usb

import android.hardware.usb.UsbDeviceConnection
import android.os.SystemClock
import dev.flydroid.pad.AppLog
import dev.flydroid.pad.driver.PadState
import dev.flydroid.pad.proto.Packets

/**
 * Xbox 360 形式のインターフェース(ボタン・スティック・トリガー)を読む。
 * プロファイルの割り当てやスティックのカーブは、コントローラーの中で適用された後の値が届く。
 */
class XInputReader(
    private val connection: UsbDeviceConnection,
    private val endpoints: PadUsb.Endpoints,
    private val onState: (PadState) -> Unit,
) {
    @Volatile private var running = false
    private var thread: Thread? = null
    private var claimed = false

    fun start(): Boolean {
        if (running) return true
        if (!connection.claimInterface(endpoints.iface, true)) {
            AppLog.e("ゲームパッドのインターフェースを使えませんでした")
            return false
        }
        claimed = true
        // プレイヤー1のランプを点ける(Xbox 360 の決まり。届かなくても問題はない)
        endpoints.epOut?.let { connection.bulkTransfer(it, Packets.bytes(0x01, 0x03, 0x06), 3, 100) }
        running = true
        thread = Thread({ loop() }, "flydigi-xinput").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
        return true
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
        if (claimed) {
            rumble(0, 0)
            try {
                connection.releaseInterface(endpoints.iface)
            } catch (_: Throwable) {
            }
            claimed = false
        }
    }

    /** 左(低音・強)と右(高音・弱)のグリップ振動 0..255 */
    fun rumble(strong: Int, weak: Int) {
        val ep = endpoints.epOut ?: return
        val p = Packets.bytes(0x00, 0x08, 0x00, strong.coerceIn(0, 255), weak.coerceIn(0, 255), 0x00, 0x00, 0x00)
        try {
            connection.bulkTransfer(ep, p, p.size, 50)
        } catch (_: Throwable) {
        }
    }

    private fun loop() {
        val size = maxOf(32, endpoints.epIn.maxPacketSize)
        val buf = ByteArray(size)
        var reports = 0L
        while (running) {
            val started = SystemClock.uptimeMillis()
            val n = try {
                connection.bulkTransfer(endpoints.epIn, buf, buf.size, 500)
            } catch (t: Throwable) {
                -1
            }
            if (!running) break
            if (n <= 0) {
                if (SystemClock.uptimeMillis() - started < 5) {
                    try {
                        Thread.sleep(20)
                    } catch (e: InterruptedException) {
                        break
                    }
                }
                continue
            }
            val state = PadState.fromXInput(buf, n) ?: continue
            if (reports++ == 0L) AppLog.i("ゲームパッドの入力を受信しました (${n} バイト)")
            onState(state)
        }
    }
}
