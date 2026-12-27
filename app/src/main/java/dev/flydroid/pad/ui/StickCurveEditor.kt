package dev.flydroid.pad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.flydroid.pad.Pad
import dev.flydroid.pad.proto.MappingConfig
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

private const val MODE_SIMPLE = 0
private const val MODE_FREE = 1

/**
 * スティックの設定。
 *  - かんたん (2点): Space Station と同じ形(始点・2つの折れ点・終点)をドラッグで動かす
 *  - 自由 (9点): コントローラーが実際に使う 9 点カーブを1点ずつ、または指でなぞって描く
 */
@Composable
internal fun SticksCard(p: MappingConfig) {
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

        val free = p.isFreeCurve(side)
        var mode by remember(side, Pad.slot, Pad.profileOnPad) { mutableIntStateOf(if (free) MODE_FREE else MODE_SIMPLE) }
        Text("反応のカーブ", style = MaterialTheme.typography.labelLarge)
        ChoiceChips(listOf(MODE_SIMPLE to "かんたん (2点)", MODE_FREE to "自由 (9点)"), mode, { mode = it })

        if (mode == MODE_SIMPLE) {
            SimpleCurveSection(p, side, s, free)
        } else {
            FreeCurveSection(p, side, s)
        }

        SwitchRow(
            "斜めを円形にそろえる",
            s.circular,
            { v -> Pad.editProfile { it.setStick(side, circular = v) } },
            description = "オフ(四角)だと斜めで値が大きくなります",
        )
        val other = 1 - side
        OutlinedButton(onClick = {
            Pad.editProfile { it.copyStick(side, other) }
            Pad.message = "${if (other == 0) "左" else "右"}スティックにも同じ設定を適用しました"
        }) { Text("この設定を${if (other == 0) "左" else "右"}スティックにもコピー") }
    }
}

// ---- かんたん (2点) ------------------------------------------------------------

@Composable
private fun SimpleCurveSection(p: MappingConfig, side: Int, s: MappingConfig.Stick, free: Boolean) {
    ChoiceChips(
        listOf(
            MappingConfig.CURVE_DEFAULT to "標準",
            MappingConfig.CURVE_QUICK to "すばやく",
            MappingConfig.CURVE_SLOW to "ゆっくり",
            MappingConfig.CURVE_CUSTOM to "カスタム",
        ),
        if (free) null else s.type,
        { t -> if (t != MappingConfig.CURVE_CUSTOM) Pad.editProfile { it.setStick(side, curveType = t) } },
    )
    if (free) {
        Hint(
            "今は「自由」で作ったカーブが入っています。ここで何か変えると、下の 2 点の形で作り直されます。",
            MaterialTheme.colorScheme.error,
        )
    }
    Hint("丸い点をドラッグして形を変えられます(両端の点は左右にだけ動きます)。")
    SimpleCurveEditor(s) { center, edge, p1, p2 ->
        Pad.editProfile { it.setStick(side, center = center, edge = edge, point1 = p1, point2 = p2) }
    }
    val nodes = MappingConfig.stickNodes(s.center, edge(s), s.point1, s.point2)
    if (nodes.size == 4) {
        Hint(
            "折れ点1: 入力 ${nodes[1].first.roundToInt()}% → 出力 ${nodes[1].second.roundToInt()}%   " +
                "折れ点2: 入力 ${nodes[2].first.roundToInt()}% → 出力 ${nodes[2].second.roundToInt()}%",
        )
    }
    LabeledSlider(
        "中心のデッドゾーン", s.center, 0..100,
        { v -> Pad.editProfile { it.setStick(side, center = v) } }, { "$it%" },
        description = "この範囲の小さな傾きは無視されます",
    )
    LabeledSlider(
        "外側のデッドゾーン", edge(s), 0..100,
        { v -> Pad.editProfile { it.setStick(side, edge = v) } }, { "$it%" },
        description = "ここまで傾けると最大として扱います",
    )
}

private fun edge(s: MappingConfig.Stick) = if (s.edge <= MappingConfig.BIPOLAR_MAX) s.edge else 0

/** グラフの座標(入力 0..100 → 横、出力 yMin..yMax → 縦) */
private class Plot(size: Size, density: Density, val yMin: Float, val yMax: Float) {
    val left: Float
    val right: Float
    val top: Float
    val bottom: Float

    init {
        with(density) {
            left = 14.dp.toPx()
            right = size.width - 14.dp.toPx()
            top = 14.dp.toPx()
            bottom = size.height - 14.dp.toPx()
        }
    }

    fun x(input: Float) = left + (right - left) * input / 100f
    fun y(output: Float) = bottom - (bottom - top) * (output - yMin) / (yMax - yMin)
    fun input(px: Float) = ((px - left) / (right - left) * 100f).coerceIn(0f, 100f)
    fun output(py: Float) = (yMin + (bottom - py) / (bottom - top) * (yMax - yMin)).coerceIn(yMin, yMax)
}

private fun DrawScope.drawGrid(plot: Plot, grid: Color, negative: Color?) {
    if (negative != null && plot.yMin < 0f) {
        drawRect(negative, Offset(plot.left, plot.y(0f)), Size(plot.right - plot.left, plot.y(plot.yMin) - plot.y(0f)))
    }
    for (v in listOf(0f, 25f, 50f, 75f, 100f)) {
        val a = if (v == 0f || v == 100f) 0.7f else 0.25f
        drawLine(grid.copy(alpha = a), Offset(plot.left, plot.y(v)), Offset(plot.right, plot.y(v)))
        drawLine(grid.copy(alpha = a), Offset(plot.x(v), plot.y(maxOf(plot.yMin, 0f))), Offset(plot.x(v), plot.y(100f)))
    }
    // 何も変えない直線(参考)
    drawLine(
        grid.copy(alpha = 0.5f), Offset(plot.x(0f), plot.y(0f)), Offset(plot.x(100f), plot.y(100f)),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f)),
    )
}

@Composable
private fun SimpleCurveEditor(
    s: MappingConfig.Stick,
    onEdit: (center: Int?, edge: Int?, p1: Pair<Int, Int>?, p2: Pair<Int, Int>?) -> Unit,
) {
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outline
    val bankColor = MaterialTheme.colorScheme.tertiary
    val current by rememberUpdatedState(s)
    val edit by rememberUpdatedState(onEdit)
    var active by remember { mutableIntStateOf(-1) }

    Canvas(
        Modifier.fillMaxWidth().height(230.dp).pointerInput(Unit) {
            fun nodesOf(st: MappingConfig.Stick) = MappingConfig.stickNodes(st.center, edge(st), st.point1, st.point2)
            detectDragGestures(
                onDragStart = { pos ->
                    val plot = Plot(Size(size.width.toFloat(), size.height.toFloat()), this, 0f, 100f)
                    val nodes = nodesOf(current)
                    var best = -1
                    var bestDist = 48.dp.toPx()
                    nodes.forEachIndexed { i, (nx, ny) ->
                        val d = hypot(plot.x(nx.toFloat()) - pos.x, plot.y(ny.toFloat()) - pos.y)
                        if (d < bestDist) {
                            bestDist = d
                            best = if (nodes.size == 2 && i == 1) 3 else i
                        }
                    }
                    active = best
                },
                onDragEnd = { active = -1 },
                onDragCancel = { active = -1 },
                onDrag = { change, _ ->
                    if (active < 0) return@detectDragGestures
                    change.consume()
                    val plot = Plot(Size(size.width.toFloat(), size.height.toFloat()), this, 0f, 100f)
                    val inX = plot.input(change.position.x)
                    val outY = plot.output(change.position.y)
                    val st = current
                    val center = st.center
                    val e = edge(st)
                    when (active) {
                        0 -> edit(inX.roundToInt(), null, null, null)
                        3 -> edit(null, (100f - inX).roundToInt(), null, null)
                        1, 2 -> {
                            val startX = center.toFloat()
                            val span = (100 - e - center).toFloat()
                            if (span <= 0f) return@detectDragGestures
                            var px = ((inX - startX) / span * 127f).roundToInt().coerceIn(0, 127)
                            val py = (outY * 127f / 100f).roundToInt().coerceIn(0, 127)
                            // 折れ点の左右が入れ替わらないようにする
                            if (active == 1) {
                                px = px.coerceAtMost(st.point2.first)
                                edit(null, null, px to py, null)
                            } else {
                                px = px.coerceAtLeast(st.point1.first)
                                edit(null, null, null, px to py)
                            }
                        }
                    }
                },
            )
        },
    ) {
        val plot = Plot(size, this, 0f, 100f)
        drawGrid(plot, grid, null)
        val nodes = MappingConfig.stickNodes(s.center, edge(s), s.point1, s.point2)
        val path = Path()
        nodes.forEachIndexed { i, (nx, ny) ->
            val x = plot.x(nx.toFloat())
            val y = plot.y(ny.toFloat())
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        // 横に伸ばす(始点より左は 0、終点より右は最大)
        drawLine(line, Offset(plot.x(0f), plot.y(0f)), Offset(plot.x(nodes.first().first.toFloat()), plot.y(nodes.first().second.toFloat())), strokeWidth = 5f)
        drawLine(line, Offset(plot.x(nodes.last().first.toFloat()), plot.y(nodes.last().second.toFloat())), Offset(plot.x(100f), plot.y(100f)), strokeWidth = 5f)
        drawPath(path, line, style = Stroke(width = 5f))
        // コントローラーが実際に使う 9 点
        s.bank.forEachIndexed { i, v ->
            drawCircle(bankColor, radius = 4.dp.toPx(), center = Offset(plot.x(i * 12.5f), plot.y((v - 50).coerceIn(0, 100).toFloat())))
        }
        nodes.forEachIndexed { i, (nx, ny) ->
            val handle = if (nodes.size == 2 && i == 1) 3 else i
            val c = Offset(plot.x(nx.toFloat()), plot.y(ny.toFloat()))
            val r = if (handle == active) 13.dp.toPx() else 10.dp.toPx()
            drawCircle(line, radius = r, center = c)
            drawCircle(Color.White, radius = r * 0.45f, center = c)
        }
    }
    Hint("線: 設定した形 / 小さな点: コントローラーが実際に使う 9 点 / 点線: 何も変えない場合")
}

// ---- 自由 (9点) ----------------------------------------------------------------

private val SHAPES: List<Pair<String, (Double) -> Double>> = listOf(
    "直線" to { x: Double -> x },
    "ゆっくり" to { x: Double -> x.pow(2.0) },
    "とてもゆっくり" to { x: Double -> x.pow(3.0) },
    "すばやく" to { x: Double -> x.pow(0.5) },
    "S字" to { x: Double -> x * x * (3 - 2 * x) },
    "2段階" to { x: Double -> if (x < 0.7) x / 0.7 * 0.4 else 0.4 + (x - 0.7) / 0.3 * 0.6 },
)

@Composable
private fun FreeCurveSection(p: MappingConfig, side: Int, s: MappingConfig.Stick) {
    var selected by remember(side) { mutableIntStateOf(4) }
    Hint("グラフを指でなぞると、そのとおりにカーブを描けます。点をタップして選ぶと、下のボタンで 1% ずつ調整できます。")
    FreeCurveEditor(
        bank = s.bank,
        selected = selected,
        onSelect = { selected = it },
        onSet = { values ->
            Pad.editProfile { c ->
                val b = c.stick(side).bank.toMutableList()
                for ((i, v) in values) b[i] = v
                c.setStickBank(side, b)
            }
        },
    )
    val v = s.bank.getOrElse(selected) { 50 }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            "点${selected + 1}  入力 ${"%.1f".format(selected * 12.5)}% → 出力 ${outputLabel(v)}",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (step in listOf(-10, -1, 1, 10)) {
            OutlinedButton(onClick = {
                Pad.editProfile { c ->
                    val b = c.stick(side).bank.toMutableList()
                    b[selected] = (b[selected] + step).coerceIn(MappingConfig.BANK_MIN, MappingConfig.BANK_MAX)
                    c.setStickBank(side, b)
                }
            }) { Text(if (step > 0) "+$step" else "$step") }
        }
        TextButton(onClick = { selected = (selected - 1).coerceAtLeast(0) }) { Text("◀") }
        TextButton(onClick = { selected = (selected + 1).coerceAtMost(MappingConfig.BANK_POINTS - 1) }) { Text("▶") }
    }

    Text("ひな形", style = MaterialTheme.typography.labelLarge)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for ((label, f) in SHAPES) {
            OutlinedButton(onClick = { Pad.editProfile { it.setStickBank(side, MappingConfig.bankFromShape(f)) } }) { Text(label) }
        }
    }
    Text("整える", style = MaterialTheme.typography.labelLarge)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(onClick = { Pad.editProfile { it.setStickBank(side, smooth(it.stick(side).bank)) } }) { Text("なめらかに") }
        OutlinedButton(onClick = { Pad.editProfile { it.setStickBank(side, monotonic(it.stick(side).bank)) } }) { Text("右肩上がりに") }
        OutlinedButton(onClick = {
            Pad.editProfile { c ->
                val st = c.stick(side)
                c.setStickBank(side, MappingConfig.stickBank(st.center, edge(st), st.point1, st.point2))
            }
        }) { Text("かんたんの形に戻す") }
    }
    Hint(
        "グラフの 0% より下(色の付いた部分)まで下げると、その区間は反応しません(デッドゾーン)。" +
            "自由に描いたカーブは Space Station では違う形に表示されることがありますが、コントローラーはこの 9 点で動きます。",
    )
    if (s.bank.zipWithNext().any { (a, b) -> b < a }) {
        Hint("途中で出力が下がる部分があります。倒しても戻るような動きになるので、意図していなければ「右肩上がりに」を押してください。", MaterialTheme.colorScheme.error)
    }
}

private fun outputLabel(bankValue: Int): String {
    val out = bankValue - MappingConfig.BANK_ZERO
    return if (out < 0) "0% (反応なし ${out})" else "$out%"
}

/** 両端は残して、隣どうしを平均する */
private fun smooth(b: List<Int>): List<Int> = b.indices.map { i ->
    if (i == 0 || i == b.size - 1) b[i] else ((b[i - 1] + 2 * b[i] + b[i + 1]) / 4.0).roundToInt()
}

/** 手前の点より低くならないようにする */
private fun monotonic(b: List<Int>): List<Int> {
    val out = b.toMutableList()
    for (i in 1 until out.size) if (out[i] < out[i - 1]) out[i] = out[i - 1]
    return out
}

@Composable
private fun FreeCurveEditor(
    bank: List<Int>,
    selected: Int,
    onSelect: (Int) -> Unit,
    onSet: (Map<Int, Int>) -> Unit,
) {
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outline
    val negative = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
    val select by rememberUpdatedState(onSelect)
    val set by rememberUpdatedState(onSet)
    val yMin = (MappingConfig.BANK_MIN - MappingConfig.BANK_ZERO).toFloat()
    val yMax = (MappingConfig.BANK_MAX - MappingConfig.BANK_ZERO).toFloat()
    val last = remember { IntArray(2) { -1 } } // ドラッグ中の直前の点と値

    fun nearest(plot: Plot, px: Float): Int =
        (plot.input(px) / 12.5f).roundToInt().coerceIn(0, MappingConfig.BANK_POINTS - 1)

    Canvas(
        Modifier.fillMaxWidth().height(260.dp)
            .pointerInput(Unit) {
                detectTapGestures { pos ->
                    val plot = Plot(Size(size.width.toFloat(), size.height.toFloat()), this, yMin, yMax)
                    select(nearest(plot, pos.x))
                }
            }
            .pointerInput(Unit) {
                fun apply(pos: Offset) {
                    val plot = Plot(Size(size.width.toFloat(), size.height.toFloat()), this, yMin, yMax)
                    val idx = nearest(plot, pos.x)
                    val value = (plot.output(pos.y).roundToInt() + MappingConfig.BANK_ZERO)
                        .coerceIn(MappingConfig.BANK_MIN, MappingConfig.BANK_MAX)
                    val changes = HashMap<Int, Int>()
                    changes[idx] = value
                    // 速くなぞって点を飛ばしたときは、間の点も直線でつなぐ
                    val (li, lv) = last[0] to last[1]
                    if (li >= 0 && abs(idx - li) > 1) {
                        val dir = if (idx > li) 1 else -1
                        var i = li + dir
                        while (i != idx) {
                            val t = (i - li).toFloat() / (idx - li)
                            changes[i] = (lv + (value - lv) * t).roundToInt()
                            i += dir
                        }
                    }
                    last[0] = idx
                    last[1] = value
                    select(idx)
                    set(changes)
                }
                detectDragGestures(
                    onDragStart = { pos ->
                        last[0] = -1
                        apply(pos)
                    },
                    onDragEnd = { last[0] = -1 },
                    onDragCancel = { last[0] = -1 },
                    onDrag = { change, _ ->
                        change.consume()
                        apply(change.position)
                    },
                )
            },
    ) {
        val plot = Plot(size, this, yMin, yMax)
        drawGrid(plot, grid, negative)
        if (bank.size != MappingConfig.BANK_POINTS) return@Canvas
        val path = Path()
        bank.forEachIndexed { i, v ->
            val x = plot.x(i * 12.5f)
            val y = plot.y((v - MappingConfig.BANK_ZERO).toFloat())
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, line, style = Stroke(width = 5f))
        bank.forEachIndexed { i, v ->
            val c = Offset(plot.x(i * 12.5f), plot.y((v - MappingConfig.BANK_ZERO).toFloat()))
            if (i == selected) {
                drawCircle(line.copy(alpha = 0.25f), radius = 18.dp.toPx(), center = c)
                drawCircle(line, radius = 10.dp.toPx(), center = c)
                drawCircle(Color.White, radius = 4.dp.toPx(), center = c)
            } else {
                drawCircle(line, radius = 7.dp.toPx(), center = c)
            }
        }
    }
    Hint("横: 傾けた量 0〜100% / 縦: 出力。色の付いた帯は「反応なし」の領域です。")
}
