package dev.flydroid.pad

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/**
 * 読み取り専用の窓口。call("current") で、今のライト設定(LedConfig の中身そのまま)と
 * プロファイル番号・接続中かどうかを返す。書き込みは受け付けない。
 */
class LightsProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != "current") return null
        val ctx = context ?: return null
        val s = LightsShare.snapshot(ctx)
        val out = Bundle()
        out.putInt("version", 1)
        if (s != null) {
            s.blob?.let { out.putByteArray("blob", it) }
            out.putInt("slot", s.slot)
            out.putBoolean("connected", s.connected)
            out.putLong("updated", s.updated)
        }
        return out
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
