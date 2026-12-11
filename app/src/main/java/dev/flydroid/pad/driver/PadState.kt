package dev.flydroid.pad.driver

import dev.flydroid.pad.s16
import dev.flydroid.pad.u

/** コントローラーの入力。スティックは Xbox と同じく -32768..32767(Y は上がプラス) */
data class PadState(
    val buttons: Int = 0,
    val lx: Int = 0,
    val ly: Int = 0,
    val rx: Int = 0,
    val ry: Int = 0,
    val lt: Int = 0,
    val rt: Int = 0,
) {
    fun has(bit: Int) = buttons and bit != 0

    companion object {
        const val A = 1 shl 0
        const val B = 1 shl 1
        const val X = 1 shl 2
        const val Y = 1 shl 3
        const val LB = 1 shl 4
        const val RB = 1 shl 5
        const val BACK = 1 shl 6
        const val START = 1 shl 7
        const val HOME = 1 shl 8
        const val L3 = 1 shl 9
        const val R3 = 1 shl 10
        const val UP = 1 shl 11
        const val DOWN = 1 shl 12
        const val LEFT = 1 shl 13
        const val RIGHT = 1 shl 14
        // 拡張ボタン(Xbox の信号には無いもの)
        const val C = 1 shl 15
        const val Z = 1 shl 16
        const val M1 = 1 shl 17
        const val M2 = 1 shl 18
        const val M3 = 1 shl 19
        const val M4 = 1 shl 20
        const val LM = 1 shl 21
        const val RM = 1 shl 22
        const val O = 1 shl 23

        const val EXTRA_MASK = C or Z or M1 or M2 or M3 or M4 or LM or RM or O

        val NAMES = listOf(
            A to "A", B to "B", X to "X", Y to "Y", LB to "LB", RB to "RB",
            BACK to "View", START to "Menu", HOME to "Home", L3 to "L3", R3 to "R3",
            UP to "↑", DOWN to "↓", LEFT to "←", RIGHT to "→",
            C to "C", Z to "Z", M1 to "M1", M2 to "M2", M3 to "M3", M4 to "M4", LM to "LM", RM to "RM", O to "O",
        )

        /**
         * Xbox 360 形式の入力レポート(20 バイト)。
         *   [0] 0x00  [1] 0x14  [2] 十字/Start/Back/L3/R3  [3] LB/RB/Home/A/B/X/Y
         *   [4] LT  [5] RT  [6..13] スティック  [14] C/Z/M1-M4/LM/RM  [15] O/Home
         * [14],[15] は flydigi-vader5 が調べた Flydigi 独自の拡張。
         */
        fun fromXInput(d: ByteArray, n: Int): PadState? {
            if (n < 14 || d.u(0) != 0x00 || d.u(1) < 0x0E) return null
            val misc = d.u(2)
            val btn = d.u(3)
            var b = 0
            if (misc and 0x01 != 0) b = b or UP
            if (misc and 0x02 != 0) b = b or DOWN
            if (misc and 0x04 != 0) b = b or LEFT
            if (misc and 0x08 != 0) b = b or RIGHT
            if (misc and 0x10 != 0) b = b or START
            if (misc and 0x20 != 0) b = b or BACK
            if (misc and 0x40 != 0) b = b or L3
            if (misc and 0x80 != 0) b = b or R3
            if (btn and 0x01 != 0) b = b or LB
            if (btn and 0x02 != 0) b = b or RB
            if (btn and 0x0C != 0) b = b or HOME
            if (btn and 0x10 != 0) b = b or A
            if (btn and 0x20 != 0) b = b or B
            if (btn and 0x40 != 0) b = b or X
            if (btn and 0x80 != 0) b = b or Y
            if (n >= 16) {
                val e1 = d.u(14)
                val e2 = d.u(15)
                if (e1 and 0x01 != 0) b = b or C
                if (e1 and 0x02 != 0) b = b or Z
                if (e1 and 0x04 != 0) b = b or M1
                if (e1 and 0x08 != 0) b = b or M2
                if (e1 and 0x10 != 0) b = b or M3
                if (e1 and 0x20 != 0) b = b or M4
                if (e1 and 0x40 != 0) b = b or LM
                if (e1 and 0x80 != 0) b = b or RM
                if (e2 and 0x01 != 0) b = b or O
            }
            return PadState(
                buttons = b,
                lx = d.s16(6), ly = d.s16(8), rx = d.s16(10), ry = d.s16(12),
                lt = d.u(4), rt = d.u(5),
            )
        }
    }
}

/** 設定用インターフェースから届くジャイロ・加速度(5A A5 EF ...) */
data class Motion(val gx: Int, val gy: Int, val gz: Int, val ax: Int, val ay: Int, val az: Int) {
    companion object {
        /** SDL の Vader 5 Pro の読み方: ジャイロ 17/19/21、加速度 23/25/27 */
        fun fromVendor(d: ByteArray): Motion? {
            if (d.size < 29) return null
            return Motion(d.s16(17), d.s16(19), d.s16(21), d.s16(23), d.s16(25), d.s16(27))
        }
    }
}
