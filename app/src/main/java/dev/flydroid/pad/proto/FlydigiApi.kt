package dev.flydroid.pad.proto

import dev.flydroid.pad.AppLog
import dev.flydroid.pad.u
import dev.flydroid.pad.u16
import dev.flydroid.pad.usb.VendorChannel

/** コマンド1: 機種・接続方法・電池・ファームウェア */
data class DeviceInfo(
    val deviceType: Int,
    val connectType: Int,
    val batteryLevel: Int,
    val charging: Boolean,
    val firmware: String?,
    val dongleFirmware: String?,
    val newArchitecture: Boolean,
) {
    val isVader5: Boolean get() = deviceType in VADER5_TYPES
    val modelName: String
        get() = when (deviceType) {
            in VADER5_TYPES -> "Vader 5 Pro"
            128, 129, 133, 134, 135, 136 -> "Apex 5"
            149, 150, 152 -> "Apex 6"
            85, 91, 105 -> "Vader 4 Pro"
            else -> "Flydigi (機種番号 $deviceType)"
        }

    /** 有線か無線か。古い形式は 1=有線 2=無線、新しい形式は 0=有線 1=無線 */
    val wireless: Boolean?
        get() = when {
            connectType == 2 -> true
            newArchitecture && connectType == 0 -> false
            newArchitecture && connectType == 1 -> true
            !newArchitecture && connectType == 1 -> false
            else -> null
        }

    companion object {
        val VADER5_TYPES = setOf(130, 144, 145)
    }
}

/** コマンド3: 本体設定 */
data class HwSettings(
    val supported: Int,
    val enabled: Int,
    val supported2: Int,
    val enabled2: Int,
    val sleepMinutes: Int,
    val reportRate: Int,
    val precision: Int,
    val sensitivity: Int,
) {
    fun supports(sub: Int): Boolean = bit(sub, supported, supported2)
    fun isOn(sub: Int): Boolean = bit(sub, enabled, enabled2)

    private fun bit(sub: Int, a: Int, b: Int): Boolean =
        if (sub <= 8) (a shr (sub - 1)) and 1 == 1 else (b shr (sub - 9)) and 1 == 1

    companion object {
        const val QUICK_SWITCH = 1
        const val XBOX_HOME = 2
        const val MOTION_DEBOUNCE = 3
        const val MAPPING_SWITCH = 4
        const val STICK_DEBOUNCE = 5
        const val AUTO_CALIBRATION = 6
        const val STICK_REBOUND = 7
        const val STATUS_BAR = 8
        const val ALWAYS_ON_DISPLAY = 9
        const val AUDIO = 10

        /** JoystickPrecision の宣言順。数値はビット数ではない */
        val PRECISIONS = listOf(1 to "8 bit", 4 to "9 bit", 2 to "10 bit", 5 to "11 bit", 3 to "12 bit", 6 to "14 bit", 7 to "16 bit")
        val SENSITIVITIES = listOf(14 to "最高", 15 to "高", 16 to "やや高", 17 to "中", 18 to "やや低", 19 to "低", 20 to "最低")
    }
}

/** コマンド16: 何を送っているか、他のアプリに操作を任せているか */
data class Transport(
    val controllerData: Boolean,
    val rawData: Boolean,
    val keyboard: Boolean,
    val mouse: Boolean,
    val thirdParty: Boolean,
    val controlledBy: String,
)

/** コマンド161: 使用中のプロファイルと、各プロファイルの変更タグ */
data class SlotStatus(val active: Int, val versions: List<Int>)

class ProtocolException(message: String) : Exception(message)

/**
 * Space Station と同じコマンドでコントローラーの設定を読み書きする。
 * 番号と中身は OpenFlydigi の PROTOCOL.md / settings.md (CC0) による。
 * どれも呼び出したスレッドで待つので、UI スレッドからは呼ばないこと。
 */
class FlydigiApi(val channel: VendorChannel) {

    private fun ask(cmd: Int, payload: ByteArray = ByteArray(0), timeout: Long = 600, attempts: Int = 3): ByteArray? =
        channel.exchange(Packets.build(cmd, payload), timeout, attempts).firstOrNull()

    // ---- 情報 --------------------------------------------------------------

    fun checkNewArchitecture(): Boolean {
        val r = ask(CMD_CHECK_ARCH, attempts = 2) ?: return false
        return r.u(3) == 1 && r.u(4) == 0
    }

    fun info(newArch: Boolean = false): DeviceInfo? {
        val r = ask(CMD_INFO) ?: return null
        if (r.size < 17) return null
        val battery = r.u(11)
        return DeviceInfo(
            deviceType = r.u(5),
            connectType = r.u(6),
            batteryLevel = battery and 0x0F,
            charging = (battery shr 4) == 1,
            firmware = version(r, 15),
            dongleFirmware = version(r, 17),
            newArchitecture = newArch,
        )
    }

    private fun version(r: ByteArray, at: Int): String? {
        if (at + 1 >= r.size) return null
        val hi = r.u(at)
        val lo = r.u(at + 1)
        if (hi == 0 && lo == 0) return null
        return "${hi shr 4}.${hi and 0xF}.${lo shr 4}.${lo and 0xF}"
    }

    fun settings(): HwSettings? {
        val r = ask(CMD_SETTINGS) ?: return null
        if (r.size < 13) return null
        return HwSettings(r.u(5), r.u(6), r.u(7), r.u(8), r.u(9), r.u(10), r.u(11), r.u(12))
    }

    fun transport(): Transport? {
        val r = ask(CMD_READ_TRANSPORT) ?: return null
        if (r.size < 30) return null
        val holder = r.copyOfRange(10, 30)
        val end = holder.indexOf(0.toByte()).let { if (it < 0) holder.size else it }
        val name = String(holder, 0, end, Charsets.US_ASCII).filter { it.code in 0x20..0x7E }
        return Transport(r.u(5) == 1, r.u(6) == 1, r.u(7) == 1, r.u(8) == 1, r.u(9) == 1, name)
    }

    /**
     * コマンド17。各値は 1 = オン、0 = オフ、0xFF = 変えない。
     * raw = 1 で設定用インターフェースからジャイロ付きの入力レポートが届くようになる。
     * thirdParty は Space Station の「サードパーティアプリにマッピングを任せる」。
     */
    fun setTransport(controllerData: Int = KEEP, raw: Int = KEEP, keyboard: Int = KEEP, mouse: Int = KEEP, thirdParty: Int = KEEP): Boolean =
        ask(CMD_SET_TRANSPORT, Packets.bytes(controllerData, raw, keyboard, mouse, thirdParty), attempts = 2) != null

    fun nickname(): String? {
        val r = ask(CMD_NICKNAME) ?: return null
        val end = (5 until r.size).firstOrNull { r[it] == 0.toByte() } ?: r.size
        if (end <= 5) return null
        val text = String(r, 5, end - 5, Charsets.UTF_8)
        return if (text.all { !it.isISOControl() && it != '�' }) text else null
    }

    /** 1..26 バイト(UTF-8)。チェックサムは付けない(付けると名前の一部として保存される) */
    fun setNickname(name: String): Boolean {
        val raw = name.toByteArray(Charsets.UTF_8)
        require(raw.size in 1..26)
        val p = Packets.raw(CMD_SET_NICKNAME, raw.size + 2, raw)
        return channel.exchange(p, 800, 2).isNotEmpty()
    }

    // ---- 本体設定 ------------------------------------------------------------

    fun setFeature(sub: Int, on: Boolean): Boolean {
        val value = if (on) 1 else 0
        val r = channel.exchange(Packets.build(CMD_SET_FEATURE, Packets.bytes(sub, value)), 600, 2)
        return r.isNotEmpty()
    }

    fun setPrecision(value: Int) = ask(CMD_PRECISION, Packets.bytes(value), attempts = 2) != null
    fun setSensitivity(value: Int) = ask(CMD_SENSITIVITY, Packets.bytes(value), attempts = 2) != null
    fun setSleepMinutes(value: Int) = ask(CMD_SLEEP, Packets.bytes(value.coerceIn(0, 60)), attempts = 2) != null

    /** 再起動。返事はなく、USB の接続もいったん切れる */
    fun restart() {
        channel.exchange(Packets.build(CMD_RESTART), 300, 1)
    }

    // ---- 振動テスト ------------------------------------------------------------

    /** グリップ(左右)とトリガー(左右)の振動 0..255。送りっぱなし */
    fun rumble(left: Int, right: Int, leftTrigger: Int = 0, rightTrigger: Int = 0) {
        channel.fire(Packets.raw(CMD_RUMBLE, 6, Packets.bytes(left, right, leftTrigger, rightTrigger)))
    }

    // ---- プロファイル ----------------------------------------------------------

    fun slotStatus(): SlotStatus? {
        val r = ask(CMD_STATUS) ?: return null
        if (r.size < 14) return null
        val raw = r.u(5)
        val active = when {
            raw < 4 -> raw
            raw < 8 -> raw - 4
            else -> 0
        }
        return SlotStatus(active, (0 until 4).map { r.u16(6 + 2 * it) })
    }

    /** 使うプロファイルを切り替える */
    fun applySlot(slot: Int): Boolean = ask(CMD_APPLY, Packets.bytes(slot)) != null

    /** 読むとそのプロファイルに切り替わる(コントローラーの仕様) */
    fun readProfile(slot: Int): MappingConfig {
        val blob = readBlob(CMD_READ, slot, "プロファイル${slot + 1}")
        if (blob.size < MappingConfig.SIZE) throw ProtocolException("プロファイルが短すぎます (${blob.size} バイト)")
        return MappingConfig(blob)
    }

    fun writeProfile(slot: Int, config: MappingConfig, old: MappingConfig?): Int =
        writeBlob(CMD_WRITE_START, CMD_WRITE_PACK, slot, config.blob, old?.blob)

    /** 使用中のプロファイルをフラッシュに保存する。数秒かかる */
    fun save(version: Int): Boolean =
        channel.exchange(Packets.build(CMD_SAVE, Packets.bytes(version and 0xFF, (version shr 8) and 0xFF)), 10_000, 1).isNotEmpty()

    /** 4つすべてのプロファイルを工場出荷時に戻す(名前も戻る) */
    fun resetAllProfiles(): Boolean =
        channel.exchange(Packets.build(CMD_RESET_ALL, Packets.bytes(0)), 10_000, 1).isNotEmpty()

    // ---- ライト ----------------------------------------------------------------

    fun readLed(slot: Int): LedConfig = LedConfig(readBlob(CMD_LED_READ, slot, "ライト設定"))

    fun writeLed(slot: Int, config: LedConfig, old: LedConfig?): Int =
        writeBlob(CMD_LED_WRITE_START, CMD_LED_WRITE_PACK, slot, config.blob, old?.blob)

    // ---- 分割転送 ---------------------------------------------------------------

    /** 1パケット 20 バイトずつ、(総数, 番号, cfgId, データ) で届く */
    private fun readBlob(cmd: Int, slot: Int, what: String): ByteArray = channel.session {
        var lastError = "応答がありません(コントローラーがスリープしているかもしれません。ボタンを押してください)"
        repeat(3) {
            val chunks = HashMap<Int, ByteArray>()
            var total = -1
            channel.exchange(Packets.build(cmd, Packets.bytes(slot, PKG)), 2000, 1) { list ->
                val r = list.last()
                if (r.size >= 6 + PKG) {
                    total = r.u(3)
                    chunks[r.u(4)] = r.copyOfRange(6, 6 + PKG)
                }
                total > 0 && chunks.size >= total
            }
            if (total > 0 && chunks.size >= total) {
                val out = ByteArray(total * PKG)
                for ((index, data) in chunks) {
                    if (index < total) data.copyInto(out, index * PKG)
                }
                return@session out
            }
            if (total > 0) lastError = "${chunks.size}/$total パケットしか届きませんでした"
            AppLog.w("$what の読み込みを再試行します: $lastError")
            // 同じ読み取りが続くと無視されることがあるので、間に別のコマンドを挟む
            channel.exchange(Packets.build(CMD_READ_TRANSPORT), 250, 1)
        }
        throw ProtocolException("$what を読めませんでした: $lastError")
    }

    /** 変わったパケットのまとまりだけを送る(Space Station と同じ) */
    private fun writeBlob(startCmd: Int, packCmd: Int, slot: Int, blob: ByteArray, old: ByteArray?): Int = channel.session {
        val count = (blob.size + PKG - 1) / PKG
        fun packet(b: ByteArray, i: Int): ByteArray {
            val p = ByteArray(PKG)
            val from = i * PKG
            b.copyInto(p, 0, from, minOf(from + PKG, b.size))
            return p
        }
        val useOld = old != null && old.size == blob.size
        val runs = ArrayList<Pair<Int, Int>>() // (開始, 個数)
        var runStart = -1
        for (i in 0 until count) {
            val changed = !useOld || !packet(blob, i).contentEquals(packet(old!!, i))
            if (changed && runStart < 0) runStart = i
            if (!changed && runStart >= 0) {
                runs.add(runStart to (i - runStart))
                runStart = -1
            }
        }
        if (runStart >= 0) runs.add(runStart to (count - runStart))

        var sent = 0
        for ((start, n) in runs) {
            val header = channel.exchange(Packets.build(startCmd, Packets.bytes(slot, start, n, PKG)), 800, 3)
            if (header.isEmpty()) throw ProtocolException("書き込みの開始が受け付けられませんでした(パケット $start)")
            for (k in 0 until n) {
                val payload = ByteArray(1 + PKG)
                payload[0] = k.toByte()
                packet(blob, start + k).copyInto(payload, 1)
                val ack = channel.exchange(Packets.build(packCmd, payload), 800, 3)
                if (ack.isEmpty()) throw ProtocolException("パケット ${start + k} が受け付けられませんでした")
                sent++
            }
        }
        sent
    }

    companion object {
        const val PKG = 20
        const val KEEP = 0xFF

        const val CMD_INFO = 1
        const val CMD_NICKNAME = 2
        const val CMD_SETTINGS = 3
        const val CMD_UID = 4
        const val CMD_CHECK_ARCH = 7
        const val CMD_READ_TRANSPORT = 16
        const val CMD_SET_TRANSPORT = 17
        const val CMD_RUMBLE = 18
        const val CMD_SET_FEATURE = 19
        const val CMD_PRECISION = 21
        const val CMD_SENSITIVITY = 22
        const val CMD_SLEEP = 23
        const val CMD_SET_NICKNAME = 24
        const val CMD_RESTART = 29
        const val CMD_STATUS = 161
        const val CMD_APPLY = 162
        const val CMD_READ = 163
        const val CMD_WRITE_START = 164
        const val CMD_WRITE_PACK = 165
        const val CMD_SAVE = 166
        const val CMD_LED_READ = 167
        const val CMD_LED_WRITE_START = 168
        const val CMD_LED_WRITE_PACK = 169
        const val CMD_RESET_ALL = 175
    }
}
