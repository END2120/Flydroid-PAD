package dev.flydroid.pad.proto

import dev.flydroid.pad.put
import dev.flydroid.pad.u
import dev.flydroid.pad.u16
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * コントローラー本体に保存されるプロファイル(840 バイト)。
 *
 * レイアウトは OpenFlydigi の docs/protocol/profiles.md (CC0) と
 * flydigi/mapping.py (MIT, Copyright 2026 Mikalai Kaliaha) を Kotlin に移したもの。
 * ここで解釈しないバイトはそのまま残すので、書き戻しても知らない設定は壊さない。
 *
 *     0..2     プロファイル形式のバージョン (Vader 5 Pro は 770 = v3.2)
 *     13..109  キー表 (32 x 3: 割り当て先, 連射モード, 連射速度)
 *     109..123 スティックのカーブ(元データ)
 *     123..137 トリガーのストローク
 *     137..145 ジャイロ → スティック
 *     145..154 グリップ振動
 *     154..183 トリガー振動モーター
 *     225..227 データバージョン(変更タグ)
 *     770..790 名前 (UTF-16LE)
 *     790..814 スティックの 9 点カーブ(実際にコントローラーが使うもの)
 */
class MappingConfig(source: ByteArray) {
    val blob: ByteArray = source.copyOf()

    fun copy() = MappingConfig(blob)

    private fun u(i: Int) = blob.u(i)
    private fun set(i: Int, v: Int) = blob.put(i, v)

    val protoVersion: Int get() = blob.u16(OFF_PROTO_VERSION)

    var dataVersion: Int
        get() = blob.u16(OFF_DATA_VERSION)
        set(value) {
            set(OFF_DATA_VERSION, value and 0xFF)
            set(OFF_DATA_VERSION + 1, (value shr 8) and 0xFF)
        }

    val hasExtraBlock: Boolean get() = blob.size >= OFF_JOYSTICK_EXTRA + 2 * EXTRA_ENTRY

    // ---- 名前 ------------------------------------------------------------

    var title: String
        get() {
            val raw = blob.copyOfRange(OFF_TITLE, OFF_TITLE + TITLE_BYTES)
            return String(raw, Charsets.UTF_16LE).trimEnd('\u0000', '￿').trim('￿')
        }
        set(value) {
            // 10 文字(UTF-16 の 20 バイト)まで。サロゲートペアの途中で切らない
            val sb = StringBuilder()
            for (ch in value) {
                if (sb.length >= TITLE_BYTES / 2) break
                sb.append(ch)
            }
            if (sb.isNotEmpty() && Character.isHighSurrogate(sb[sb.length - 1])) sb.setLength(sb.length - 1)
            val raw = sb.toString().toByteArray(Charsets.UTF_16LE)
            for (i in 0 until TITLE_BYTES) set(OFF_TITLE + i, if (i < raw.size) raw.u(i) else 0)
        }

    // ---- キー表 ----------------------------------------------------------

    data class KeyMapping(
        /** 割り当て先のキー番号。そのままなら押したキー自身の番号 */
        val target: Int,
        val turboMode: Int,
        val turboFrequency: Int,
    ) {
        val isMacro get() = target == Keys.TARGET_MACRO
        val isKeyboard get() = target == Keys.TARGET_KEYBOARD
    }

    fun mapping(key: Int): KeyMapping {
        val off = OFF_KEY_TABLE + key * KEY_ENTRY
        val target = u(off)
        val mode = u(off + 1)
        val freq = u(off + 2)
        if (target == Keys.TARGET_MACRO) return KeyMapping(Keys.TARGET_MACRO, TURBO_OFF, 0)
        if (freq > 0) return KeyMapping(if (target > Keys.TARGET_MACRO) key else target, mode, freq)
        if (target == Keys.TARGET_KEYBOARD) return KeyMapping(Keys.TARGET_KEYBOARD, TURBO_OFF, 0)
        // キー番号の範囲外は「そのまま」と同じ扱い(ファームウェアも同じ)
        return KeyMapping(if (target > Keys.TARGET_MACRO) key else target, TURBO_OFF, 0)
    }

    /** [target] が null か自分自身なら「そのまま」に戻す。連射は速度 > 0 のときだけ有効 */
    fun setMapping(key: Int, target: Int?, turboMode: Int = TURBO_OFF, frequency: Int = 0) {
        val off = OFF_KEY_TABLE + key * KEY_ENTRY
        var id = target ?: Keys.TARGET_IDENTITY
        if (id == key) id = Keys.TARGET_IDENTITY
        if (frequency > 0) {
            // 連射には実際のキー番号が要る
            if (id == Keys.TARGET_IDENTITY || id == Keys.TARGET_KEYBOARD) id = key
            set(off, id)
            set(off + 1, turboMode)
            set(off + 2, min(255, frequency))
        } else {
            set(off, id)
            set(off + 1, 0)
            set(off + 2, 0)
        }
    }

    fun isRemapped(key: Int): Boolean {
        val m = mapping(key)
        return m.target != key || m.turboFrequency > 0
    }

    // ---- スティック --------------------------------------------------------

    data class Stick(
        val type: Int,
        val center: Int,
        val isStick: Boolean,
        val point1: Pair<Int, Int>,
        val point2: Pair<Int, Int>,
        val bank: List<Int>,
        val circular: Boolean,
        val edge: Int,
    )

    fun stick(side: Int): Stick {
        val base = OFF_JOYSTICK_CURVE + side * CURVE_ENTRY
        val center = u(base + 1)
        val extra = OFF_JOYSTICK_EXTRA + side * EXTRA_ENTRY
        val has = hasExtraBlock
        return Stick(
            type = u(base),
            center = center,
            isStick = center <= BIPOLAR_MAX,
            point1 = u(base + 2) to u(base + 3),
            point2 = u(base + 4) to u(base + 5),
            bank = if (has) (0 until BANK_POINTS).map { u(extra + 1 + it) } else emptyList(),
            circular = has && u(extra + 10) == SHAPE_CIRCULAR,
            edge = if (has) u(extra + 11) else 0,
        )
    }

    /**
     * スティックを編集して、9 点カーブを作り直す。
     * コントローラーが実際に使うのは 9 点カーブだけなので、ここを通さない編集は効かない。
     */
    fun setStick(
        side: Int,
        curveType: Int? = null,
        center: Int? = null,
        edge: Int? = null,
        circular: Boolean? = null,
        point1: Pair<Int, Int>? = null,
        point2: Pair<Int, Int>? = null,
    ) {
        var c = center
        var e = edge
        var p1: Pair<Int, Int>? = point1
        var p2: Pair<Int, Int>? = point2
        if (curveType != null) {
            require(curveType in CURVE_DEFAULT..CURVE_CUSTOM)
            if (curveType != CURVE_CUSTOM) {
                val preset = STICK_PRESETS.getValue(curveType)
                p1 = preset.first
                p2 = preset.second
                if (c == null) c = 0
                if (e == null) e = 0
            }
        }
        // 内側と外側のデッドゾーンは同じストロークを取り合うので、合計 100 まで
        val cur = stick(side)
        if (c != null) {
            val held = if (cur.edge <= BIPOLAR_MAX) cur.edge else 0
            c = min(c.coerceIn(0, BIPOLAR_MAX), BIPOLAR_MAX - held)
        }
        if (e != null) {
            val held = if (cur.isStick) cur.center else 0
            e = min(e.coerceIn(0, BIPOLAR_MAX), BIPOLAR_MAX - held)
        }

        val base = OFF_JOYSTICK_CURVE + side * CURVE_ENTRY
        val extra = OFF_JOYSTICK_EXTRA + side * EXTRA_ENTRY
        fun setType(t: Int) {
            set(base, t)
            if (hasExtraBlock) set(extra, t)
        }
        if (curveType != null) setType(curveType)
        if (c != null) set(base + 1, c)
        p1?.let { set(base + 2, it.first.coerceIn(0, 127)); set(base + 3, it.second.coerceIn(0, 127)) }
        p2?.let { set(base + 4, it.first.coerceIn(0, 127)); set(base + 5, it.second.coerceIn(0, 127)) }
        if (hasExtraBlock) {
            if (circular != null) set(extra + 10, if (circular) SHAPE_CIRCULAR else SHAPE_RECTANGLE)
            if (e != null) set(extra + 11, e)
        }
        // プリセットを選ばずに点を動かしたら「カスタム」になる(Space Station と同じ)
        val curveEdited = c != null || e != null || p1 != null || p2 != null
        if (curveType == null && curveEdited) setType(CURVE_CUSTOM)

        // 円形補正だけを変えたときは、9 点カーブ(自由編集したもの)をそのまま残す
        if (hasExtraBlock && (curveType != null || curveEdited)) {
            val now = stick(side)
            val bank = stickBank(
                center = if (now.isStick) now.center else 0,
                edge = if (now.edge <= BIPOLAR_MAX) now.edge else 0,
                point1 = now.point1,
                point2 = now.point2,
            )
            for (i in 0 until BANK_POINTS) set(extra + 1 + i, bank[i].coerceIn(0, 150))
        }
    }

    /**
     * 9 点カーブを直接書く(自由編集)。コントローラーが実際に使うのはこの 9 点だけ。
     * 値は 0..150 で、50 = 出力なし、150 = 最大。50 未満は「マイナス」で、その区間は出力が出ない。
     * 元データ(109 の折れ線)は変えないので、Space Station では違う形に表示されることがある。
     */
    fun setStickBank(side: Int, bank: List<Int>) {
        require(bank.size == BANK_POINTS) { "9 点ちょうどが必要です" }
        if (!hasExtraBlock) return
        val base = OFF_JOYSTICK_CURVE + side * CURVE_ENTRY
        val extra = OFF_JOYSTICK_EXTRA + side * EXTRA_ENTRY
        set(base, CURVE_CUSTOM)
        set(extra, CURVE_CUSTOM)
        for (i in 0 until BANK_POINTS) set(extra + 1 + i, bank[i].coerceIn(BANK_MIN, BANK_MAX))
    }

    /** 9 点カーブが折れ線(かんたん編集)から作られたものと違うか。Space Station の四捨五入との差 ±1 は同じとみなす */
    fun isFreeCurve(side: Int): Boolean {
        val s = stick(side)
        if (!hasExtraBlock || !s.isStick) return false
        val compiled = stickBank(s.center, if (s.edge <= BIPOLAR_MAX) s.edge else 0, s.point1, s.point2)
        return compiled.indices.any { kotlin.math.abs(compiled[it] - s.bank[it]) > 1 }
    }

    /** 片方のスティックの設定(カーブ・デッドゾーン・円形補正)をもう片方へ写す */
    fun copyStick(from: Int, to: Int) {
        if (from == to) return
        val fb = OFF_JOYSTICK_CURVE + from * CURVE_ENTRY
        val tb = OFF_JOYSTICK_CURVE + to * CURVE_ENTRY
        for (i in 0 until CURVE_ENTRY) set(tb + i, u(fb + i))
        if (hasExtraBlock) {
            val fe = OFF_JOYSTICK_EXTRA + from * EXTRA_ENTRY
            val te = OFF_JOYSTICK_EXTRA + to * EXTRA_ENTRY
            for (i in 0 until EXTRA_ENTRY) set(te + i, u(fe + i))
        }
    }

    // ---- トリガーのストローク ------------------------------------------------

    data class TriggerTravel(val start: Int, val end: Int)

    fun triggerTravel(side: Int): TriggerTravel {
        val base = OFF_TRIGGER_CURVE + side * CURVE_ENTRY
        return TriggerTravel(u(base + 1), u(base + 6))
    }

    /** 反応し始める位置と、最大になる位置 (0..255)。制御点も同じ値に合わせる */
    fun setTriggerTravel(side: Int, start: Int, end: Int) {
        val base = OFF_TRIGGER_CURVE + side * CURVE_ENTRY
        val lo = min(start, end).coerceIn(0, 255)
        val hi = max(start, end).coerceIn(0, 255)
        set(base + 1, lo)
        set(base + 6, hi)
        set(base + 2, lo); set(base + 3, lo)
        set(base + 4, hi); set(base + 5, hi)
    }

    // ---- ジャイロ → スティック ------------------------------------------------

    data class Motion(
        val target: Int,
        val enableType: Int,
        val key1: Int,
        val key2: Int,
        val sensitivity: Int,
        val deadZone: Int,
        val useMode: Int,
    )

    fun motion(): Motion {
        val b = OFF_MOTION
        return Motion(
            target = u(b),
            enableType = u(b + 2),
            key1 = u(b + 1),
            key2 = u(b + 7),
            sensitivity = max(u(b + 4), u(b + 5)),
            deadZone = u(b + 3),
            useMode = u(b + 6),
        )
    }

    /** Space Station の保存処理と同じ規則で書く */
    fun setMotion(target: Int? = null, enableType: Int? = null, key: Int? = null, sensitivity: Int? = null, deadZone: Int? = null) {
        val b = OFF_MOTION
        if (target != null) {
            set(b, target)
            when (target) {
                MOTION_LEFT_STICK -> set(b + 6, MOTION_RACER)
                MOTION_RIGHT_STICK -> set(b + 6, MOTION_FPS)
            }
        }
        if (enableType != null) set(b + 2, enableType)
        if (key != null) {
            set(b + 1, key)
            // 2つ目の有効化キー。工場出荷時は 0 (十字↑) が入っていて、残すと↑でも
            // ジャイロが有効になってしまう(OpenFlydigi の計測)ので「なし」にする
            set(b + 7, MOTION_KEY_NONE)
        }
        if (sensitivity != null) {
            val v = sensitivity.coerceIn(0, 100)
            set(b + 4, v); set(b + 5, v)
        }
        if (deadZone != null) set(b + 3, deadZone.coerceIn(0, 100))
    }

    // ---- グリップ振動 ------------------------------------------------------

    data class Vibration(val enabled: Boolean, val minimum: Int, val maximum: Int, val scale: Int)

    var vibrationEnabled: Boolean
        get() = u(OFF_GRIP_VIBRATION) == ENABLED
        set(value) = set(OFF_GRIP_VIBRATION, if (value) ENABLED else DISABLED)

    fun vibration(side: Int): Vibration {
        val b = OFF_GRIP_VIBRATION + 1 + side * 4
        return Vibration(u(b) == ENABLED, u(b + 1), u(b + 2), u(b + 3))
    }

    fun setVibration(side: Int, enabled: Boolean? = null, minimum: Int? = null, maximum: Int? = null) {
        val b = OFF_GRIP_VIBRATION + 1 + side * 4
        if (enabled != null) set(b, if (enabled) ENABLED else DISABLED)
        if (minimum != null) set(b + 1, minimum.coerceIn(0, 255))
        if (maximum != null) set(b + 2, maximum.coerceIn(0, 255))
        if (u(b + 1) > u(b + 2)) {
            val t = u(b + 1)
            set(b + 1, u(b + 2))
            set(b + 2, t)
        }
    }

    // ---- トリガー振動モーター (Vader シリーズ) -------------------------------------

    data class TriggerMotor(val enabled: Boolean, val minimum: Int, val maximum: Int, val block: Int, val scale: Int)

    fun triggerMotor(side: Int): TriggerMotor {
        val b = OFF_TRIGGER_MOTOR + 1 + side * 14
        return TriggerMotor(u(OFF_TRIGGER_MOTOR) == ENABLED, u(b + 1), u(b + 2), u(b + 3), u(b + 5))
    }

    /** 有効/無効は左右共通の1バイト。Space Station は 0 = 有効、1 = 無効で書く */
    fun setTriggerMotor(side: Int, enabled: Boolean? = null, minimum: Int? = null, maximum: Int? = null, block: Int? = null, scale: Int? = null) {
        val b = OFF_TRIGGER_MOTOR + 1 + side * 14
        if (enabled != null) set(OFF_TRIGGER_MOTOR, if (enabled) ENABLED else 1)
        if (minimum != null) set(b + 1, minimum.coerceIn(0, 255))
        if (maximum != null) set(b + 2, maximum.coerceIn(0, 255))
        if (block != null) set(b + 3, block.coerceIn(0, 255))
        if (scale != null) set(b + 5, scale.coerceIn(1, 100))
        if (u(b + 1) > u(b + 2)) {
            val t = u(b + 1)
            set(b + 1, u(b + 2))
            set(b + 2, t)
        }
    }

    fun sameAs(other: MappingConfig?): Boolean = other != null && blob.contentEquals(other.blob)

    companion object {
        const val SIZE = 840
        const val PACKETS = 42

        const val OFF_PROTO_VERSION = 0
        const val OFF_KEY_TABLE = 13
        const val OFF_JOYSTICK_CURVE = 109
        const val OFF_TRIGGER_CURVE = 123
        const val OFF_MOTION = 137
        const val OFF_GRIP_VIBRATION = 145
        const val OFF_TRIGGER_MOTOR = 154
        const val OFF_DATA_VERSION = 225
        const val OFF_TITLE = 770
        const val OFF_JOYSTICK_EXTRA = 790
        const val TITLE_BYTES = 20

        const val KEY_ENTRY = 3
        const val CURVE_ENTRY = 7
        const val EXTRA_ENTRY = 12
        const val BANK_POINTS = 9
        const val BANK_MIN = 0
        const val BANK_ZERO = 50
        const val BANK_MAX = 150
        const val BIPOLAR_MAX = 100

        const val ENABLED = 0
        const val DISABLED = 0xFF

        const val TURBO_OFF = 0
        const val TURBO_WHILE_HELD = 1
        const val TURBO_TOGGLE = 2
        const val TURBO_MAX_HZ = 40

        const val CURVE_DEFAULT = 0
        const val CURVE_QUICK = 1
        const val CURVE_SLOW = 2
        const val CURVE_CUSTOM = 3

        const val SHAPE_RECTANGLE = 0
        const val SHAPE_CIRCULAR = 1

        const val MOTION_OFF = 0
        const val MOTION_LEFT_STICK = 1
        const val MOTION_RIGHT_STICK = 2
        const val MOTION_MOUSE = 3
        const val MOTION_CLICK = 0
        const val MOTION_PRESS = 1
        const val MOTION_FPS = 0
        const val MOTION_RACER = 1
        const val MOTION_KEY_NONE = 255

        val STICK_PRESETS: Map<Int, Pair<Pair<Int, Int>, Pair<Int, Int>>> = mapOf(
            CURVE_DEFAULT to ((63 to 63) to (127 to 127)),
            CURVE_QUICK to ((64 to 96) to (127 to 127)),
            CURVE_SLOW to ((64 to 32) to (127 to 127)),
        )

        /** 新しい変更タグ。0xFFFF(未使用の印)と今の値は避ける */
        fun nextDataVersion(current: Int?): Int {
            while (true) {
                val v = Random.nextInt(0, 0xFFFF)
                if (v != current) return v
            }
        }

        /** スティックのカーブ(4 点の折れ線、% 単位) */
        fun stickNodes(center: Int, edge: Int, point1: Pair<Int, Int>, point2: Pair<Int, Int>): List<Pair<Double, Double>> {
            val start = if (center > 0) center.toDouble() to 0.0 else 0.0 to (-center).toDouble()
            val end = if (edge > 0) (100 - edge).toDouble() to 100.0 else 100.0 to (100 + edge).toDouble()
            val scale = 100.0 / 127.0
            val span = end.first - start.first
            if (span <= 0) return listOf(start, end)
            fun interior(p: Pair<Int, Int>) = (start.first + span * (p.first * scale) / 100.0) to (p.second * scale)
            return listOf(start, interior(point1), interior(point2), end)
        }

        private fun along(nodes: List<Pair<Double, Double>>, x: Double): Double {
            for (i in 0 until nodes.size - 1) {
                val (x0, y0) = nodes[i]
                val (x1, y1) = nodes[i + 1]
                if (x <= x1 || i == nodes.size - 2) {
                    if (x0 == x1) return if (x < x0) y0 else y1
                    return y0 + (y1 - y0) * (x - x0) / (x1 - x0)
                }
            }
            return nodes.last().second
        }

        /** 形の関数 f(入力 0..1) = 出力 0..1 から 9 点カーブを作る(自由編集のひな形) */
        fun bankFromShape(f: (Double) -> Double): List<Int> = (0 until BANK_POINTS).map { i ->
            val x = i.toDouble() / (BANK_POINTS - 1)
            (f(x) * 100.0 + 1e-9).coerceIn(-50.0, 100.0).toInt() + BANK_ZERO
        }

        /** 9 点に標本化して 50 を足す(50 = 出力なし、150 = 最大)。四捨五入ではなく切り捨て */
        fun stickBank(center: Int, edge: Int, point1: Pair<Int, Int>, point2: Pair<Int, Int>): List<Int> {
            val nodes = stickNodes(center, edge, point1, point2)
            return (0 until BANK_POINTS).map { i ->
                val v = along(nodes, 100.0 * i / (BANK_POINTS - 1))
                v.coerceIn(-50.0, 100.0).toInt() + 50
            }
        }
    }
}
