package com.geniuskids.ytmp3

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

/** نسخ ملف MP3 إلى مجلد Music/SalimMP3 العام في الهاتف */
object Saver {
    const val ROOT = "SalimMP3"

    fun saveToMusic(ctx: Context, src: File, subFolder: String?): Uri {
        val sub = subFolder?.let { clean(it) }?.takeIf { it.isNotBlank() }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rel = Environment.DIRECTORY_MUSIC + "/" + ROOT + (sub?.let { "/$it" } ?: "")
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, src.name)
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
                put(MediaStore.Audio.Media.RELATIVE_PATH, rel)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val resolver = ctx.contentResolver
            val col = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(col, values) ?: throw IOException("تعذّر إنشاء الملف")
            resolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } }
                ?: throw IOException("تعذّر الكتابة")
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } else {
            @Suppress("DEPRECATION")
            var dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), ROOT)
            if (sub != null) dir = File(dir, sub)
            dir.mkdirs()
            var dest = File(dir, src.name)
            var i = 1
            while (dest.exists()) { dest = File(dir, "${src.nameWithoutExtension} ($i).mp3"); i++ }
            src.copyTo(dest)
            MediaScannerConnection.scanFile(ctx, arrayOf(dest.path), arrayOf("audio/mpeg"), null)
            Uri.fromFile(dest)
        }
    }

    private fun clean(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(80)
}
