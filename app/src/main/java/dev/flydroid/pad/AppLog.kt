package dev.flydroid.pad

import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** アプリ内のログ。「ログ」画面に表示し、そのままコピーできるようにする */
object AppLog {
    private const val TAG = "FlydroidPAD"
    private const val MAX = 600

    val lines = mutableStateListOf<String>()

    /** 送受信したパケットを16進数で記録するか(通信の確認用) */
    val traceTraffic = mutableStateOf(false)

    private val main = Handler(Looper.getMainLooper())
    private val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun i(message: String) = add("I", message)
    fun w(message: String) = add("W", message)
    fun e(message: String, t: Throwable? = null) =
        add("E", if (t == null) message else "$message: ${t.javaClass.simpleName}: ${t.message}")

    fun traffic(direction: String, data: ByteArray, length: Int = data.size) {
        if (!traceTraffic.value) return
        add("T", "$direction ${hex(data, length)}")
    }

    private fun add(level: String, message: String) {
        when (level) {
            "E" -> Log.e(TAG, message)
            "W" -> Log.w(TAG, message)
            else -> Log.i(TAG, message)
        }
        val line = "${time.format(Date())} $level $message"
        val post = Runnable {
            lines.add(line)
            while (lines.size > MAX) lines.removeAt(0)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) post.run() else main.post(post)
    }

    fun clear() = main.post { lines.clear() }

    fun dump(): String = lines.joinToString("\n")
}

fun hex(data: ByteArray, length: Int = data.size): String {
    val n = length.coerceAtMost(data.size)
    val sb = StringBuilder(n * 3)
    for (i in 0 until n) {
        if (i > 0) sb.append(' ')
        val v = data[i].toInt() and 0xFF
        sb.append("0123456789abcdef"[v shr 4]).append("0123456789abcdef"[v and 0xF])
    }
    return sb.toString()
}

/** バイトを 0..255 の Int として読む */
fun ByteArray.u(index: Int): Int = this[index].toInt() and 0xFF

/** 符号付き 16bit リトルエンディアン */
fun ByteArray.s16(index: Int): Int = ((u(index + 1) shl 8) or u(index)).toShort().toInt()

/** 符号なし 16bit リトルエンディアン */
fun ByteArray.u16(index: Int): Int = (u(index + 1) shl 8) or u(index)

fun ByteArray.put(index: Int, value: Int) {
    this[index] = value.toByte()
}
