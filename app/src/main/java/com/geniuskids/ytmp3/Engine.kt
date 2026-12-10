package com.geniuskids.ytmp3

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL

/** تهيئة محرك yt-dlp و ffmpeg مرة واحدة فقط */
object Engine {
    @Volatile private var ready = false

    @Synchronized
    fun init(ctx: Context) {
        if (ready) return
        YoutubeDL.getInstance().init(ctx.applicationContext)
        FFmpeg.getInstance().init(ctx.applicationContext)
        ready = true
    }

    /** تحديث yt-dlp (ضروري لأن يوتيوب يغيّر موقعه باستمرار) */
    fun update(ctx: Context): String {
        init(ctx)
        val status = YoutubeDL.getInstance()
            .updateYoutubeDL(ctx.applicationContext, YoutubeDL.UpdateChannel.STABLE)
        return status?.name ?: "UNKNOWN"
    }

    fun version(ctx: Context): String =
        try { init(ctx); YoutubeDL.getInstance().version(ctx.applicationContext) ?: "?" } catch (e: Exception) { "?" }
}
