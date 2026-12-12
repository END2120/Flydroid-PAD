package dev.flydroid.pad

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import dev.flydroid.pad.proto.LedConfig
import java.io.File

/**
 * 今コントローラーが光らせているライト(使用中プロファイルのライト設定)を、ほかのアプリに
 * 読み取り専用で公開する。PadViewer はこれを使って Vader の下部 LED ラインを同じ光り方で表示する。
 * 1 秒ごとに変化を確認し、変わったら [URI] で通知する。中身は [LightsProvider] から取れる。
 */
object LightsShare {
    const val AUTHORITY = "dev.flydroid.pad.lights"
    val URI: Uri = Uri.parse("content://$AUTHORITY/current")

    class Snapshot(val blob: ByteArray?, val slot: Int, val connected: Boolean, val updated: Long)

    @Volatile
    private var current: Snapshot? = null
    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var lastLed: LedConfig? = null
    private var lastSlot = -2
    private var lastActive = -2
    private var lastConn: Pad.Conn? = null

    private val tick = object : Runnable {
        override fun run() {
            try {
                check()
            } catch (_: Throwable) {
            }
            main.postDelayed(this, 1000)
        }
    }

    fun start(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        main.post(tick)
    }

    private fun check() {
        val ctx = appContext ?: return
        val active = Pad.status?.active ?: -1
        val led = Pad.ledOnPad
        val conn = Pad.conn
        if (led === lastLed && Pad.slot == lastSlot && active == lastActive && conn == lastConn) return
        lastLed = led
        lastSlot = Pad.slot
        lastActive = active
        lastConn = conn

        val slot = if (active >= 0) active else Pad.slot
        // コントローラーに書き込み済みの内容(読み込んだプロファイルが使用中なら)。なければ最後のバックアップ
        val blob = if (led != null && Pad.slot == slot) led.blob.copyOf() else latestBackup(ctx, slot)
        val connected = conn == Pad.Conn.READY
        val prev = current
        val same = prev != null && prev.slot == slot && prev.connected == connected &&
            (if (prev.blob == null) blob == null else blob != null && prev.blob.contentEquals(blob))
        if (same) return
        val snap = Snapshot(blob, slot, connected, System.currentTimeMillis())
        current = snap
        save(ctx, snap)
        ctx.contentResolver.notifyChange(URI, null)
    }

    /** 最新の状態。このプロセスが今起きたばかりなら、前回保存した内容 */
    fun snapshot(context: Context): Snapshot? = current ?: load(context.applicationContext)

    private fun latestBackup(ctx: Context, slot: Int): ByteArray? {
        if (slot < 0) return null
        val entry = Backups.list(ctx).firstOrNull { it.kind == "led" && it.slot == slot } ?: return null
        return try {
            entry.file.readBytes()
        } catch (_: Throwable) {
            null
        }
    }

    private fun file(ctx: Context) = File(ctx.filesDir, "lights_current.bin")

    private fun save(ctx: Context, s: Snapshot) {
        try {
            val b = s.blob
            if (b == null) {
                file(ctx).delete()
            } else {
                file(ctx).writeBytes(byteArrayOf(s.slot.toByte()) + b)
            }
        } catch (_: Throwable) {
        }
    }

    private fun load(ctx: Context): Snapshot? {
        return try {
            val f = file(ctx)
            if (!f.exists()) return null
            val all = f.readBytes()
            if (all.size < 2) return null
            Snapshot(all.copyOfRange(1, all.size), all[0].toInt(), false, f.lastModified())
        } catch (_: Throwable) {
            null
        }
    }
}
