package dev.flydroid.pad.usb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import dev.flydroid.pad.AppLog
import dev.flydroid.pad.u

/**
 * Flydigi のコントローラー/レシーバーを USB で探して開く。
 *
 * Vader 5 Pro (37d7:2401) の USB 構成(flydigi-vader5 の docs/protocol.md より):
 *   インターフェース0  ベンダー固有 (0xFF/0x5D, Xbox 360 形式)  入力 20 バイト、振動
 *   インターフェース1  HID (usage page 0xFFA0)                   設定コマンド
 *   インターフェース2,3 HID                                      キーボード/マウス など
 * Android のカーネルは 37d7 を Xbox 360 コントローラーとして認識しないので、
 * インターフェース0 は誰にも使われずに残っている。
 */
object PadUsb {
    const val VENDOR_FLYDIGI = 0x37D7

    fun isFlydigiPad(d: UsbDevice): Boolean =
        d.vendorId == VENDOR_FLYDIGI && (d.productId shr 12) == 2

    fun find(manager: UsbManager): UsbDevice? =
        manager.deviceList.values.firstOrNull { isFlydigiPad(it) }

    fun describe(d: UsbDevice): String {
        val name = listOfNotNull(d.manufacturerName, d.productName).joinToString(" ").ifBlank { "Flydigi" }
        return "$name (%04x:%04x)".format(d.vendorId, d.productId)
    }

    data class Endpoints(val iface: UsbInterface, val epIn: UsbEndpoint, val epOut: UsbEndpoint?)

    /** Xbox 360 形式のゲームパッドのインターフェース */
    fun xinputInterface(d: UsbDevice): Endpoints? {
        for (i in 0 until d.interfaceCount) {
            val itf = d.getInterface(i)
            if (itf.interfaceClass == UsbConstants.USB_CLASS_VENDOR_SPEC &&
                itf.interfaceSubclass == 0x5D &&
                (itf.interfaceProtocol == 0x01 || itf.interfaceProtocol == 0x81)
            ) {
                val (epIn, epOut) = interruptEndpoints(itf)
                if (epIn != null) return Endpoints(itf, epIn, epOut)
            }
        }
        return null
    }

    /** HID のインターフェース(出力エンドポイントがあるものを設定用の候補にする) */
    fun hidInterfaces(d: UsbDevice): List<Endpoints> {
        val out = ArrayList<Endpoints>()
        for (i in 0 until d.interfaceCount) {
            val itf = d.getInterface(i)
            if (itf.interfaceClass != UsbConstants.USB_CLASS_HID) continue
            val (epIn, epOut) = interruptEndpoints(itf)
            if (epIn != null) out.add(Endpoints(itf, epIn, epOut))
        }
        return out
    }

    private fun interruptEndpoints(itf: UsbInterface): Pair<UsbEndpoint?, UsbEndpoint?> {
        var epIn: UsbEndpoint? = null
        var epOut: UsbEndpoint? = null
        for (j in 0 until itf.endpointCount) {
            val ep = itf.getEndpoint(j)
            if (ep.type != UsbConstants.USB_ENDPOINT_XFER_INT && ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
            if (ep.direction == UsbConstants.USB_DIR_IN) {
                if (epIn == null) epIn = ep
            } else {
                if (epOut == null) epOut = ep
            }
        }
        return epIn to epOut
    }

    /** HID のレポートディスクリプタを読む(GET_DESCRIPTOR, type 0x22) */
    fun reportDescriptor(conn: UsbDeviceConnection, itf: UsbInterface): ByteArray? {
        val buf = ByteArray(1024)
        val n = conn.controlTransfer(0x81, 0x06, 0x2200, itf.id, buf, buf.size, 500)
        return if (n > 0) buf.copyOf(n) else null
    }

    data class DescriptorInfo(val vendorPage: Boolean, val usesReportIds: Boolean)

    /** 0xFFA0 のベンダーページか、レポートIDを使うかを調べる */
    fun parseDescriptor(d: ByteArray): DescriptorInfo {
        var i = 0
        var vendor = false
        var ids = false
        while (i < d.size) {
            val prefix = d.u(i)
            if (prefix == 0xFE) { // long item
                if (i + 1 >= d.size) break
                i += 3 + d.u(i + 1)
                continue
            }
            val size = when (prefix and 0x03) { 3 -> 4; else -> prefix and 0x03 }
            val tag = prefix and 0xFC
            if (tag == 0x04 && size == 2 && i + 2 < d.size) { // Usage Page (2 bytes)
                if (d.u(i + 1) == 0xA0 && d.u(i + 2) == 0xFF) vendor = true
            }
            if (tag == 0x84) ids = true // Report ID
            i += 1 + size
        }
        return DescriptorInfo(vendor, ids)
    }

    /**
     * 設定用インターフェースを選んで claim する(カーネルの HID ドライバーから切り離す)。
     * 2つ目の値は「出力にレポートIDを付けるか」。
     */
    fun claimVendorInterface(d: UsbDevice, conn: UsbDeviceConnection): Pair<Endpoints, Boolean>? {
        val candidates = hidInterfaces(d).filter { it.epOut != null }
        var fallback: Endpoints? = null
        for (c in candidates) {
            // ディスクリプタはインターフェースを claim しないと読めない
            if (!conn.claimInterface(c.iface, true)) {
                AppLog.w("インターフェース ${c.iface.id} を使えませんでした")
                continue
            }
            val desc = reportDescriptor(conn, c.iface)
            if (desc == null) {
                if (fallback == null) fallback = c else conn.releaseInterface(c.iface)
                continue
            }
            val info = parseDescriptor(desc)
            AppLog.i("HID インターフェース ${c.iface.id}: ベンダーページ=${info.vendorPage} レポートID=${info.usesReportIds}")
            if (info.vendorPage) {
                fallback?.let { if (it !== c) conn.releaseInterface(it.iface) }
                // Vader 5 Pro (2401) はレポートIDなし。SDL も同じ扱い
                val numbered = info.usesReportIds && d.productId != 0x2401
                return c to numbered
            }
            conn.releaseInterface(c.iface)
        }
        val f = fallback ?: return null
        AppLog.w("ディスクリプタを確認できなかったので、インターフェース ${f.iface.id} を設定用として使います")
        return f to false
    }
}
