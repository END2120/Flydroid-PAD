package dev.flydroid.pad.shizuku

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import dev.flydroid.pad.IUhidCallback
import dev.flydroid.pad.IUhidService
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.system.exitProcess

/**
 * Shizuku が shell 権限(または root)の別プロセスで起動するサービス。
 *
 * 普通のアプリは他のアプリに入力を送れないが、shell は /dev/uhid を開けるので
 * 「USB でつながった本物のゲームパッド」と同じものをカーネルに作れる(scrcpy と同じ方法)。
 * このプロセスが終わると仮想ゲームパッドも自動で消える。
 *
 * struct uhid_event のレイアウトは linux/uapi/linux/uhid.h。
 */
class UhidUserService : IUhidService.Stub() {

    @Volatile private var fd: FileDescriptor? = null
    @Volatile private var callback: IUhidCallback? = null
    @Volatile private var features: Map<Int, ByteArray> = emptyMap()
    @Volatile private var reading = false
    private var reader: Thread? = null
    private val writeLock = Any()

    override fun destroy() {
        closeDevice()
        exitProcess(0)
    }

    override fun probe(): String = try {
        val f = Os.open(UHID_PATH, OsConstants.O_RDWR or OsConstants.O_CLOEXEC, 0)
        Os.close(f)
        ""
    } catch (t: Throwable) {
        describe(t)
    }

    override fun create(
        name: String?,
        bus: Int,
        vendor: Int,
        product: Int,
        version: Int,
        descriptor: ByteArray?,
        features: ByteArray?,
    ): String = try {
        closeDevice()
        val desc = descriptor ?: ByteArray(0)
        require(desc.isNotEmpty() && desc.size <= 4096) { "ディスクリプタの大きさが不正です" }
        this.features = parseFeatures(features ?: ByteArray(0))
        val f = Os.open(UHID_PATH, OsConstants.O_RDWR or OsConstants.O_CLOEXEC, 0)
        fd = f

        val ev = ByteBuffer.allocate(CREATE2_DATA + desc.size).order(ByteOrder.LITTLE_ENDIAN)
        ev.putInt(UHID_CREATE2)
        putString(ev, name ?: "Flydroid", 128)
        putString(ev, "flydroid/uhid0", 64)
        putString(ev, "", 64)
        ev.putShort(desc.size.toShort())
        ev.putShort(bus.toShort())
        ev.putInt(vendor)
        ev.putInt(product)
        ev.putInt(version)
        ev.putInt(0) // country
        ev.put(desc)
        write(ev.array())

        reading = true
        reader = Thread({ readLoop(f) }, "uhid-reader").apply {
            isDaemon = true
            start()
        }
        ""
    } catch (t: Throwable) {
        closeDevice()
        describe(t)
    }

    override fun input(report: ByteArray?) {
        val r = report ?: return
        if (fd == null || r.size > 4096) return
        val ev = ByteArray(6 + r.size)
        putIntLE(ev, 0, UHID_INPUT2)
        ev[4] = r.size.toByte()
        ev[5] = (r.size shr 8).toByte()
        r.copyInto(ev, 6)
        try {
            write(ev)
        } catch (_: Throwable) {
        }
    }

    override fun close() {
        closeDevice()
    }

    override fun setCallback(callback: IUhidCallback?) {
        this.callback = callback
    }

    private fun closeDevice() {
        reading = false
        val f = fd ?: return
        fd = null
        try {
            val ev = ByteArray(4)
            putIntLE(ev, 0, UHID_DESTROY)
            synchronized(writeLock) { Os.write(f, ev, 0, ev.size) }
        } catch (_: Throwable) {
        }
        try {
            reader?.join(500)
        } catch (_: Throwable) {
        }
        reader = null
        try {
            Os.close(f)
        } catch (_: Throwable) {
        }
    }

    private fun write(data: ByteArray) {
        val f = fd ?: throw IllegalStateException("デバイスがありません")
        synchronized(writeLock) {
            var off = 0
            while (off < data.size) {
                val n = Os.write(f, data, off, data.size - off)
                if (n <= 0) throw IllegalStateException("書き込めませんでした")
                // uhid は 1 回の write で 1 イベントを受け取り、要求した長さを返す
                off += n
            }
        }
    }

    private fun readLoop(f: FileDescriptor) {
        val buf = ByteArray(EVENT_SIZE)
        val pfd = StructPollfd()
        pfd.fd = f
        pfd.events = OsConstants.POLLIN.toShort()
        while (reading) {
            try {
                pfd.revents = 0
                val ready = Os.poll(arrayOf(pfd), 250)
                if (!reading) break
                if (ready <= 0) continue
                val n = Os.read(f, buf, 0, buf.size)
                if (n < 4) continue
                handle(buf, n)
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EINTR || e.errno == OsConstants.EAGAIN) continue
                if (reading) safeState(-1)
                break
            } catch (t: Throwable) {
                if (reading) safeState(-1)
                break
            }
        }
    }

    private fun handle(buf: ByteArray, n: Int) {
        val type = intLE(buf, 0)
        when (type) {
            UHID_START, UHID_STOP, UHID_OPEN, UHID_CLOSE -> safeState(type)
            UHID_OUTPUT -> {
                val size = (buf[4100].toInt() and 0xFF) or ((buf[4101].toInt() and 0xFF) shl 8)
                val rtype = buf[4102].toInt() and 0xFF
                if (size in 1..4096) {
                    try {
                        callback?.onOutput(buf.copyOfRange(4, 4 + size), rtype)
                    } catch (_: Throwable) {
                    }
                }
            }
            UHID_GET_REPORT -> {
                val id = intLE(buf, 4)
                val rnum = buf[8].toInt() and 0xFF
                val data = features[rnum]
                val reply: ByteArray
                if (data != null) {
                    reply = ByteArray(12 + 1 + data.size)
                    putIntLE(reply, 0, UHID_GET_REPORT_REPLY)
                    putIntLE(reply, 4, id)
                    // err = 0
                    val size = 1 + data.size
                    reply[10] = size.toByte()
                    reply[11] = (size shr 8).toByte()
                    reply[12] = rnum.toByte()
                    data.copyInto(reply, 13)
                } else {
                    reply = ByteArray(12)
                    putIntLE(reply, 0, UHID_GET_REPORT_REPLY)
                    putIntLE(reply, 4, id)
                    reply[8] = OsConstants.EIO.toByte()
                }
                try {
                    write(reply)
                } catch (_: Throwable) {
                }
            }
            UHID_SET_REPORT -> {
                val id = intLE(buf, 4)
                val rtype = buf[9].toInt() and 0xFF
                val size = (buf[10].toInt() and 0xFF) or ((buf[11].toInt() and 0xFF) shl 8)
                val reply = ByteArray(10)
                putIntLE(reply, 0, UHID_SET_REPORT_REPLY)
                putIntLE(reply, 4, id)
                try {
                    write(reply)
                } catch (_: Throwable) {
                }
                if (size in 1..4084) {
                    try {
                        callback?.onOutput(buf.copyOfRange(12, 12 + size), rtype)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    private fun safeState(event: Int) {
        try {
            callback?.onState(event)
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val UHID_PATH = "/dev/uhid"

        private const val UHID_DESTROY = 1
        private const val UHID_START = 2
        private const val UHID_STOP = 3
        private const val UHID_OPEN = 4
        private const val UHID_CLOSE = 5
        private const val UHID_OUTPUT = 6
        private const val UHID_GET_REPORT = 9
        private const val UHID_GET_REPORT_REPLY = 10
        private const val UHID_CREATE2 = 11
        private const val UHID_INPUT2 = 12
        private const val UHID_SET_REPORT = 13
        private const val UHID_SET_REPORT_REPLY = 14

        /** type(4) + name(128) + phys(64) + uniq(64) + rd_size(2) + bus(2) + vendor/product/version/country(16) */
        private const val CREATE2_DATA = 280

        /** sizeof(struct uhid_event) = 4 + sizeof(uhid_create2_req) */
        private const val EVENT_SIZE = 4 + 276 + 4096

        private fun putString(b: ByteBuffer, s: String, size: Int) {
            val raw = s.toByteArray(Charsets.UTF_8)
            val n = minOf(raw.size, size - 1)
            b.put(raw, 0, n)
            for (i in n until size) b.put(0)
        }

        private fun putIntLE(b: ByteArray, at: Int, v: Int) {
            b[at] = v.toByte()
            b[at + 1] = (v shr 8).toByte()
            b[at + 2] = (v shr 16).toByte()
            b[at + 3] = (v shr 24).toByte()
        }

        private fun intLE(b: ByteArray, at: Int): Int =
            (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or
                ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 3].toInt() and 0xFF) shl 24)

        private fun parseFeatures(packed: ByteArray): Map<Int, ByteArray> {
            val out = HashMap<Int, ByteArray>()
            var i = 0
            while (i + 3 <= packed.size) {
                val id = packed[i].toInt() and 0xFF
                val len = (packed[i + 1].toInt() and 0xFF) or ((packed[i + 2].toInt() and 0xFF) shl 8)
                if (i + 3 + len > packed.size) break
                out[id] = packed.copyOfRange(i + 3, i + 3 + len)
                i += 3 + len
            }
            return out
        }

        private fun describe(t: Throwable): String {
            val e = if (t is java.lang.reflect.InvocationTargetException && t.cause != null) t.cause!! else t
            return "${e.javaClass.simpleName}: ${e.message}"
        }
    }
}
