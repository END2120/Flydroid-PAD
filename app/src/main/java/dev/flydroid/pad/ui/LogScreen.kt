package dev.flydroid.pad.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.flydroid.pad.AppLog
import dev.flydroid.pad.Pad

@Composable
fun LogScreen() {
    val context = LocalContext.current
    val state = rememberLazyListState()
    val count = AppLog.lines.size
    LaunchedEffect(count) {
        if (count > 0) state.scrollToItem(count - 1)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        SwitchRow(
            "通信内容を記録する (HEX)",
            AppLog.traceTraffic.value,
            { AppLog.traceTraffic.value = it },
            description = "うまく動かないときの調査用です。送受信したパケットをそのまま記録します。",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            OutlinedButton(onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Flydroid PAD log", AppLog.dump()))
                Pad.message = "ログをコピーしました"
            }) { Text("コピー") }
            OutlinedButton(onClick = { AppLog.clear() }) { Text("消去") }
        }
        LazyColumn(state = state, modifier = Modifier.fillMaxWidth().weight(1f)) {
            items(AppLog.lines) { line ->
                Text(
                    line,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    color = when {
                        " E " in line -> MaterialTheme.colorScheme.error
                        " W " in line -> MaterialTheme.colorScheme.tertiary
                        " T " in line -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
    }
}
