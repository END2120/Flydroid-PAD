package dev.flydroid.pad.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.flydroid.pad.AppLog
import dev.flydroid.pad.Backups
import dev.flydroid.pad.Pad
import dev.flydroid.pad.proto.Keys
import dev.flydroid.pad.proto.LedConfig
import dev.flydroid.pad.proto.MappingConfig

@Composable
fun ProfileScreen() {
    if (Pad.conn != Pad.Conn.READY || !Pad.hasVendor) {
        Column(Modifier.padding(16.dp)) {
            Text("コントローラーがつながっていません")
            Hint("設定を変更するには、Vader 5 Pro を USB ケーブルか 2.4GHz レシーバーでつないでください。")
        }
        return
    }
    // まだ読み込んでいなければ、使用中のプロファイルを1回だけ自動で読む
    var autoLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(Pad.status?.active, Pad.profile == null, Pad.busy == null) {
        val st = Pad.status
        if (!autoLoaded && Pad.profile == null && st != null && Pad.busy == null) {
            autoLoaded = true
            Pad.loadSlot(st.active)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SlotChooser()
            val p = Pad.profile
            if (p == null) {
                if (Pad.busy != null) {
                    Hint("プロファイルを読み込んでいます…")
                } else {
                    Hint("プロファイルを読み込めていません。コントローラーのボタンを押して起こしてから、上の 1〜4 を選んでください。")
                    OutlinedButton(onClick = { Pad.loadSlot(Pad.status?.active ?: 0) }) { Text("使用中のプロファイルを読み込む") }
                }
            } else {
                NameCard(p)
                ButtonsCard(p)
                SticksCard(p)
                TriggersCard(p)
                VibrationCard(p)
                GyroCard(p)
                LightCard()
                BackupCard(p)
            }
        }
        if (Pad.profile != null && Pad.dirty) SaveBar()
    }
}

@Composable
private fun SlotChooser() {
    var confirmSlot by remember { mutableIntStateOf(-1) }
    val active = Pad.status?.active
    SectionCard("プロファイル", subtitle = "選ぶとコントローラーもそのプロファイルに切り替わります") {
        ChoiceChips(
            options = (0 until 4).map { it to (if (it == active) "● ${it + 1}" else "${it + 1}") },
            selected = if (Pad.profile != null) Pad.slot else null,
            onSelect = { s ->
                if (Pad.dirty && s != Pad.slot) confirmSlot = s else Pad.loadSlot(s)
            },
            enabled = Pad.busy == null,
        )
        Hint("● は今コントローラーで使われているプロファイルです(Fn ボタンでの切り替えも反映するには右上の再読み込み)。")
    }
    if (confirmSlot >= 0) {
        AlertDialog(
            onDismissRequest = { confirmSlot = -1 },
            title = { Text("保存していない変更があります") },
            text = { Text("プロファイル ${confirmSlot + 1} に切り替えると、今の変更は失われます。") },
            confirmButton = {
                TextButton(onClick = {
                    val s = confirmSlot
                    confirmSlot = -1
                    Pad.loadSlot(s)
                }) { Text("切り替える") }
            },
            dismissButton = { TextButton(onClick = { confirmSlot = -1 }) { Text("やめる") } },
        )
    }
}

@Composable
private fun SaveBar() {
    Surface(tonalElevation = 6.dp, shadowElevation = 6.dp) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("未保存の変更", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { Pad.discardEdits() }, enabled = Pad.busy == null) { Text("元に戻す") }
            Button(onClick = { Pad.writeAndSave() }, enabled = Pad.busy == null) { Text("保存") }
        }
    }
}

@Composable
private fun NameCard(p: MappingConfig) {
    SectionCard("名前") {
        OutlinedTextField(
            value = p.title,
            onValueChange = { v -> Pad.editProfile { it.title = v.take(10) } },
            singleLine = true,
            label = { Text("プロファイル名(10文字まで)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Hint("形式 v${p.protoVersion shr 8}.${p.protoVersion and 0xF} / 変更タグ ${p.dataVersion}")
    }
}

// ---- ボタン割り当て -------------------------------------------------------------

private fun mappingText(key: Int, m: MappingConfig.KeyMapping): String {
    val target = when {
        m.isMacro -> "マクロ"
        m.isKeyboard -> "キーボード/マウス"
        m.target == key -> "そのまま"
        else -> "→ ${Keys.label(m.target)}"
    }
    val turbo = when {
        m.turboFrequency <= 0 -> ""
        m.turboMode == MappingConfig.TURBO_TOGGLE -> "  連射(切替) ${m.turboFrequency}回/秒"
        else -> "  連射 ${m.turboFrequency}回/秒"
    }
    return target + turbo
}

@Composable
private fun ButtonsCard(p: MappingConfig) {
    var editing by remember { mutableIntStateOf(-1) }
    SectionCard("ボタン割り当て", subtitle = "コントローラーの中で入れ替わるので、どのアプリでも有効です", collapsible = true) {
        for (key in Keys.VADER5) {
            val m = p.mapping(key)
            val remapped = p.isRemapped(key)
            Row(
                Modifier.fillMaxWidth().clickable { editing = key }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(Keys.label(key), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(
                    mappingText(key, m),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (remapped) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (remapped) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
        OutlinedButton(onClick = {
            Pad.editProfile { c -> for (k in Keys.VADER5) if (!c.mapping(k).isMacro) c.setMapping(k, null) }
        }) { Text("すべて「そのまま」に戻す") }
        Hint("マクロやキーボード割り当ては Space Station で設定したものを表示だけしています。")
    }
    if (editing >= 0) {
        MappingDialog(editing, p.mapping(editing)) { editing = -1 }
    }
}

@Composable
private fun MappingDialog(key: Int, current: MappingConfig.KeyMapping, onClose: () -> Unit) {
    var target by remember { mutableIntStateOf(if (current.isMacro || current.isKeyboard) key else current.target) }
    var turboOn by remember { mutableStateOf(current.turboFrequency > 0) }
    var turboToggle by remember { mutableStateOf(current.turboMode == MappingConfig.TURBO_TOGGLE) }
    var freq by remember { mutableIntStateOf(if (current.turboFrequency > 0) current.turboFrequency else 10) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("${Keys.label(key)} の割り当て") },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (current.isMacro) Hint("今はマクロが割り当てられています。変更するとマクロは動かなくなります。", MaterialTheme.colorScheme.error)
                Text("押したときに送るボタン", style = MaterialTheme.typography.labelLarge)
                val options = listOf(key to "そのまま (${Keys.short(key)})") +
                    Keys.TARGETS.filter { it != key }.map { it to Keys.label(it) }
                for ((id, label) in options) {
                    Row(
                        Modifier.fillMaxWidth().clickable { target = id }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(selected = target == id, onClick = { target = id })
                        Text(label)
                    }
                }
                HorizontalDivider()
                SwitchRow("連射", turboOn, { turboOn = it })
                if (turboOn) {
                    SwitchRow("押すたびに連射のオン/オフを切り替える", turboToggle, { turboToggle = it })
                    LabeledSlider("連射の速さ", freq, 1..MappingConfig.TURBO_MAX_HZ, { freq = it }, { "$it 回/秒" })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                Pad.editProfile { c ->
                    if (turboOn) {
                        c.setMapping(key, target, if (turboToggle) MappingConfig.TURBO_TOGGLE else MappingConfig.TURBO_WHILE_HELD, freq)
                    } else {
                        c.setMapping(key, target)
                    }
                }
                onClose()
            }) { Text("決定") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("キャンセル") } },
    )
}

// ---- スティック -------------------------------------------------------------------

@Composable
private fun SticksCard(p: MappingConfig) {
    var side by remember { mutableIntStateOf(0) }
    SectionCard("スティック", subtitle = "デッドゾーンと反応のカーブ", collapsible = true) {
        ChoiceChips(listOf(0 to "左スティック", 1 to "右スティック"), side, { side = it })
        val s = p.stick(side)
        if (!s.isStick) {
            Hint("このスティックは Space Station で別の操作(キーボードなど)に割り当てられています。", MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { Pad.editProfile { it.setStick(side, center = 0) } }) { Text("スティックに戻す") }
            return@SectionCard
        }
        if (!p.hasExtraBlock) {
            Hint("このプロファイル形式ではスティックの設定を変更できません。")
            return@SectionCard
        }
        Text("反応のカーブ", style = MaterialTheme.typography.labelLarge)
        ChoiceChips(
            listOf(
                MappingConfig.CURVE_DEFAULT to "標準",
                MappingConfig.CURVE_QUICK to "すばやく",
                MappingConfig.CURVE_SLOW to "ゆっくり",
                MappingConfig.CURVE_CUSTOM to "カスタム",
            ),
            s.type,
            { t -> if (t != MappingConfig.CURVE_CUSTOM) Pad.editProfile { it.setStick(side, curveType = t) } },
        )
        LabeledSlider(
            "中心のデッドゾーン", s.center, 0..100,
            { v -> Pad.editProfile { it.setStick(side, center = v) } }, { "$it%" },
            description = "この範囲の小さな傾きは無視されます",
        )
        LabeledSlider(
            "外側のデッドゾーン", s.edge.coerceAtMost(100), 0..100,
            { v -> Pad.editProfile { it.setStick(side, edge = v) } }, { "$it%" },
            description = "ここまで傾けると最大として扱います",
        )
        SwitchRow(
            "斜めを円形にそろえる",
            s.circular,
            { v -> Pad.editProfile { it.setStick(side, circular = v) } },
            description = "オフ(四角)だと斜めで値が大きくなります",
        )
        CurvePreview(s.bank)
    }
}

@Composable
private fun CurvePreview(bank: List<Int>) {
    if (bank.size != MappingConfig.BANK_POINTS) return
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outline
    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
        val w = size.width
        val h = size.height
        drawLine(grid, Offset(0f, h), Offset(w, h))
        drawLine(grid, Offset(0f, 0f), Offset(0f, h))
        drawLine(grid.copy(alpha = 0.3f), Offset(0f, h), Offset(w, 0f))
        val path = Path()
        bank.forEachIndexed { i, v ->
            val x = w * i / (bank.size - 1)
            val y = h - h * ((v - 50).coerceIn(0, 100) / 100f)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, line, style = Stroke(width = 5f))
    }
    Hint("横: 傾けた量 / 縦: 出力(コントローラーが実際に使う 9 点のカーブ)")
}

// ---- トリガー ---------------------------------------------------------------------

@Composable
private fun TriggersCard(p: MappingConfig) {
    SectionCard("トリガー", subtitle = "ストローク(反応する範囲)", collapsible = true) {
        for (side in 0..1) {
            val t = p.triggerTravel(side)
            Text(if (side == 0) "LT" else "RT", style = MaterialTheme.typography.labelLarge)
            LabeledSlider(
                "反応し始める位置", byteToPct(t.start), 0..100,
                { v -> Pad.editProfile { it.setTriggerTravel(side, pctToByte(v), t.end) } }, { "$it%" },
            )
            LabeledSlider(
                "最大になる位置", byteToPct(t.end), 0..100,
                { v -> Pad.editProfile { it.setTriggerTravel(side, t.start, pctToByte(v)) } }, { "$it%" },
                description = "小さくすると浅い押し込みで最大になります(ヘアトリガー)",
            )
        }
    }
}

// ---- 振動 ----------------------------------------------------------------------

@Composable
private fun VibrationCard(p: MappingConfig) {
    SectionCard("振動", collapsible = true, startExpanded = false) {
        SwitchRow("グリップの振動", p.vibrationEnabled, { v -> Pad.editProfile { it.vibrationEnabled = v } })
        if (p.vibrationEnabled) {
            for (side in 0..1) {
                val v = p.vibration(side)
                SwitchRow(
                    if (side == 0) "左グリップ" else "右グリップ",
                    v.enabled,
                    { on -> Pad.editProfile { it.setVibration(side, enabled = on) } },
                )
                if (v.enabled) {
                    LabeledSlider(
                        "最大の強さ", byteToPct(v.maximum), 0..100,
                        { x -> Pad.editProfile { it.setVibration(side, maximum = pctToByte(x)) } }, { "$it%" },
                    )
                    LabeledSlider(
                        "最小の強さ", byteToPct(v.minimum), 0..100,
                        { x -> Pad.editProfile { it.setVibration(side, minimum = pctToByte(x)) } }, { "$it%" },
                    )
                }
            }
        }
        HorizontalDivider()
        val tm = p.triggerMotor(0)
        SwitchRow(
            "トリガーの振動",
            tm.enabled,
            { on -> Pad.editProfile { it.setTriggerMotor(0, enabled = on) } },
            description = "ゲームのグリップ振動に合わせて、トリガーのモーターも振動します",
        )
        if (tm.enabled) {
            LabeledSlider(
                "強さ", tm.scale.coerceIn(1, 100), 1..100,
                { x -> Pad.editProfile { c -> c.setTriggerMotor(0, scale = x); c.setTriggerMotor(1, scale = x) } }, { "$it%" },
            )
            LabeledSlider(
                "弱い振動を無視する", byteToPct(tm.block), 0..100,
                { x -> Pad.editProfile { c -> c.setTriggerMotor(0, block = pctToByte(x)); c.setTriggerMotor(1, block = pctToByte(x)) } },
                { "$it%" },
                description = "これより弱い振動ではトリガーは動きません",
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { Pad.testRumble(false) }, enabled = Pad.busy == null) { Text("グリップを試す") }
            OutlinedButton(onClick = { Pad.testRumble(true) }, enabled = Pad.busy == null) { Text("トリガーを試す") }
        }
        Hint("テストは保存前の設定ではなく、モーターを直接動かします。")
    }
}

// ---- ジャイロ ----------------------------------------------------------------------

@Composable
private fun GyroCard(p: MappingConfig) {
    var pickKey by remember { mutableStateOf(false) }
    val m = p.motion()
    SectionCard("ジャイロ", subtitle = "コントローラーの傾きをスティックの動きに変換します(どのゲームでも使えます)", collapsible = true, startExpanded = false) {
        ChoiceChips(
            listOf(
                MappingConfig.MOTION_OFF to "オフ",
                MappingConfig.MOTION_RIGHT_STICK to "右スティック(シューティング)",
                MappingConfig.MOTION_LEFT_STICK to "左スティック(レース)",
            ),
            if (m.target == MappingConfig.MOTION_MOUSE) null else m.target,
            { t ->
                Pad.editProfile {
                    it.setMotion(target = t)
                    if (t != MappingConfig.MOTION_OFF && it.motion().key1 == MappingConfig.MOTION_KEY_NONE) it.setMotion(key = Keys.LT)
                }
            },
        )
        if (m.target == MappingConfig.MOTION_MOUSE) {
            Hint("マウス操作は Windows の Space Station 側で処理される機能のため、Android では動きません。")
        }
        if (m.target == MappingConfig.MOTION_LEFT_STICK || m.target == MappingConfig.MOTION_RIGHT_STICK) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("有効にするボタン", modifier = Modifier.weight(1f))
                TextButton(onClick = { pickKey = true }) {
                    Text(if (m.key1 == MappingConfig.MOTION_KEY_NONE) "なし" else Keys.label(m.key1))
                }
            }
            ChoiceChips(
                listOf(MappingConfig.MOTION_PRESS to "押している間", MappingConfig.MOTION_CLICK to "押すたびに切り替え"),
                m.enableType,
                { t -> Pad.editProfile { it.setMotion(enableType = t) } },
            )
            LabeledSlider("感度", m.sensitivity, 0..100, { v -> Pad.editProfile { it.setMotion(sensitivity = v) } })
            LabeledSlider("デッドゾーン", m.deadZone, 0..100, { v -> Pad.editProfile { it.setMotion(deadZone = v) } })
            if (m.key2 != MappingConfig.MOTION_KEY_NONE) {
                Hint("2つ目の有効化ボタンとして ${Keys.label(m.key2)} も設定されています(ボタンを選び直すと解除されます)。")
            }
            Hint("ボタンを離すと、スティックはその位置で止まります(コントローラーの仕様)。")
        }
    }
    if (pickKey) {
        PickerDialog(
            "有効にするボタン",
            Keys.GYRO_KEYS.map { it to Keys.label(it) },
            m.key1,
            { k -> Pad.editProfile { it.setMotion(key = k) } },
            { pickKey = false },
        )
    }
}

@Composable
fun PickerDialog(title: String, options: List<Pair<Int, String>>, selected: Int?, onPick: (Int) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                for ((id, label) in options) {
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(id); onClose() }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(selected = id == selected, onClick = { onPick(id); onClose() })
                        Text(label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("閉じる") } },
    )
}

// ---- ライト -----------------------------------------------------------------------

private val PRESET_COLORS = listOf(
    0xFF0000, 0xFF6A00, 0xFFD000, 0x40FF00, 0x00FFB0, 0x00A0FF, 0x0040FF, 0x8000FF, 0xFF00C8, 0xFFFFFF,
)

@Composable
private fun LightCard() {
    val l = Pad.led
    SectionCard("ライト", collapsible = true, startExpanded = false) {
        if (l == null || !l.valid) {
            Hint("ライト設定を読めませんでした。")
            return@SectionCard
        }
        val knownEffects = listOf(
            LedConfig.EFFECT_SOLID to "単色",
            LedConfig.EFFECT_BREATH to "呼吸",
            LedConfig.EFFECT_FLOW to "流れる",
            LedConfig.EFFECT_RAINBOW to "虹色",
            LedConfig.EFFECT_MULTI to "グラデーション",
            LedConfig.EFFECT_FLASH to "点滅",
            LedConfig.EFFECT_OFF to "消灯",
        )
        var effect by remember(Pad.slot) { mutableIntStateOf(if (knownEffects.any { it.first == l.mode }) l.mode else -1) }
        val colors = remember(Pad.slot) { androidx.compose.runtime.mutableStateListOf(l.dominantColor()) }
        var editIndex by remember { mutableIntStateOf(-1) }

        fun applyNow() {
            if (effect >= 0) Pad.editLed { it.apply(effect, colors.toList()) }
        }

        Text("今の表示(1コマ目)", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (c in l.frameColors(0)) ColorDot(c, size = 16)
        }
        Text("効果", style = MaterialTheme.typography.labelLarge)
        ChoiceChips(knownEffects, effect, { e -> effect = e; applyNow() })
        if (effect == -1) Hint("Space Station で作った効果です。別の効果を選ぶと置き換わります。")

        if (effect != LedConfig.EFFECT_OFF && effect != LedConfig.EFFECT_RAINBOW) {
            Text("色", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                colors.forEachIndexed { i, c -> ColorDot(c, size = 34, onClick = { editIndex = i }) }
                val multi = effect != LedConfig.EFFECT_SOLID
                if (multi && colors.size < LedConfig.MAX_COLORS) {
                    TextButton(onClick = {
                        colors.add(LedConfig.hue((colors.size / 5.0 + 0.33) % 1.0))
                        applyNow()
                    }) { Text("+ 追加") }
                }
                if (multi && colors.size > 1) {
                    TextButton(onClick = {
                        colors.removeAt(colors.size - 1)
                        applyNow()
                    }) { Text("− 削除") }
                }
            }
            Hint("色をタップすると変更できます。")
        }
        LabeledSlider("明るさ", l.brightness, 0..100, { v -> Pad.editLed { it.brightness = v } }, { "$it%" })
        LabeledSlider(
            "速さ", l.cycleTime.coerceIn(1, 40), 1..40,
            { v -> Pad.editLed { it.cycleTime = v } },
            { if (it <= 5) "速い ($it)" else if (it >= 20) "遅い ($it)" else "$it" },
            description = "1コマを表示する長さ。大きいほどゆっくり",
        )
        SwitchRow("振動に合わせて光る", l.gripSync, { v -> Pad.editLed { it.gripSync = v } })

        if (editIndex >= 0 && editIndex < colors.size) {
            ColorDialog(colors[editIndex], onPick = { c ->
                colors[editIndex] = c
                if (effect == -1) effect = LedConfig.EFFECT_SOLID
                applyNow()
            }, onClose = { editIndex = -1 })
        }
    }
}

@Composable
private fun ColorDialog(initial: Int, onPick: (Int) -> Unit, onClose: () -> Unit) {
    var r by remember { mutableIntStateOf(LedConfig.r(initial)) }
    var g by remember { mutableIntStateOf(LedConfig.g(initial)) }
    var b by remember { mutableIntStateOf(LedConfig.b(initial)) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("色を選ぶ") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (c in PRESET_COLORS) ColorDot(c, size = 24, onClick = {
                        r = LedConfig.r(c); g = LedConfig.g(c); b = LedConfig.b(c)
                    })
                }
                ColorDot(LedConfig.rgb(r, g, b), size = 40)
                LabeledSlider("赤", r, 0..255, { r = it })
                LabeledSlider("緑", g, 0..255, { g = it })
                LabeledSlider("青", b, 0..255, { b = it })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onPick(LedConfig.rgb(r, g, b))
                onClose()
            }) { Text("決定") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("キャンセル") } },
    )
}

// ---- バックアップ -------------------------------------------------------------------

@Composable
private fun BackupCard(p: MappingConfig) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val entries = remember(refresh, Pad.slot, Pad.profileOnPad) { Backups.list(context).filter { it.kind == "profile" } }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(p.blob) }
                Pad.message = "書き出しました"
            }.onFailure { AppLog.e("書き出しに失敗しました", it); Pad.message = "書き出しに失敗しました" }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                if (bytes.size != MappingConfig.SIZE) throw IllegalArgumentException("プロファイルのファイルではありません (${bytes.size} バイト)")
                Pad.profile = MappingConfig(bytes)
                Pad.message = "読み込みました。「保存」でコントローラーに書き込みます"
            }.onFailure { Pad.message = it.message ?: "読み込めませんでした" }
        }
    }

    SectionCard("バックアップ", subtitle = "読み込んだプロファイルは自動で保存されています", collapsible = true, startExpanded = false) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { export.launch("vader5_profile${Pad.slot + 1}.bin") }) { Text("ファイルに書き出す") }
            OutlinedButton(onClick = { importer.launch(arrayOf("*/*")) }) { Text("ファイルから読む") }
        }
        if (entries.isEmpty()) Hint("まだバックアップはありません。")
        for (e in entries.take(15)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(e.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    runCatching {
                        val bytes = e.file.readBytes()
                        if (bytes.size == MappingConfig.SIZE) {
                            Pad.profile = MappingConfig(bytes)
                            Pad.message = "バックアップを編集中のプロファイルに読み込みました。「保存」で書き込みます"
                        }
                    }
                }) { Text("戻す") }
                TextButton(onClick = {
                    Backups.delete(e)
                    refresh++
                }) { Text("削除") }
            }
        }
        Spacer(Modifier.width(1.dp))
        Hint("「戻す」は今選んでいるプロファイル(${Pad.slot + 1})の編集内容として読み込みます。")
    }
}
