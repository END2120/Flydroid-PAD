package dev.flydroid.pad.proto

/**
 * Flydigi のキー番号(ControllerKey)。プロファイルのキー表はこの番号で並んでいて、
 * 割り当て先もこの番号で書く。
 */
object Keys {
    const val UP = 0
    const val RIGHT = 1
    const val DOWN = 2
    const val LEFT = 3
    const val A = 4
    const val B = 5
    const val SELECT = 6
    const val X = 7
    const val Y = 8
    const val START = 9
    const val LB = 10
    const val RB = 11
    const val LT = 12
    const val RT = 13
    const val L3 = 14
    const val R3 = 15
    const val C = 16
    const val Z = 17
    const val M1 = 18
    const val M2 = 19
    const val M3 = 20
    const val M4 = 21
    const val M5 = 22
    const val M6 = 23
    const val FN = 24
    const val TURBO = 25
    const val HOME = 27
    const val BACK = 28

    /** キー表の特別な値 */
    const val TARGET_IDENTITY = 255
    const val TARGET_MACRO = 32
    const val TARGET_KEYBOARD = 254

    /** Vader 5 Pro のボタン(表示順)。LM/RM はキー表では M5/M6 の位置 */
    val VADER5 = listOf(
        A, B, X, Y,
        UP, DOWN, LEFT, RIGHT,
        LB, RB, C, Z, LT, RT,
        L3, R3,
        SELECT, START, HOME,
        M1, M2, M3, M4, M5, M6,
    )

    /** 割り当て先にできるキー。背面ボタンなどは Xbox の信号に無いので、割り当て元にしかできない */
    val TARGETS = listOf(
        A, B, X, Y,
        UP, DOWN, LEFT, RIGHT,
        LB, RB, LT, RT,
        L3, R3,
        SELECT, START, HOME,
    )

    /** ジャイロの有効化キーに使えるもの */
    val GYRO_KEYS = listOf(LT, RT, LB, RB, A, B, X, Y, L3, R3, C, Z, M1, M2, M3, M4, M5, M6, UP, DOWN, LEFT, RIGHT)

    fun label(id: Int): String = when (id) {
        UP -> "十字 ↑"
        RIGHT -> "十字 →"
        DOWN -> "十字 ↓"
        LEFT -> "十字 ←"
        A -> "A"
        B -> "B"
        SELECT -> "ビュー (Select)"
        X -> "X"
        Y -> "Y"
        START -> "メニュー (Start)"
        LB -> "LB"
        RB -> "RB"
        LT -> "LT"
        RT -> "RT"
        L3 -> "L3 (左スティック押し込み)"
        R3 -> "R3 (右スティック押し込み)"
        C -> "C"
        Z -> "Z"
        M1 -> "M1 (背面)"
        M2 -> "M2 (背面)"
        M3 -> "M3 (背面)"
        M4 -> "M4 (背面)"
        M5 -> "LM (左ミニ肩)"
        M6 -> "RM (右ミニ肩)"
        FN -> "Fn"
        TURBO -> "連射"
        HOME -> "ホーム"
        BACK -> "戻る"
        TARGET_IDENTITY -> "そのまま"
        TARGET_MACRO -> "マクロ"
        TARGET_KEYBOARD -> "キーボード/マウス"
        else -> "キー$id"
    }

    /** 短い表示名(一覧用) */
    fun short(id: Int): String = when (id) {
        UP -> "↑"
        RIGHT -> "→"
        DOWN -> "↓"
        LEFT -> "←"
        SELECT -> "View"
        START -> "Menu"
        L3 -> "L3"
        R3 -> "R3"
        M5 -> "LM"
        M6 -> "RM"
        M1 -> "M1"
        M2 -> "M2"
        M3 -> "M3"
        M4 -> "M4"
        HOME -> "Home"
        else -> label(id)
    }
}
