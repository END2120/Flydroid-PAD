package dev.flydroid.pad.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.flydroid.pad.AppLog
import dev.flydroid.pad.BuildConfig
import dev.flydroid.pad.IUhidService
import rikka.shizuku.Shizuku

/** Shizuku の状態を見張り、UhidUserService を起動してつなぐ */
object ShizukuBridge {
    const val PACKAGE = "moe.shizuku.privileged.api"
    private const val REQUEST_CODE = 5821

    enum class State { NOT_INSTALLED, NOT_RUNNING, TOO_OLD, NO_PERMISSION, CONNECTING, READY }

    var state by mutableStateOf(State.NOT_RUNNING)
        private set
    var service by mutableStateOf<IUhidService?>(null)
        private set
    var lastError by mutableStateOf<String?>(null)
        private set

    /** サービスにつながったとき・切れたときに呼ばれる */
    var onChanged: (() -> Unit)? = null

    private var appContext: Context? = null
    private var binding = false

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(appContext!!.packageName, UhidUserService::class.java.name))
            .daemon(false)
            .processNameSuffix("uhid")
            .debuggable(false)
            .version(BuildConfig.VERSION_CODE * 100 + SERVICE_REVISION)
    }

    // UhidUserService の中身を変えたら上げる(Shizuku が古いプロセスを使い回さないように)
    private const val SERVICE_REVISION = 1

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            binding = false
            if (binder != null && binder.pingBinder()) {
                service = IUhidService.Stub.asInterface(binder)
                lastError = null
                state = State.READY
                AppLog.i("Shizuku のサービスにつながりました (${identity()})")
                onChanged?.invoke()
            } else {
                lastError = "サービスの起動に失敗しました"
                refresh()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            binding = false
            service = null
            AppLog.w("Shizuku のサービスが終了しました")
            refresh()
            onChanged?.invoke()
        }
    }

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener {
            service = null
            binding = false
            refresh()
            onChanged?.invoke()
        }
        Shizuku.addRequestPermissionResultListener { requestCode, _ ->
            if (requestCode == REQUEST_CODE) refresh()
        }
        refresh()
    }

    fun refresh() {
        val ctx = appContext ?: return
        state = try {
            when {
                !Shizuku.pingBinder() -> {
                    service = null
                    if (isInstalled(ctx)) State.NOT_RUNNING else State.NOT_INSTALLED
                }
                Shizuku.isPreV11() -> State.TOO_OLD
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> State.NO_PERMISSION
                service?.asBinder()?.pingBinder() == true -> State.READY
                else -> {
                    service = null
                    bind()
                    State.CONNECTING
                }
            }
        } catch (e: Exception) {
            lastError = e.message ?: e.toString()
            State.NOT_RUNNING
        }
    }

    private fun bind() {
        if (binding) return
        binding = true
        try {
            Shizuku.bindUserService(args, connection)
        } catch (e: Exception) {
            binding = false
            lastError = "サービスを起動できませんでした: ${e.message ?: e}"
        }
    }

    fun requestPermission() {
        try {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11()) Shizuku.requestPermission(REQUEST_CODE)
        } catch (e: Exception) {
            lastError = e.message ?: e.toString()
        }
    }

    fun permissionDeniedForever(): Boolean =
        try {
            Shizuku.pingBinder() && Shizuku.shouldShowRequestPermissionRationale()
        } catch (e: Exception) {
            false
        }

    fun identity(): String =
        try {
            when (Shizuku.getUid()) {
                0 -> "root"
                2000 -> "shell"
                else -> "uid ${Shizuku.getUid()}"
            }
        } catch (e: Exception) {
            "?"
        }

    fun isInstalled(ctx: Context): Boolean =
        try {
            ctx.packageManager.getPackageInfo(PACKAGE, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
}
