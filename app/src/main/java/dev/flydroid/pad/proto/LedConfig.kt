package dev.flydroid.pad.proto

import dev.flydroid.pad.put
import dev.flydroid.pad.u
import kotlin.math.abs

/**
 * ライトの設定(プロファイルごと)。
 *
 * コントローラーにはアニメーションを作る機能がなく、保存されたフレームを順に再生するだけ。
 * なので「呼吸」「流れる」などはここでフレームを計算して書き込む。
 * レイアウトと各効果の作り方は OpenFlydigi の flydigi/lighting.py (MIT) を移したもの。
 *
 *     0..2   バージョン       3,4 ループ開始/終了フレーム   5 1コマの長さ(大きいほど遅い)
 *     6      明るさ 0..100   7 LED の数                    8 効果の番号(記録用)
 *     9      振動に合わせて光る  20..  フレーム (LED数 x 3 バイト RGB)
 */
class LedConfig(source: ByteArray) {
    val blob: ByteArray = source.copyOf()

    fun copy() = LedConfig(blob)

    private fun u(i: Int) = blob.u(i)
    private fun set(i: Int, v: Int) = blob.put(i, v)

    val valid: Boolean get() = blob.size > OFF_FRAMES && frames > 0

    var brightness: Int
        get() = u(OFF_BRIGHTNESS)
        set(value) = set(OFF_BRIGHTNESS, value.coerceIn(0, 100))

    var mode: Int
        get() = u(OFF_MODE)
        set(value) = set(OFF_MODE, value.coerceIn(0, 255))

    var gripSync: Boolean
        get() = u(OFF_GRIP_SYNC) == 1
        set(value) = set(OFF_GRIP_SYNC, if (value) 1 else 0)

    /** 1コマの長さ。大きいほどゆっくり */
    var cycleTime: Int
        get() = u(OFF_CYCLE)
        set(value) = set(OFF_CYCLE, value.coerceIn(1, 255))

    val ledsPerFrame: Int get() = u(OFF_LED_COUNT).let { if (it == 0) 10 else it }

    val frames: Int get() = maxOf(0, (blob.size - OFF_FRAMES) / (3 * ledsPerFrame))

    private fun offset(frame: Int, led: Int) = OFF_FRAMES + (frame * ledsPerFrame + led) * 3

    fun led(frame: Int, led: Int): Int {
        val o = offset(frame, led)
        return (u(o) shl 16) or (u(o + 1) shl 8) or u(o + 2)
    }

    fun setLed(frame: Int, led: Int, rgb: Int) {
        val o = offset(frame, led)
        if (o + 2 >= blob.size) return
        set(o, (rgb shr 16) and 0xFF)
        set(o + 1, (rgb shr 8) and 0xFF)
        set(o + 2, rgb and 0xFF)
    }

    fun frameColors(frame: Int): List<Int> = (0 until ledsPerFrame).map { led(frame, it) }

    private fun loopAll() {
        set(OFF_LOOP_START, 0)
        set(OFF_LOOP_END, maxOf(0, frames - 1))
    }

    /** よく使う色を代表として1つ返す(UI の初期値用) */
    fun dominantColor(): Int {
        for (f in 0 until frames) for (l in 0 until ledsPerFrame) {
            val c = led(f, l)
            if (c != 0) return c
        }
        return DEFAULT_COLOR
    }

    fun apply(effect: Int, colors: List<Int>) {
        val cs = colors.ifEmpty { listOf(DEFAULT_COLOR) }
        when (effect) {
            EFFECT_OFF -> setSolid(0)
            EFFECT_SOLID -> setSolid(cs[0])
            EFFECT_BREATH -> setBreath(cs)
            EFFECT_FLOW -> setFlow(cs)
            EFFECT_RAINBOW -> setFlow((0 until 6).map { hue(it / 6.0) })
            EFFECT_MULTI -> setStaticMulti(cs)
            EFFECT_FLASH -> setFlash(cs)
            else -> return
        }
        mode = effect
    }

    private fun setSolid(rgb: Int) {
        for (f in 0 until frames) for (l in 0 until ledsPerFrame) setLed(f, l, rgb)
        loopAll()
    }

    private fun setBreath(colors: List<Int>) {
        for (f in 0 until frames) {
            val position = f.toDouble() / maxOf(1, frames)
            val level = 1.0 - abs(2.0 * position - 1.0)
            val color = colors[(position * colors.size).toInt() % colors.size]
            val faded = scale(color, level)
            for (l in 0 until ledsPerFrame) setLed(f, l, faded)
        }
        loopAll()
    }

    private fun setFlow(colors: List<Int>) {
        val leds = ledsPerFrame
        for (f in 0 until frames) for (l in 0 until leds) {
            val position = (l.toDouble() / leds + f.toDouble() / maxOf(1, frames)) % 1.0
            setLed(f, l, sample(colors, position))
        }
        loopAll()
    }

    private fun setStaticMulti(colors: List<Int>) {
        val leds = ledsPerFrame
        for (f in 0 until frames) for (l in 0 until leds) setLed(f, l, sample(colors, l.toDouble() / leds))
        loopAll()
    }

    private fun setFlash(colors: List<Int>) {
        for (f in 0 until frames) {
            val lit = f % 2 == 0
            val color = if (lit) colors[(f / 2) % colors.size] else 0
            for (l in 0 until ledsPerFrame) setLed(f, l, color)
        }
        loopAll()
    }

    companion object {
        const val OFF_LOOP_START = 3
        const val OFF_LOOP_END = 4
        const val OFF_CYCLE = 5
        const val OFF_BRIGHTNESS = 6
        const val OFF_LED_COUNT = 7
        const val OFF_MODE = 8
        const val OFF_GRIP_SYNC = 9
        const val OFF_FRAMES = 20

        // 効果の番号(Space Station の番号を記録用に書く)
        const val EFFECT_OFF = 0
        const val EFFECT_FLOW = 1
        const val EFFECT_BREATH = 3
        const val EFFECT_SOLID = 4
        const val EFFECT_MULTI = 5
        const val EFFECT_RAINBOW = 6
        const val EFFECT_FLASH = 8

        const val DEFAULT_COLOR = 0x0074FF
        const val MAX_COLORS = 5

        fun r(c: Int) = (c shr 16) and 0xFF
        fun g(c: Int) = (c shr 8) and 0xFF
        fun b(c: Int) = c and 0xFF
        fun rgb(r: Int, g: Int, b: Int) = (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

        fun scale(c: Int, level: Double) = rgb((r(c) * level).toInt(), (g(c) * level).toInt(), (b(c) * level).toInt())

        private fun blend(from: Int, to: Int, t: Double) = rgb(
            (r(from) + (r(to) - r(from)) * t).toInt(),
            (g(from) + (g(to) - g(from)) * t).toInt(),
            (b(from) + (b(to) - b(from)) * t).toInt(),
        )

        private fun sample(colors: List<Int>, position: Double): Int {
            if (colors.size == 1) return colors[0]
            val exact = position * colors.size
            val index = exact.toInt() % colors.size
            return blend(colors[index], colors[(index + 1) % colors.size], exact - exact.toInt())
        }

        fun hue(position: Double): Int {
            val sector = position * 6.0
            val offset = sector.toInt() % 6
            val rising = (255 * (sector - sector.toInt())).toInt()
            val falling = 255 - rising
            return when (offset) {
                0 -> rgb(255, rising, 0)
                1 -> rgb(falling, 255, 0)
                2 -> rgb(0, 255, rising)
                3 -> rgb(0, falling, 255)
                4 -> rgb(rising, 0, 255)
                else -> rgb(255, 0, falling)
            }
        }
    }
}
