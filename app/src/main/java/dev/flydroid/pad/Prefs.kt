package dev.flydroid.pad

import android.content.Context
import android.content.SharedPreferences
import dev.flydroid.pad.driver.VirtualKind

object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        sp = context.getSharedPreferences("flydroid", Context.MODE_PRIVATE)
    }

    var virtualKind: VirtualKind
        get() = runCatching { VirtualKind.valueOf(sp.getString("kind", null) ?: "") }.getOrDefault(VirtualKind.XBOX360)
        set(value) = sp.edit().putString("kind", value.name).apply()

    var sendExtras: Boolean
        get() = sp.getBoolean("extras", false)
        set(value) = sp.edit().putBoolean("extras", value).apply()

    var detachKeyboard: Boolean
        get() = sp.getBoolean("detach_kb", true)
        set(value) = sp.edit().putBoolean("detach_kb", value).apply()

    var autoStart: Boolean
        get() = sp.getBoolean("auto_start", false)
        set(value) = sp.edit().putBoolean("auto_start", value).apply()

    var rumbleStrength: Int
        get() = sp.getInt("rumble", 100)
        set(value) = sp.edit().putInt("rumble", value).apply()
}
