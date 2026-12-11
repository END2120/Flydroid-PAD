package dev.flydroid.pad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.flydroid.pad.Pad
import dev.flydroid.pad.proto.HwSettings

@Composable
fun SettingsScreen() {
    if (Pad.conn != Pad.Conn.READY || !Pad.hasVendor) {
        Column(Modifier.padding(16.dp)) {
            Text("コントローラーがつながっていません")
        }
        return
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val s = Pad.settings
        if (s == null) {
            SectionCard("本体設定") {
                Hint("設定を読めませんでした。コントローラーのボタンを押してから再読み込みしてください。")
                OutlinedButton(onClick = { Pad.refreshAll() }) { Text("再読み込み") }
            }
        } else {
            FeaturesCard(s)
            SticksSettingsCard(s)
            SleepCard(s)
        }
        ThirdPartyCard()
        NicknameCard()
        DangerCard()
    }
}

@Composable
private fun FeaturesCard(s: HwSettings) {
    val features = listOf(
        Triple(HwSettings.QUICK_SWITCH, "プロファイルのクイック切り替え", "Fn + A/B/X/Y でプロファイルを切り替えます"),
        Triple(HwSettings.STICK_DEBOUNCE, "スティックのブレ補正", "オフにすると細かい動きを拾いやすくなりますが、中心でぶれやすくなり、自動キャリブレーションも効かなくなります"),
        Triple(HwSettings.AUTO_CALIBRATION, "スティックの自動キャリブレーション", null),
        Triple(HwSettings.STICK_REBOUND, "スティックの戻り補正", "指を離したときの反動(逆方向への振れ)を抑えます"),
        Triple(HwSettings.MOTION_DEBOUNCE, "モーションのブレ補正", null),
        Triple(HwSettings.AUDIO, "オーディオ", null),
    )
    SectionCard("機能") {
        var any = false
        for ((sub, label, desc) in features) {
            if (!s.supports(sub)) continue
            any = true
            val enabled = Pad.busy == null &&
                (sub != HwSettings.AUTO_CALIBRATION || !s.supports(HwSettings.STICK_DEBOUNCE) || s.isOn(HwSettings.STICK_DEBOUNCE))
            SwitchRow(label, s.isOn(sub), { Pad.setFeature(sub, it) }, description = desc, enabled = enabled)
        }
        if (!any) Hint("このコントローラーで切り替えられる機能はありません。")
    }
}

@Composable
private fun SticksSettingsCard(s: HwSettings) {
    SectionCard("スティックの精度と感度") {
        Text("出力の細かさ", style = MaterialTheme.typography.labelLarge)
        ChoiceChips(HwSettings.PRECISIONS, s.precision, { Pad.setPrecision(it) }, enabled = Pad.busy == null)
        Hint("Xbox 形式の出力の分解能です。")
        Text("中心付近の感度", style = MaterialTheme.typography.labelLarge)
        ChoiceChips(HwSettings.SENSITIVITIES, s.sensitivity, { Pad.setSensitivity(it) }, enabled = Pad.busy == null)
    }
}

@Composable
private fun SleepCard(s: HwSettings) {
    SectionCard("自動スリープ") {
        val options = listOf(5, 10, 15, 20, 30, 45, 60, 0)
        ChoiceChips(
            options.map { it to (if (it == 0) "しない" else "${it}分") },
            s.sleepMinutes,
            { Pad.setSleep(it) },
            enabled = Pad.busy == null,
        )
        Hint("操作しないとこの時間でコントローラーの電源が切れます。今の設定: ${if (s.sleepMinutes == 0) "しない" else "${s.sleepMinutes}分"}")
    }
}

@Composable
private fun ThirdPartyCard() {
    val t = Pad.transport
    SectionCard("サードパーティアプリにマッピングを任せる") {
        Hint(
            "Space Station の同名の設定です。オンにすると Steam や SDL を使うアプリが背面ボタンやジャイロを直接読めるようになります。" +
                "Android でこのアプリのゲームパッド機能を使うだけならオフのままで構いません。",
        )
        if (t == null) {
            Hint("状態を読めませんでした。")
        } else {
            SwitchRow("任せる", t.thirdParty, { Pad.setThirdParty(it) }, enabled = Pad.busy == null)
            if (t.controlledBy.isNotBlank()) InfoRow("使用中のアプリ", t.controlledBy)
            InfoRow("ゲームパッド出力", if (t.controllerData) "オン" else "オフ")
            InfoRow("センサー出力", if (t.rawData) "オン" else "オフ")
        }
    }
}

@Composable
private fun NicknameCard() {
    var name by remember(Pad.nickname) { mutableStateOf(Pad.nickname ?: "") }
    SectionCard("コントローラーの名前") {
        OutlinedTextField(
            value = name,
            onValueChange = { v -> if (v.toByteArray(Charsets.UTF_8).size <= 26) name = v },
            singleLine = true,
            label = { Text("名前(26バイトまで)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Hint("Space Station で表示される名前です。", )
            TextButton(
                onClick = { Pad.changeNickname(name.trim()) },
                enabled = name.isNotBlank() && name != Pad.nickname && Pad.busy == null,
            ) { Text("変更") }
        }
    }
}

@Composable
private fun DangerCard() {
    var confirmReset by remember { mutableStateOf(false) }
    var confirmRestart by remember { mutableStateOf(false) }
    SectionCard("メンテナンス", collapsible = true, startExpanded = false) {
        OutlinedButton(onClick = { confirmRestart = true }, enabled = Pad.busy == null) { Text("コントローラーを再起動") }
        OutlinedButton(
            onClick = { confirmReset = true },
            enabled = Pad.busy == null,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text("全プロファイルを工場出荷時に戻す") }
        Hint("工場出荷時に戻すと、4つすべてのプロファイルの割り当て・マクロ・名前が消えます(バックアップからは戻せます)。")
    }
    if (confirmRestart) {
        AlertDialog(
            onDismissRequest = { confirmRestart = false },
            title = { Text("再起動しますか?") },
            text = { Text("コントローラーを再起動します。いったん接続が切れます。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestart = false
                    Pad.restartController()
                }) { Text("再起動") }
            },
            dismissButton = { TextButton(onClick = { confirmRestart = false }) { Text("やめる") } },
        )
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("すべて初期化しますか?") },
            text = { Text("4つのプロファイルすべてが工場出荷時の状態に戻ります。この操作は取り消せません。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    Pad.resetAllProfiles()
                }) { Text("初期化する", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("やめる") } },
        )
    }
}
