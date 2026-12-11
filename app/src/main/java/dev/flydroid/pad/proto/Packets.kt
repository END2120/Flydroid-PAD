package dev.flydroid.pad.proto

import dev.flydroid.pad.put
import dev.flydroid.pad.u

/**
 * Flydigi の設定用パケット(Space Station が使う "NewXInput" 形式)。
 *
 * Vader 5 Pro の設定用インターフェースはレポートIDなしの 32 バイトで、
 *
 *     [0] 0x5A  [1] 0xA5  [2] コマンド  [3] 長さ  [4..] データ  [2+長さ] チェックサム
 *
 * 長さはコマンドと長さのバイト自身も数える(データ長 + 2)。チェックサムは
 * [2] から長さ分の 8bit 合計。返信も同じ形で、[2] にコマンドが返ってくる。
 *
 * 形式は OpenFlydigi (MIT / CC0) と SDL の SDL_hidapi_flydigi.c で調べられたもの。
 */
object Packets {
    const val LEN = 32
    const val MAGIC1 = 0x5A
    const val MAGIC2 = 0xA5

    /** 入力レポート(ジャイロ・拡張ボタン)の印。コマンド番号とは重ならない */
    const val INPUT_REPORT = 0xEF

    /** チェックサム付きのパケット */
    fun build(cmd: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        require(payload.size <= LEN - 5) { "payload too long: ${payload.size}" }
        val b = ByteArray(LEN)
        b.put(0, MAGIC1)
        b.put(1, MAGIC2)
        b.put(2, cmd)
        val length = payload.size + 2
        b.put(3, length)
        payload.copyInto(b, 4)
        b.put(2 + length, sum(b, 2, 2 + length))
        return b
    }

    /** チェックサムなしで、長さのバイトを直接指定するパケット(振動など) */
    fun raw(cmd: Int, lengthByte: Int, payload: ByteArray): ByteArray {
        val b = ByteArray(LEN)
        b.put(0, MAGIC1)
        b.put(1, MAGIC2)
        b.put(2, cmd)
        b.put(3, lengthByte)
        payload.copyInto(b, 4)
        return b
    }

    fun sum(b: ByteArray, from: Int, to: Int): Int {
        var s = 0
        for (i in from until to) s += b.u(i)
        return s and 0xFF
    }

    fun isFlydigi(b: ByteArray, length: Int = b.size): Boolean =
        length >= 3 && b.u(0) == MAGIC1 && b.u(1) == MAGIC2

    fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }
}
