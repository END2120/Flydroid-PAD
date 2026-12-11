package dev.flydroid.pad.ui

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.flydroid.pad.Pad
import dev.flydroid.pad.Prefs
import dev.flydroid.pad.driver.DriverEngine
import dev.flydroid.pad.driver.PadState
import dev.flydroid.pad.driver.VirtualKind
import dev.flydroid.pad.shizuku.ShizukuBridge

@Composable
fun HomeScreen() {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ConnectionCard()
        DriverCard()
        MonitorCard()
        AboutCard()
    }
}

@Composable
private fun ConnectionCard() {
    SectionCard("コントローラー") {
        when (Pad.conn) {
            Pad.Conn.NONE -> {
                Text("見つかりません")
                Hint("Vader 5 Pro を USB ケーブルでつなぐか、2.4GHz レシーバーを挿してください。Bluetooth 接続には対応していません。")
                OutlinedButton(onClick = { Pad.scan() }) { Text("もう一度探す") }
            }
            Pad.Conn.NO_PERMISSION -> {
                Text("USB の使用許可が必要です")
                Hint("表示されるダイアログで許可してください。「このデバイスに常に使用」にチェックを入れると、次から自動でつながります。")
                Button(onClick = { Pad.scan() }) { Text("許可をリクエスト") }
            }
            Pad.Conn.OPENING -> {
                Text("接続中…")
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Pad.Conn.ERROR -> {
                Text("接続できませんでした", color = MaterialTheme.colorScheme.error)
                Pad.connError?.let { Hint(it) }
                OutlinedButton(onClick = { Pad.scan() }) { Text("再接続") }
            }
            Pad.Conn.READY -> {
                val info = Pad.info
                InfoRow("USB", Pad.deviceName ?: "-")
                if (info != null) {
                    InfoRow("機種", info.modelName)
                    InfoRow(
                        "接続",
                        when (info.wireless) {
                            true -> "2.4GHz レシーバー"
                            false -> "有線 (USB)"
                            null -> "不明 (${info.connectType})"
                        },
                    )
                    InfoRow(
                        "電池",
                        if (info.charging) "充電中" else "${info.batteryLevel * 20}%",
                    )
                    info.firmware?.let { InfoRow("ファームウェア", it) }
                    info.dongleFirmware?.let { InfoRow("レシーバー", it) }
                    Pad.nickname?.let { InfoRow("名前", it) }
                    Pad.status?.let { InfoRow("プロファイル", "${it.active + 1} を使用中") }
                    if (!info.isVader5) {
                        Hint(
                            "このアプリは Vader 5 Pro 向けです。この機種では一部の設定が正しく動かない可能性があります。",
                            MaterialTheme.colorScheme.error,
                        )
                    }
                } else if (Pad.hasVendor) {
                    Hint("コントローラーから応答がありません。レシーバーの場合はコントローラーの電源を入れ、ボタンを押してから再読み込みしてください。")
                    OutlinedButton(onClick = { Pad.refreshAll() }) { Text("再読み込み") }
                } else {
                    Hint("設定用のインターフェースが見つかりませんでした。ゲームパッドとしての利用のみ可能です。")
                }
            }
        }
    }
}

@Composable
private fun DriverCard() {
    val context = LocalContext.current
    SectionCard(
        "ゲームパッドとして使う",
        subtitle = "Android が認識しない有線・2.4GHz 接続の Vader 5 Pro を、仮想ゲームパッドとしてゲームに渡します",
    ) {
        if (Pad.nativeGamepad) {
            Hint("この端末は Vader 5 Pro を直接ゲームパッドとして認識しています。通常はこの機能は不要です。", MaterialTheme.colorScheme.primary)
        }

        ShizukuStatus()

        var kind by remember { mutableStateOf(Prefs.virtualKind) }
        val running = DriverEngine.running
        Text("仮想コントローラーの種類", style = MaterialTheme.typography.labelLarge)
        for (k in VirtualKind.entries) {
            Row(
                Modifier.fillMaxWidth().selectable(
                    selected = kind == k,
                    enabled = !running,
                    onClick = {
                        kind = k
                        Prefs.virtualKind = k
                    },
                ),
                verticalAlignment = Alignment.Top,
            ) {
                RadioButton(selected = kind == k, onClick = null, enabled = !running, modifier = Modifier.padding(top = 2.dp, end = 8.dp))
                Column {
                    Text(k.label, style = MaterialTheme.typography.bodyLarge)
                    Hint(k.detail)
                }
            }
        }

        var extras by remember { mutableStateOf(Prefs.sendExtras) }
        if (kind == VirtualKind.GENERIC) {
            SwitchRow(
                "拡張ボタンを別のボタンとして送る",
                extras,
                { extras = it; Prefs.sendExtras = it },
                description = "C/Z、M1〜M4、LM/RM、丸ボタンを BUTTON_C/Z/1〜7 として送ります。プロファイルで別のボタンに割り当てている場合は両方が届きます。",
                enabled = !running,
            )
        }
        var strength by remember { mutableIntStateOf(Prefs.rumbleStrength) }
        if (kind == VirtualKind.DUALSENSE) {
            LabeledSlider("振動の強さ", strength, 0..100, { strength = it; Prefs.rumbleStrength = it }, { "$it%" })
        }
        var detach by remember { mutableStateOf(Prefs.detachKeyboard) }
        SwitchRow(
            "キーボードとして扱われないようにする",
            detach,
            { detach = it; Prefs.detachKeyboard = it },
            description = "コントローラーのキーボード/マウス用の部分を切り離し、画面のキーボードが消える問題を防ぎます。",
            enabled = !running,
        )
        var auto by remember { mutableStateOf(Prefs.autoStart) }
        SwitchRow(
            "つないだら自動で開始",
            auto,
            { auto = it; Prefs.autoStart = it },
        )

        val ready = Pad.conn == Pad.Conn.READY && Pad.hasXInput && ShizukuBridge.state == ShizukuBridge.State.READY
        if (running) {
            Text("動作中: ${Prefs.virtualKind.label}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            if (DriverEngine.rumbleActive) Hint("振動中")
            Button(
                onClick = { Pad.stopDriver() },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("停止") }
        } else {
            Button(onClick = { Pad.startDriver() }, enabled = ready && Pad.busy == null, modifier = Modifier.fillMaxWidth()) {
                Text("開始")
            }
            if (Pad.conn == Pad.Conn.READY && !Pad.hasXInput) {
                Hint("ゲームパッドのインターフェースが見つかりません。コントローラーが Xbox (X-Input) モードになっているか確認してください。")
            }
        }
        DriverEngine.lastError?.let { if (!running) Hint(it, MaterialTheme.colorScheme.error) }

        val pm = context.getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isIgnoringBatteryOptimizations(context.packageName)) {
            Hint("ゲーム中に止められないよう、電池の最適化を外しておくことをおすすめします。")
            OutlinedButton(onClick = {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")),
                    )
                }
            }) { Text("電池の最適化を外す") }
        }
    }
}

@Composable
private fun ShizukuStatus() {
    val context = LocalContext.current
    val state = ShizukuBridge.state
    val (text, ok) = when (state) {
        ShizukuBridge.State.READY -> "Shizuku: 準備完了 (${ShizukuBridge.identity()} 権限)" to true
        ShizukuBridge.State.CONNECTING -> "Shizuku: 接続中…" to false
        ShizukuBridge.State.NO_PERMISSION -> "Shizuku: このアプリへの許可が必要です" to false
        ShizukuBridge.State.NOT_RUNNING -> "Shizuku: 起動していません" to false
        ShizukuBridge.State.NOT_INSTALLED -> "Shizuku: インストールされていません" to false
        ShizukuBridge.State.TOO_OLD -> "Shizuku: バージョンが古すぎます" to false
    }
    Surface(
        color = if (ok) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            when (state) {
                ShizukuBridge.State.NOT_INSTALLED -> {
                    Hint("他のアプリへ入力を届けるには、root がない端末では Shizuku が必要です。Google Play か GitHub から入れてください。")
                    OutlinedButton(onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
                        }
                    }) { Text("Shizuku の入手") }
                }
                ShizukuBridge.State.NOT_RUNNING -> {
                    Hint("Shizuku を開き、「ワイヤレスデバッグ経由で開始」(または root で開始)を行ってから、この画面に戻ってください。")
                    OutlinedButton(onClick = {
                        context.packageManager.getLaunchIntentForPackage(ShizukuBridge.PACKAGE)?.let {
                            runCatching { context.startActivity(it) }
                        }
                    }) { Text("Shizuku を開く") }
                }
                ShizukuBridge.State.NO_PERMISSION -> {
                    if (ShizukuBridge.permissionDeniedForever()) {
                        Hint("以前に拒否されています。Shizuku アプリの「アプリの管理」から Flydroid PAD を許可してください。")
                    }
                    Button(onClick = { ShizukuBridge.requestPermission() }) { Text("許可する") }
                }
                ShizukuBridge.State.TOO_OLD -> Hint("Shizuku を最新版に更新してください。")
                else -> {}
            }
            ShizukuBridge.lastError?.let { Hint(it, MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun MonitorCard() {
    SectionCard("入力テスト", subtitle = "コントローラーから届いている値を表示します(プロファイルの割り当て適用後)", collapsible = true, startExpanded = false) {
        DisposableEffect(Unit) {
            onDispose { if (!DriverEngine.running) Pad.setMonitor(false) }
        }
        SwitchRow("表示する", Pad.monitorOn, { Pad.setMonitor(it) }, enabled = Pad.conn == Pad.Conn.READY && Pad.hasXInput)
        if (Pad.monitorOn) {
            val s = Pad.live
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                StickView("左", s.lx, s.ly)
                StickView("右", s.rx, s.ry)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TriggerBar("LT", s.lt)
                    TriggerBar("RT", s.rt)
                }
            }
            val pressed = PadState.NAMES.filter { s.has(it.first) }.joinToString("  ") { it.second }
            Text(if (pressed.isEmpty()) "(ボタンは押されていません)" else pressed, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun StickView(label: String, x: Int, y: Int) {
    val ring = MaterialTheme.colorScheme.outline
    val dot = MaterialTheme.colorScheme.primary
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(84.dp)) {
            val r = size.minDimension / 2
            drawCircle(ring, radius = r - 2, style = Stroke(width = 3f))
            drawLine(ring.copy(alpha = 0.4f), Offset(center.x - r, center.y), Offset(center.x + r, center.y))
            drawLine(ring.copy(alpha = 0.4f), Offset(center.x, center.y - r), Offset(center.x, center.y + r))
            val px = center.x + (x / 32768f) * (r - 8)
            val py = center.y - (y / 32768f) * (r - 8)
            drawCircle(dot, radius = 8f, center = Offset(px, py))
        }
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun TriggerBar(label: String, v: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(28.dp))
        Box(Modifier.width(90.dp).height(10.dp)) {
            LinearProgressIndicator(progress = { v / 255f }, modifier = Modifier.fillMaxWidth().height(10.dp))
        }
        Spacer(Modifier.width(6.dp))
        Text("$v", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun AboutCard() {
    SectionCard("このアプリについて", collapsible = true, startExpanded = false) {
        Hint(
            "Flydigi Space Station (Windows 版) そのものは Android では動かないため、Space Station がコントローラーと" +
                "やり取りするのと同じ USB のコマンドをこのアプリから直接送り、設定を読み書きしています。",
        )
        Hint(
            "通信の仕様は OpenFlydigi (MIT / CC0, Mikalai Kaliaha)、SDL (zlib)、flydigi-vader5 の調査結果をもとにしています。" +
                "Flydigi 社とは関係のない非公式アプリです。",
        )
        Hint(
            "Vader 5 Pro への設定の書き込みは、まだ実機での確認例が少ない部分です。読み込んだプロファイルは自動でバックアップされ、" +
                "「プロファイル」画面からいつでも戻せます。",
            Color(0xFFE08A00),
        )
    }
}
