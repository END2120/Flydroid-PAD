package dev.flydroid.pad

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.input.InputManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.flydroid.pad.driver.DriverEngine
import dev.flydroid.pad.driver.PadState
import dev.flydroid.pad.proto.DeviceInfo
import dev.flydroid.pad.proto.FlydigiApi
import dev.flydroid.pad.proto.HwSettings
import dev.flydroid.pad.proto.LedConfig
import dev.flydroid.pad.proto.MappingConfig
import dev.flydroid.pad.proto.SlotStatus
import dev.flydroid.pad.proto.Transport
import dev.flydroid.pad.shizuku.ShizukuBridge
import dev.flydroid.pad.usb.PadUsb
import dev.flydroid.pad.usb.VendorChannel
import dev.flydroid.pad.usb.XInputReader
import java.util.concurrent.Executors

/**
 * つながっているコントローラーと、その設定の状態をまとめて持つ。
 * 通信はすべて1本の IO スレッドで順番に行い、結果は Compose の状態として公開する。
 */
object Pad {
    const val ACTION_USB_PERMISSION = "dev.flydroid.pad.USB_PERMISSION"

    enum class Conn { NONE, NO_PERMISSION, OPENING, READY, ERROR }
    enum class InputUser { MONITOR, DRIVER }

    var appContext: Context? = null
        private set

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "flydroid-io") }

    // ---- 接続 ----------------------------------------------------------------
    var conn by mutableStateOf(Conn.NONE)
        private set
    var connError by mutableStateOf<String?>(null)
        private set
    var deviceName by mutableStateOf<String?>(null)
        private set
    var hasVendor by mutableStateOf(false)
        private set
    var hasXInput by mutableStateOf(false)
        private set
    /** Android がこのコントローラーを最初からゲームパッドとして認識している */
    var nativeGamepad by mutableStateOf(false)
        private set

    private var device: UsbDevice? = null
    private var connection: UsbDeviceConnection? = null
    private var vendorIfaceId = -1
    var api: FlydigiApi? = null
        private set
    private var xinputEndpoints: PadUsb.Endpoints? = null
    private var reader: XInputReader? = null
    private val inputUsers = HashSet<InputUser>()
    private val extraClaimed = HashSet<Int>()

    // ---- コントローラーの情報 ----------------------------------------------------
    var info by mutableStateOf<DeviceInfo?>(null)
    var settings by mutableStateOf<HwSettings?>(null)
    var transport by mutableStateOf<Transport?>(null)
    var nickname by mutableStateOf<String?>(null)
    var status by mutableStateOf<SlotStatus?>(null)

    // ---- 編集中のプロファイル ------------------------------------------------------
    var slot by mutableStateOf(0)
    var profile by mutableStateOf<MappingConfig?>(null)
    var profileOnPad by mutableStateOf<MappingConfig?>(null)
    var led by mutableStateOf<LedConfig?>(null)
    var ledOnPad by mutableStateOf<LedConfig?>(null)

    val dirty: Boolean
        get() = (profile != null && !profile!!.sameAs(profileOnPad)) ||
            (led != null && ledOnPad != null && !led!!.blob.contentEquals(ledOnPad!!.blob))

    // ---- 処理中の表示 ----------------------------------------------------------
    var busy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)

    // ---- 入力モニター ----------------------------------------------------------
    var live by mutableStateOf(PadState())
        private set
    var monitorOn by mutableStateOf(false)
        private set
    private var lastLivePost = 0L

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun post(block: () -> Unit) {
        main.post(block)
    }

    fun ioExecute(block: () -> Unit) {
        io.execute {
            try {
                block()
            } catch (t: Throwable) {
                AppLog.e("処理中にエラー", t)
            }
        }
    }

    private fun usb(): UsbManager = appContext!!.getSystemService(Context.USB_SERVICE) as UsbManager

    // ---- 接続・切断 ----------------------------------------------------------------

    /** コントローラーを探して、許可があれば開く。メインスレッドから呼ぶ */
    fun scan() {
        val ctx = appContext ?: return
        val manager = usb()
        val found = PadUsb.find(manager)
        if (found == null) {
            if (device != null) disconnect("コントローラーが見つかりません")
            conn = Conn.NONE
            deviceName = null
            return
        }
        if (device?.deviceName == found.deviceName && conn == Conn.READY) return
        deviceName = PadUsb.describe(found)
        if (!manager.hasPermission(found)) {
            conn = Conn.NO_PERMISSION
            val intent = Intent(ACTION_USB_PERMISSION).setPackage(ctx.packageName)
            val pi = PendingIntent.getBroadcast(ctx, 0, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            manager.requestPermission(found, pi)
            return
        }
        open(found)
    }

    private fun open(dev: UsbDevice) {
        if (conn == Conn.OPENING) return
        conn = Conn.OPENING
        connError = null
        ioExecute {
            closeInternal()
            try {
                val c = usb().openDevice(dev) ?: throw IllegalStateException("USB デバイスを開けませんでした")
                device = dev
                connection = c
                xinputEndpoints = PadUsb.xinputInterface(dev)
                val v = PadUsb.claimVendorInterface(dev, c)
                if (v != null && v.first.epOut != null) {
                    val ch = VendorChannel(c, v.first.epIn, v.first.epOut!!, v.second)
                    ch.start()
                    api = FlydigiApi(ch)
                    vendorIfaceId = v.first.iface.id
                }
                hasVendor = api != null
                hasXInput = xinputEndpoints != null
                AppLog.i("接続: ${PadUsb.describe(dev)} 設定用=${hasVendor} ゲームパッド=${hasXInput}")
                post { checkNativeGamepad() }
                conn = Conn.READY
                refreshAllInternal()
                post { maybeAutoStart() }
            } catch (t: Throwable) {
                AppLog.e("接続に失敗しました", t)
                closeInternal()
                connError = t.message ?: t.toString()
                conn = Conn.ERROR
            }
        }
    }

    fun onPermissionResult(granted: Boolean) {
        if (granted) scan() else {
            conn = Conn.NO_PERMISSION
            message = "USB の使用が許可されませんでした"
        }
    }

    fun onDetached(dev: UsbDevice?) {
        if (dev != null && device != null && dev.deviceName != device?.deviceName) return
        disconnect("コントローラーが取り外されました")
    }

    private fun disconnect(reason: String) {
        AppLog.i(reason)
        DriverEngine.onDisconnected()
        monitorOn = false
        ioExecute { closeInternal() }
        conn = Conn.NONE
        info = null
        settings = null
        transport = null
        nickname = null
        status = null
        profile = null
        profileOnPad = null
        led = null
        ledOnPad = null
        hasVendor = false
        hasXInput = false
    }

    private fun closeInternal() {
        synchronized(inputUsers) {
            inputUsers.clear()
            reader?.stop()
            reader = null
        }
        api?.channel?.stop()
        api = null
        extraClaimed.clear()
        try {
            connection?.close()
        } catch (_: Throwable) {
        }
        connection = null
        device = null
        vendorIfaceId = -1
    }

    private fun checkNativeGamepad() {
        val im = appContext?.getSystemService(InputManager::class.java) ?: return
        nativeGamepad = im.inputDeviceIds.any { id ->
            val d = im.getInputDevice(id) ?: return@any false
            d.vendorId == PadUsb.VENDOR_FLYDIGI &&
                (d.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD &&
                !d.name.contains("Flydroid")
        }
        if (nativeGamepad) AppLog.i("Android がこのコントローラーを直接ゲームパッドとして認識しています")
    }

    private fun maybeAutoStart() {
        if (Prefs.autoStart && !DriverEngine.running && hasXInput && !nativeGamepad &&
            ShizukuBridge.state == ShizukuBridge.State.READY
        ) {
            startDriver()
        }
    }

    // ---- 入力(Xbox 360 インターフェース) -------------------------------------------

    /** IO スレッドから呼ぶ */
    fun acquireInput(user: InputUser): Boolean {
        synchronized(inputUsers) {
            if (reader == null) {
                val c = connection ?: return false
                val ep = xinputEndpoints ?: return false
                val r = XInputReader(c, ep) { s -> onInput(s) }
                if (!r.start()) return false
                reader = r
            }
            inputUsers.add(user)
            return true
        }
    }

    fun releaseInput(user: InputUser) {
        synchronized(inputUsers) {
            inputUsers.remove(user)
            if (inputUsers.isEmpty()) {
                reader?.stop()
                reader = null
            }
        }
    }

    private fun onInput(s: PadState) {
        DriverEngine.onState(s)
        if (monitorOn) {
            val now = SystemClock.uptimeMillis()
            if (now - lastLivePost >= 33) {
                lastLivePost = now
                post { live = s }
            }
        }
    }

    fun rumble(strong: Int, weak: Int) {
        reader?.rumble(strong, weak)
    }

    fun setMonitor(on: Boolean) {
        if (on == monitorOn) return
        monitorOn = on
        ioExecute {
            if (on) {
                if (!acquireInput(InputUser.MONITOR)) {
                    post {
                        monitorOn = false
                        message = "入力を読めませんでした"
                    }
                }
            } else {
                releaseInput(InputUser.MONITOR)
                post { live = PadState() }
            }
        }
    }

    /** キーボード/マウス用のインターフェースをカーネルから切り離す(Android がキーボードとして扱わないように) */
    fun detachExtraInterfaces() {
        val d = device ?: return
        val c = connection ?: return
        for (i in 0 until d.interfaceCount) {
            val itf = d.getInterface(i)
            if (itf.interfaceClass != UsbConstants.USB_CLASS_HID) continue
            if (itf.id == vendorIfaceId || itf.id in extraClaimed) continue
            if (c.claimInterface(itf, true)) {
                extraClaimed.add(itf.id)
                AppLog.i("インターフェース ${itf.id} (キーボード/マウス) を切り離しました")
            }
        }
    }

    // ---- 仮想ゲームパッド ----------------------------------------------------------

    fun startDriver() {
        val ctx = appContext ?: return
        if (DriverEngine.running) return
        if (busy != null) {
            message = "処理中です。少し待ってからもう一度試してください"
            return
        }
        busy = "仮想ゲームパッドを開始"
        ioExecute {
            val err = DriverEngine.start(ctx, Prefs.virtualKind)
            post {
                busy = null
                if (err != null) {
                    DriverEngine.lastError = err
                    message = err
                    AppLog.e(err)
                }
            }
        }
    }

    fun stopDriver() {
        DriverEngine.stop(appContext)
    }

    // ---- 設定の操作 ----------------------------------------------------------------

    /** IO スレッドで [block] を実行する。同時に1つだけ */
    fun op(label: String, block: (FlydigiApi) -> Unit) {
        val a = api
        if (a == null) {
            message = "コントローラーの設定用インターフェースにつながっていません"
            return
        }
        if (busy != null) {
            message = "処理中です"
            return
        }
        busy = label
        io.execute {
            try {
                block(a)
            } catch (t: Throwable) {
                AppLog.e("$label に失敗しました", t)
                post { message = "$label に失敗しました: ${t.message ?: t.javaClass.simpleName}" }
            } finally {
                post { busy = null }
            }
        }
    }

    private fun refreshAllInternal() {
        val a = api ?: return
        val newArch = a.checkNewArchitecture()
        info = a.info(newArch)
        if (info == null) {
            AppLog.w("コントローラーから応答がありません。電源が入っているか、ボタンを押して確認してください")
            return
        }
        AppLog.i("機種: ${info?.modelName} (${info?.deviceType}) ファームウェア ${info?.firmware}")
        settings = a.settings()
        transport = a.transport()
        nickname = a.nickname()
        status = a.slotStatus()
    }

    fun refreshAll() = op("情報の読み込み") { refreshAllInternal() }

    fun loadSlot(s: Int) = op("プロファイル ${s + 1} の読み込み") { a ->
        val cfg = a.readProfile(s)
        val ledCfg = try {
            a.readLed(s).takeIf { it.valid }
        } catch (t: Throwable) {
            AppLog.w("ライト設定を読めませんでした: ${t.message}")
            null
        }
        val st = a.slotStatus()
        appContext?.let { ctx ->
            if (Backups.save(ctx, "profile", s, cfg.blob, cfg.title)) AppLog.i("プロファイル ${s + 1} をバックアップしました")
            ledCfg?.let { Backups.save(ctx, "led", s, it.blob) }
        }
        post {
            slot = s
            profile = cfg
            profileOnPad = cfg.copy()
            led = ledCfg
            ledOnPad = ledCfg?.copy()
            if (st != null) status = st
        }
    }

    /** 切り替えるだけ(編集はしない) */
    fun activateSlot(s: Int) = op("プロファイル ${s + 1} に切り替え") { a ->
        a.applySlot(s)
        val st = a.slotStatus()
        post { if (st != null) status = st }
    }

    /** 変更をコントローラーに書き込み、フラッシュに保存する */
    fun writeAndSave() {
        val p = profile ?: return
        val old = profileOnPad
        val l = led
        val lOld = ledOnPad
        val s = slot
        op("コントローラーへの保存") { a ->
            val st = a.slotStatus()
            if (st != null && st.active != s) {
                AppLog.i("プロファイル ${s + 1} に切り替えてから書き込みます")
                a.applySlot(s)
            }
            val profileChanged = !p.sameAs(old)
            var sent = 0
            if (profileChanged) sent += a.writeProfile(s, p, old)
            if (l != null && lOld != null && !l.blob.contentEquals(lOld.blob)) sent += a.writeLed(s, l, lOld)
            AppLog.i("$sent パケットを書き込みました")
            val version = if (profileChanged) {
                MappingConfig.nextDataVersion(old?.dataVersion)
            } else {
                st?.versions?.getOrNull(s) ?: p.dataVersion
            }
            if (!a.save(version)) throw IllegalStateException("保存の応答がありませんでした(書き込みは反映されている可能性があります)")
            val saved = p.copy()
            if (profileChanged) saved.dataVersion = version
            val st2 = a.slotStatus()
            post {
                profile = saved
                profileOnPad = saved.copy()
                if (l != null) ledOnPad = l.copy()
                if (st2 != null) status = st2
                message = "保存しました"
            }
        }
    }

    fun discardEdits() {
        profile = profileOnPad?.copy()
        led = ledOnPad?.copy()
    }

    fun editProfile(change: (MappingConfig) -> Unit) {
        val p = profile?.copy() ?: return
        change(p)
        profile = p
    }

    fun editLed(change: (LedConfig) -> Unit) {
        val l = led?.copy() ?: return
        change(l)
        led = l
    }

    fun setFeature(sub: Int, on: Boolean) = op("設定の変更") { a ->
        a.setFeature(sub, on)
        val s = a.settings()
        post { if (s != null) settings = s }
    }

    fun setSleep(minutes: Int) = op("スリープ時間の変更") { a ->
        a.setSleepMinutes(minutes)
        val s = a.settings()
        post { if (s != null) settings = s }
    }

    fun setPrecision(value: Int) = op("スティック精度の変更") { a ->
        a.setPrecision(value)
        val s = a.settings()
        post { if (s != null) settings = s }
    }

    fun setSensitivity(value: Int) = op("中心感度の変更") { a ->
        a.setSensitivity(value)
        val s = a.settings()
        post { if (s != null) settings = s }
    }

    fun setThirdParty(on: Boolean) = op("サードパーティ設定の変更") { a ->
        a.setTransport(thirdParty = if (on) 1 else 0)
        val t = a.transport()
        post { if (t != null) transport = t }
    }

    fun changeNickname(name: String) = op("名前の変更") { a ->
        if (!a.setNickname(name)) throw IllegalStateException("応答がありませんでした")
        val n = a.nickname()
        post { nickname = n }
    }

    fun restartController() = op("コントローラーの再起動") { a ->
        a.restart()
        post { message = "再起動しました。しばらくすると自動で再接続されます" }
    }

    fun resetAllProfiles() = op("全プロファイルの初期化") { a ->
        if (!a.resetAllProfiles()) throw IllegalStateException("応答がありませんでした")
        val st = a.slotStatus()
        post {
            status = st
            profile = null
            profileOnPad = null
            led = null
            ledOnPad = null
            message = "4つのプロファイルを工場出荷時に戻しました"
        }
    }

    fun testRumble(trigger: Boolean) = op("振動テスト") { a ->
        if (trigger) a.rumble(0, 0, 180, 180) else a.rumble(180, 180)
        Thread.sleep(600)
        a.rumble(0, 0, 0, 0)
    }
}
