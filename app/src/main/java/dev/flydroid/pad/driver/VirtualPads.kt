package dev.flydroid.pad.driver

import android.os.SystemClock
import kotlin.math.roundToInt

/** 仮想ゲームパッドの種類 */
enum class VirtualKind(val label: String, val detail: String) {
    XBOX360(
        "Xbox 360 互換",
        "多くのゲームがそのまま対応。Xbox のボタン表示になります。振動は伝わりません。",
    ),
    GENERIC(
        "汎用ゲームパッド",
        "C/Z・背面ボタン・LM/RM も別のボタンとして送れます(エミュレーター向け)。振動は伝わりません。",
    ),
    DUALSENSE(
        "DualSense 互換",
        "ゲームからの振動とジャイロが使えます。PlayStation のボタン表示になります。",
    ),
}

/**
 * /dev/uhid で作る仮想デバイスの定義と、入力レポートの組み立て。
 *
 * XBOX360 / GENERIC は Linux の hid-generic で読まれる自作のディスクリプタ。
 * ボタンの順番は hid-input が BTN_A, BTN_B, BTN_C, BTN_X, BTN_Y, BTN_Z, BTN_TL, ... と
 * 割り当てる順に合わせてあり、Android のキー配置ファイルでそのままゲームパッドのボタンになる。
 *
 * DUALSENSE は本物の DualSense のディスクリプタと機能レポートを返し、
 * Linux の hid-playstation ドライバーに振動・モーションセンサーを用意させる。
 * データは OpenFlydigi の flydigi/ds5_usb.py, ds5.py (MIT) より。
 */
class VirtualPad(val kind: VirtualKind, private val sendExtras: Boolean) {

    val name: String
    val bus = BUS_USB
    val vendor: Int
    val product: Int
    val version: Int
    val descriptor: ByteArray
    val features: ByteArray

    init {
        when (kind) {
            VirtualKind.XBOX360 -> {
                name = "Xbox 360 Controller (Flydroid)"
                vendor = 0x045E
                product = 0x028E
                version = 0x0114
                descriptor = hex(XBOX_DESCRIPTOR)
                features = ByteArray(0)
            }
            VirtualKind.GENERIC -> {
                name = "Flydigi Vader 5 Pro (Flydroid)"
                vendor = 0x37D7
                product = 0x2401
                version = 0x0001
                descriptor = hex(GENERIC_DESCRIPTOR)
                features = ByteArray(0)
            }
            VirtualKind.DUALSENSE -> {
                name = "Sony Interactive Entertainment DualSense Wireless Controller"
                vendor = 0x054C
                product = 0x0CE6
                version = 0x0100
                descriptor = hex(DS_DESCRIPTOR)
                features = packFeatures(
                    0x05 to hex(DS_FEATURE_05),
                    0x09 to hex(DS_FEATURE_09),
                    0x20 to hex(DS_FEATURE_20),
                )
            }
        }
    }

    val hasMotion get() = kind == VirtualKind.DUALSENSE

    // ---- 入力レポート ---------------------------------------------------------

    private var seq = 0
    private var lastNanos = 0L
    private var timestamp = 0L

    fun report(s: PadState, m: Motion?): ByteArray = when (kind) {
        VirtualKind.XBOX360 -> hidReport(s, extras = false, triggersAsZ = true)
        VirtualKind.GENERIC -> hidReport(s, extras = sendExtras, triggersAsZ = false)
        VirtualKind.DUALSENSE -> dualSense(s, m)
    }

    private fun hidReport(s: PadState, extras: Boolean, triggersAsZ: Boolean): ByteArray {
        var bits = 0
        fun bit(on: Boolean, index: Int) {
            if (on) bits = bits or (1 shl index)
        }
        bit(s.has(PadState.A), 0)
        bit(s.has(PadState.B), 1)
        bit(s.has(PadState.X), 3)
        bit(s.has(PadState.Y), 4)
        bit(s.has(PadState.LB), 6)
        bit(s.has(PadState.RB), 7)
        bit(s.has(PadState.BACK), 10)
        bit(s.has(PadState.START), 11)
        bit(s.has(PadState.HOME), 12)
        bit(s.has(PadState.L3), 13)
        bit(s.has(PadState.R3), 14)
        if (extras) {
            bit(s.has(PadState.C), 2)
            bit(s.has(PadState.Z), 5)
            bit(s.has(PadState.M1), 16)
            bit(s.has(PadState.M2), 17)
            bit(s.has(PadState.M3), 18)
            bit(s.has(PadState.M4), 19)
            bit(s.has(PadState.LM), 20)
            bit(s.has(PadState.RM), 21)
            bit(s.has(PadState.O), 22)
        }
        val r: ByteArray
        var o: Int
        if (triggersAsZ) {
            r = ByteArray(13)
            r[0] = bits.toByte(); r[1] = (bits shr 8).toByte()
            r[2] = hat(s).toByte()
            o = 3
        } else {
            r = ByteArray(14)
            r[0] = bits.toByte(); r[1] = (bits shr 8).toByte(); r[2] = (bits shr 16).toByte()
            r[3] = hat(s).toByte()
            o = 4
        }
        fun put16(v: Int) {
            val c = v.coerceIn(-32767, 32767)
            r[o++] = c.toByte()
            r[o++] = (c shr 8).toByte()
        }
        // HID の Y は下がプラス
        put16(s.lx); put16(-s.ly); put16(s.rx); put16(-s.ry)
        r[o++] = s.lt.toByte()
        r[o] = s.rt.toByte()
        return r
    }

    private fun hat(s: PadState): Int {
        val up = s.has(PadState.UP)
        val down = s.has(PadState.DOWN)
        val left = s.has(PadState.LEFT)
        val right = s.has(PadState.RIGHT)
        return when {
            up && right -> 1
            down && right -> 3
            down && left -> 5
            up && left -> 7
            up -> 0
            right -> 2
            down -> 4
            left -> 6
            else -> 8
        }
    }

    private fun dualSense(s: PadState, m: Motion?): ByteArray {
        val r = ByteArray(64)
        r[0] = 0x01
        r[1] = axis8(s.lx).toByte()
        r[2] = axis8(-s.ly).toByte()
        r[3] = axis8(s.rx).toByte()
        r[4] = axis8(-s.ry).toByte()
        r[5] = s.lt.toByte()
        r[6] = s.rt.toByte()
        r[7] = seq.toByte()
        seq = (seq + 1) and 0xFF
        var b0 = hat(s)
        if (s.has(PadState.X)) b0 = b0 or 0x10 // □
        if (s.has(PadState.A)) b0 = b0 or 0x20 // ×
        if (s.has(PadState.B)) b0 = b0 or 0x40 // ○
        if (s.has(PadState.Y)) b0 = b0 or 0x80 // △
        var b1 = 0
        if (s.has(PadState.LB)) b1 = b1 or 0x01
        if (s.has(PadState.RB)) b1 = b1 or 0x02
        if (s.lt > 30) b1 = b1 or 0x04
        if (s.rt > 30) b1 = b1 or 0x08
        if (s.has(PadState.BACK)) b1 = b1 or 0x10
        if (s.has(PadState.START)) b1 = b1 or 0x20
        if (s.has(PadState.L3)) b1 = b1 or 0x40
        if (s.has(PadState.R3)) b1 = b1 or 0x80
        var b2 = 0
        if (s.has(PadState.HOME)) b2 = b2 or 0x01
        if (s.has(PadState.O)) b2 = b2 or 0x02 // 丸ボタン → タッチパッドの押し込み
        r[8] = b0.toByte()
        r[9] = b1.toByte()
        r[10] = b2.toByte()
        if (m != null) {
            // SDL の Vader 5 Pro の座標の取り方(ジャイロ: 17, 21, -19 / 加速度: 23, 27, -25)を
            // DualSense の向きに合わせ、目盛りを換算する
            put16(r, 16, (m.gx * GYRO_SCALE).roundToInt())
            put16(r, 18, (m.gz * GYRO_SCALE).roundToInt())
            put16(r, 20, (-m.gy * GYRO_SCALE).roundToInt())
            put16(r, 22, (m.ax * ACCEL_SCALE).roundToInt())
            put16(r, 24, (m.az * ACCEL_SCALE).roundToInt())
            put16(r, 26, (-m.ay * ACCEL_SCALE).roundToInt())
        } else {
            // 置いた状態(重力が Y 方向)
            put16(r, 24, 8197)
        }
        // センサーの時刻(0.33µs 単位)。0 のままだとモーションが止まっているように扱われる
        val now = SystemClock.elapsedRealtimeNanos()
        if (lastNanos != 0L) timestamp += (now - lastNanos) * 3 / 1000
        lastNanos = now
        val t = timestamp
        r[28] = t.toByte(); r[29] = (t shr 8).toByte(); r[30] = (t shr 16).toByte(); r[31] = (t shr 24).toByte()
        r[33] = 0x80.toByte() // タッチなし
        r[37] = 0x80.toByte()
        r[53] = 0x2A // 充電済み・満充電
        r[54] = 0x0C
        return r
    }

    private fun axis8(v: Int): Int = ((v.coerceIn(-32768, 32767) + 32768) shr 8).coerceIn(0, 255)

    private fun put16(r: ByteArray, at: Int, v: Int) {
        val c = v.coerceIn(-32768, 32767)
        r[at] = c.toByte()
        r[at + 1] = (c shr 8).toByte()
    }

    companion object {
        const val BUS_USB = 0x03

        // Vader 5 Pro: ジャイロ ±2000°/s (1 = 0.061°/s)、加速度 4096 = 1G。
        // 下の較正値 0x05 では、ジャイロは 1080/17700 = 0.061°/s、加速度は約 8197 = 1G になる
        private const val GYRO_SCALE = 1.0
        private const val ACCEL_SCALE = 8197.0 / 4096.0

        /** hid-playstation が送ってくる出力レポートから振動の強さを取り出す (強, 弱) */
        fun dualSenseRumble(data: ByteArray): Pair<Int, Int>? {
            if (data.isEmpty()) return null
            val base = when (data[0].toInt() and 0xFF) {
                0x02 -> 1
                0x31 -> 2
                else -> return null
            }
            if (data.size < base + 4) return null
            val flag0 = data[base].toInt() and 0xFF
            val flag2 = if (data.size > base + 38) data[base + 38].toInt() and 0xFF else 0
            if (flag0 and 0x03 == 0 && flag2 and 0x04 == 0) return null
            val right = data[base + 2].toInt() and 0xFF
            val left = data[base + 3].toInt() and 0xFF
            return left to right
        }

        private fun packFeatures(vararg reports: Pair<Int, ByteArray>): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            for ((id, data) in reports) {
                out.write(id)
                out.write(data.size and 0xFF)
                out.write((data.size shr 8) and 0xFF)
                out.write(data)
            }
            return out.toByteArray()
        }

        private fun hex(s: String): ByteArray {
            val clean = s.filter { !it.isWhitespace() }
            return ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }

        // ボタン 15 個 (BTN_A..BTN_THUMBR)、ハット、スティック X/Y/Rx/Ry (16bit)、トリガー Z/Rz (8bit)。
        // Android の Vendor_045e_Product_028e.kl で Z/Rz がトリガー、Rx/Ry が右スティックになる
        private const val XBOX_DESCRIPTOR = """
            05 01 09 05 a1 01
              05 09 19 01 29 0f 15 00 25 01 75 01 95 0f 81 02
              75 01 95 01 81 03
              05 01 09 39 15 00 25 07 35 00 46 3b 01 65 14 75 04 95 01 81 42
              65 00 35 00 45 00 75 04 95 01 81 03
              05 01 09 30 09 31 09 33 09 34 16 01 80 26 ff 7f 75 10 95 04 81 02
              09 32 09 35 15 00 26 ff 00 75 08 95 02 81 02
            c0
        """

        // ボタン 23 個(16 番目は未使用、17〜23 は BTN_TRIGGER_HAPPY1..7 = Android の BUTTON_1..7)、
        // ハット、スティック X/Y/Z/Rz (16bit)、トリガーはブレーキ/アクセル (8bit)
        private const val GENERIC_DESCRIPTOR = """
            05 01 09 05 a1 01
              05 09 19 01 29 17 15 00 25 01 75 01 95 17 81 02
              75 01 95 01 81 03
              05 01 09 39 15 00 25 07 35 00 46 3b 01 65 14 75 04 95 01 81 42
              65 00 35 00 45 00 75 04 95 01 81 03
              05 01 09 30 09 31 09 32 09 35 16 01 80 26 ff 7f 75 10 95 04 81 02
              05 02 09 c5 09 c4 15 00 26 ff 00 75 08 95 02 81 02
            c0
        """

        private const val DS_DESCRIPTOR =
            "05010905a1018501093009310932093509330934150026ff0075089506810206" +
            "00ff09209501810205010939150025073500463b016514750495018142650005" +
            "091901290f150025017501950f81020600ff0921950d81020600ff0922150026" +
            "ff0075089534810285020923952f9102850509339528b10285080934952fb102" +
            "850909249513b102850a0925951ab102850b09419529b102850c09429529b102" +
            "85200926953fb102852109279504b10285220940953fb10285800928953fb102" +
            "85810929953fb1028582092a9509b1028583092b953fb1028584092c953fb102" +
            "8585092d9502b10285a0092e9501b10285e0092f953fb10285f00930953fb102" +
            "85f10931953fb10285f20932950fb10285f40935953fb10285f509369503b102" +
            "c0"

        private const val DS_FEATURE_05 =
            "00000a00000092226edd8a228add8a2276dd1c021c020320f8dfe51fe7dff21fe4df0a0000000000"
        private const val DS_FEATURE_09 = "74e7d63a53350825001e00ee74d0bc00000000"
        private const val DS_FEATURE_20 =
            "4a756c202034203230323531303a33383a343003000b00110800002a00100101" +
            "48020000000000000000003006000001000300101003000600000000000000"
    }
}
