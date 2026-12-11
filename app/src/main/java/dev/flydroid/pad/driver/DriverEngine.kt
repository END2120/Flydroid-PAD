package dev.flydroid.pad.driver

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.flydroid.pad.AppLog
import dev.flydroid.pad.IUhidCallback
import dev.flydroid.pad.IUhidService
import dev.flydroid.pad.Pad
import dev.flydroid.pad.Prefs
import dev.flydroid.pad.shizuku.ShizukuBridge

/**
 * コントローラーの入力を読み、Shizuku 経由で作った仮想ゲームパッドに流す。
 * ゲームからの振動(DualSense 互換のとき)はコントローラーに送り返す。
 */
object DriverEngine {
    var running by mutableStateOf(false)
        private set
    var lastError by mutableStateOf<String?>(null)
    var rumbleActive by mutableStateOf(false)
        private set

    @Volatile private var pad: VirtualPad? = null
    @Volatile private var service: IUhidService? = null
    @Volatile private var state = PadState()
    @Volatile private var motion: Motion? = null
    private var rawEnabled = false
    private val emitLock = Any()

    private val callback = object : IUhidCallback.Stub() {
        override fun onOutput(data: ByteArray?, rtype: Int) {
            val d = data ?: return
            val p = pad ?: return
            if (p.kind != VirtualKind.DUALSENSE) return
            val (strong, weak) = VirtualPad.dualSenseRumble(d) ?: return
            val scale = Prefs.rumbleStrength.coerceIn(0, 100)
            val s = strong * scale / 100
            val w = weak * scale / 100
            rumbleActive = s > 0 || w > 0
            Pad.rumble(s, w)
        }

        override fun onState(event: Int) {
            when (event) {
                2 -> AppLog.i("仮想ゲームパッドが認識されました")
                3 -> AppLog.w("仮想ゲームパッドが停止されました")
                -1 -> AppLog.e("仮想ゲームパッドとの通信が切れました")
            }
        }
    }

    /** IO スレッドから呼ぶ。失敗したら理由を返す */
    fun start(context: Context, kind: VirtualKind): String? {
        if (running) return null
        val svc = ShizukuBridge.service ?: return "Shizuku のサービスにつながっていません"
        if (!Pad.hasXInput) return "ゲームパッドのインターフェースが見つかりません"

        val vp = VirtualPad(kind, Prefs.sendExtras)
        try {
            val probe = svc.probe()
            if (!probe.isNullOrEmpty()) return "/dev/uhid を開けません: $probe"
            svc.setCallback(callback)
            val err = svc.create(vp.name, vp.bus, vp.vendor, vp.product, vp.version, vp.descriptor, vp.features)
            if (!err.isNullOrEmpty()) return "仮想ゲームパッドを作れませんでした: $err"
        } catch (t: Throwable) {
            return "Shizuku のサービスでエラー: ${t.message ?: t}"
        }
        pad = vp
        service = svc
        state = PadState()
        motion = null

        if (vp.hasMotion) {
            Pad.api?.let { api ->
                rawEnabled = api.setTransport(raw = 1)
                if (rawEnabled) {
                    api.channel.onInputReport = { data ->
                        Motion.fromVendor(data)?.let {
                            motion = it
                            emit()
                        }
                    }
                } else {
                    AppLog.w("ジャイロのデータを有効にできませんでした")
                }
            }
        }
        if (Prefs.detachKeyboard) Pad.detachExtraInterfaces()

        if (!Pad.acquireInput(Pad.InputUser.DRIVER)) {
            stopInternal()
            return "コントローラーの入力を読めませんでした"
        }
        running = true
        lastError = null
        AppLog.i("仮想ゲームパッドを開始しました: ${kind.label}")
        startForeground(context)
        return null
    }

    /** XInputReader から呼ばれる */
    fun onState(s: PadState) {
        state = s
        if (running) emit()
    }

    private fun emit() {
        val p = pad ?: return
        val svc = service ?: return
        synchronized(emitLock) {
            val report = p.report(state, motion)
            try {
                svc.input(report)
            } catch (t: Throwable) {
                AppLog.e("仮想ゲームパッドに送れませんでした", t)
                service = null
                Pad.post { stop(null) }
            }
        }
    }

    fun stop(context: Context?) {
        if (!running && pad == null) return
        Pad.ioExecute {
            stopInternal()
        }
        running = false
        rumbleActive = false
        context?.let { stopForeground(it) } ?: Pad.appContext?.let { stopForeground(it) }
    }

    private fun stopInternal() {
        Pad.releaseInput(Pad.InputUser.DRIVER)
        Pad.api?.let { api ->
            api.channel.onInputReport = null
            if (rawEnabled) {
                runCatching { api.setTransport(raw = 0) }
                rawEnabled = false
            }
        }
        try {
            service?.close()
        } catch (_: Throwable) {
        }
        service = null
        pad = null
        Pad.rumble(0, 0)
        AppLog.i("仮想ゲームパッドを停止しました")
    }

    /** USB が抜かれたときなど */
    fun onDisconnected() {
        if (!running) return
        running = false
        rumbleActive = false
        try {
            service?.close()
        } catch (_: Throwable) {
        }
        service = null
        pad = null
        rawEnabled = false
        Pad.appContext?.let { stopForeground(it) }
    }

    private fun startForeground(context: Context) {
        val i = Intent(context, PadService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        } catch (t: Throwable) {
            AppLog.e("常駐通知を出せませんでした", t)
        }
    }

    private fun stopForeground(context: Context) {
        context.stopService(Intent(context, PadService::class.java))
    }
}
