package dev.flydroid.pad

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import dev.flydroid.pad.driver.DriverEngine
import dev.flydroid.pad.driver.PadService
import dev.flydroid.pad.shizuku.ShizukuBridge
import dev.flydroid.pad.usb.PadUsb

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Pad.init(this)
        LightsShare.start(this)
        PadService.createChannel(this)
        ShizukuBridge.init(this)
        ShizukuBridge.onChanged = {
            Pad.post {
                if (ShizukuBridge.service == null && DriverEngine.running) {
                    Pad.message = "Shizuku が止まったため、仮想ゲームパッドを停止しました"
                    DriverEngine.stop(this)
                }
            }
        }

        // USB の抜き差し(システムからの通知)
        val usbEvents = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED -> Pad.post { Pad.scan() }
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                        val dev = usbDevice(intent)
                        if (dev == null || dev.vendorId == PadUsb.VENDOR_FLYDIGI) {
                            Pad.post { Pad.onDetached(dev) }
                        }
                    }
                }
            }
        }
        val usbFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        register(usbEvents, usbFilter, exported = true)

        // USB 使用許可の結果(このアプリ自身が受け取る)
        val permission = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                Pad.post { Pad.onPermissionResult(granted) }
            }
        }
        register(permission, IntentFilter(Pad.ACTION_USB_PERMISSION), exported = false)

        AppLog.i("Flydroid PAD ${BuildConfig.VERSION_NAME} を起動しました (Android ${Build.VERSION.RELEASE})")
        Pad.post { Pad.scan() }
    }

    private fun register(receiver: BroadcastReceiver, filter: IntentFilter, exported: Boolean) {
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, if (exported) Context.RECEIVER_EXPORTED else Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(receiver, filter)
        }
    }

    companion object {
        fun usbDevice(intent: Intent): UsbDevice? =
            if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
    }
}
