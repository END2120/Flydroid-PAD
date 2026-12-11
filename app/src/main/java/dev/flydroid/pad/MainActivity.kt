package dev.flydroid.pad

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.flydroid.pad.shizuku.ShizukuBridge
import dev.flydroid.pad.ui.FlydroidApp
import dev.flydroid.pad.ui.FlydroidTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FlydroidTheme {
                FlydroidApp()
            }
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        Pad.scan()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Pad.scan()
    }

    override fun onResume() {
        super.onResume()
        ShizukuBridge.refresh()
        if (Pad.conn == Pad.Conn.NONE || Pad.conn == Pad.Conn.ERROR) Pad.scan()
    }
}
