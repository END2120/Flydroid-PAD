package dev.flydroid.pad

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * プロファイルとライト設定のバックアップ。読み込むたびに、内容が新しければ保存する。
 * Vader 5 Pro への書き込みはまだ実機での確認例が少ないので、いつでも戻せるようにしておく。
 */
object Backups {
    private const val KEEP = 60

    data class Entry(val file: File, val kind: String, val slot: Int, val time: Long, val title: String) {
        val label: String
            get() {
                val t = SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.JAPAN).format(Date(time))
                val what = if (kind == "led") "ライト" else "プロファイル"
                val name = if (title.isNotBlank()) "「$title」" else ""
                return "$what ${slot + 1} $name  $t"
            }
    }

    private fun dir(ctx: Context) = File(ctx.filesDir, "backups").also { it.mkdirs() }

    /** 同じ内容が既にあれば何もしない */
    fun save(ctx: Context, kind: String, slot: Int, data: ByteArray, title: String = ""): Boolean {
        val d = dir(ctx)
        val existing = d.listFiles { f -> f.name.startsWith("${kind}_s${slot + 1}_") } ?: emptyArray()
        if (existing.any { runCatching { it.readBytes().contentEquals(data) }.getOrDefault(false) }) return false
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val safeTitle = title.filter { it.isLetterOrDigit() }.take(12)
        File(d, "${kind}_s${slot + 1}_${stamp}_$safeTitle.bin").writeBytes(data)
        prune(d)
        return true
    }

    private fun prune(d: File) {
        val files = d.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(KEEP).forEach { it.delete() }
    }

    fun list(ctx: Context): List<Entry> {
        val files = dir(ctx).listFiles() ?: return emptyList()
        return files.mapNotNull { f ->
            val parts = f.nameWithoutExtension.split("_")
            if (parts.size < 3) return@mapNotNull null
            val slot = parts[1].removePrefix("s").toIntOrNull()?.minus(1) ?: return@mapNotNull null
            Entry(f, parts[0], slot, f.lastModified(), parts.getOrNull(3) ?: "")
        }.sortedByDescending { it.time }
    }

    fun delete(entry: Entry) {
        entry.file.delete()
    }
}
