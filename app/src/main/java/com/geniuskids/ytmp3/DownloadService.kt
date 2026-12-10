package com.geniuskids.ytmp3

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/** خدمة في الخلفية: التحميل يستمر حتى لو خرجت من التطبيق */
class DownloadService : Service() {

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_QUALITY = "quality"
        const val EXTRA_PLAYLIST = "playlist"
        const val ACTION_CANCEL = "cancel"
        private const val PROCESS_ID = "salim_mp3"
        private const val CHANNEL = "downloads"
        private const val NOTIF_ID = 77
        private const val NOTIF_DONE = 78

        fun start(ctx: Context, url: String, quality: Int, playlist: Boolean) {
            val i = Intent(ctx, DownloadService::class.java)
                .putExtra(EXTRA_URL, url).putExtra(EXTRA_QUALITY, quality).putExtra(EXTRA_PLAYLIST, playlist)
            ctx.startForegroundService(i)
        }

        fun cancel(ctx: Context) {
            ctx.startService(Intent(ctx, DownloadService::class.java).setAction(ACTION_CANCEL))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    @Volatile private var cancelled = false
    private var lastNotifProgress = -2

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        if (intent?.action == ACTION_CANCEL) {
            cancelled = true
            try { YoutubeDL.getInstance().destroyProcessById(PROCESS_ID) } catch (_: Exception) {}
            if (job?.isActive != true) stopEverything()
            return START_NOT_STICKY
        }
        val url = intent?.getStringExtra(EXTRA_URL)
        if (url == null || job?.isActive == true) return START_NOT_STICKY

        val quality = intent.getIntExtra(EXTRA_QUALITY, 192)
        val playlist = intent.getBooleanExtra(EXTRA_PLAYLIST, false)
        cancelled = false
        ServiceCompat.startForeground(
            this, NOTIF_ID, progressNotif("جاري التحضير…", "", -1),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
        job = scope.launch { runDownload(url, quality, playlist) }
        return START_NOT_STICKY
    }

    private fun runDownload(url: String, quality: Int, playlist: Boolean) {
        val tmp = File(cacheDir, "dl").apply { deleteRecursively(); mkdirs() }
        DownloadBus.set(DlState(running = true, status = "جاري تجهيز المحرك…"))
        var saved = 0
        try {
            Engine.init(this)
            DownloadBus.update { it.copy(status = "جاري قراءة الرابط…") }

            val req = YoutubeDLRequest(url).apply {
                addOption("-x")
                addOption("--audio-format", "mp3")
                addOption("--audio-quality", "${quality}K")
                addOption("--embed-metadata")
                addOption("--no-mtime")
                addOption("--trim-filenames", "120")
                if (playlist) {
                    addOption("--yes-playlist")
                    addOption("--ignore-errors")
                    addOption("-o", tmp.absolutePath + "/%(playlist_title)s/%(playlist_index)03d - %(title)s.%(ext)s")
                } else {
                    addOption("--no-playlist")
                    addOption("-o", tmp.absolutePath + "/%(title)s.%(ext)s")
                }
            }

            val itemRe = Regex("Downloading (?:item|video) (\\d+) of (\\d+)")
            YoutubeDL.getInstance().execute(req, PROCESS_ID) { progress, _, line ->
                var title: String? = null
                var item: String? = null
                var status: String? = null
                itemRe.find(line)?.let { item = "${it.groupValues[1]}/${it.groupValues[2]}" }
                when {
                    line.startsWith("[download] Destination:") -> {
                        title = File(line.substringAfter("Destination:").trim()).nameWithoutExtension
                            .replace(Regex("^\\d{3} - "), "")
                        status = "جاري التحميل…"
                    }
                    line.startsWith("[ExtractAudio]") -> status = "جاري التحويل إلى MP3…"
                    line.startsWith("[Metadata]") -> status = "إضافة المعلومات…"
                }
                val p = progress.toInt()
                DownloadBus.update {
                    it.copy(
                        title = title ?: it.title,
                        item = item ?: it.item,
                        status = status ?: if (p in 0..100) "جاري التحميل… $p%" else it.status,
                        progress = if (p in 0..100) p else it.progress
                    )
                }
                if (p != lastNotifProgress && (p % 2 == 0 || title != null)) {
                    lastNotifProgress = p
                    val s = DownloadBus.state.value
                    notify(NOTIF_ID, progressNotif(s.title.ifBlank { "جاري التحميل" }, s.item, s.progress))
                }
            }
        } catch (e: Exception) {
            if (!cancelled && !playlist) {
                finish("فشل التحميل: " + friendly(e), error = true, count = 0)
                tmp.deleteRecursively(); return
            }
        }

        if (cancelled) {
            finish("تم إلغاء التحميل", error = true, count = 0)
            tmp.deleteRecursively(); return
        }

        // نقل الملفات إلى مجلد الموسيقى وتسجيلها في السجل
        try {
            DownloadBus.update { it.copy(status = "جاري الحفظ…", progress = -1) }
            val files = tmp.walkTopDown().filter { it.isFile && it.extension.equals("mp3", true) }
                .sortedBy { it.path }.toList()
            for (f in files) {
                val sub = if (f.parentFile != tmp) f.parentFile?.name else null
                val uri = Saver.saveToMusic(this, f, sub)
                val title = f.nameWithoutExtension.replace(Regex("^\\d{3} - "), "")
                HistoryStore.add(this, HistoryItem(title, uri.toString(), System.currentTimeMillis(), quality))
                saved++
            }
            if (saved == 0) finish("لم يتم الحصول على أي ملف — جرّب تحديث المحرك من القائمة", true, 0)
            else finish("تم حفظ $saved ملف في Music/${Saver.ROOT} ✓", false, saved)
        } catch (e: Exception) {
            finish("خطأ أثناء الحفظ: " + friendly(e), true, saved)
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun friendly(e: Exception): String {
        val m = e.message ?: e.javaClass.simpleName
        return when {
            m.contains("Unable to resolve host", true) || m.contains("network", true) -> "تحقق من الاتصال بالإنترنت"
            m.contains("Sign in to confirm", true) -> "يوتيوب طلب التحقق — حدّث المحرك وحاول لاحقاً"
            m.contains("Private video", true) -> "الفيديو خاص"
            m.contains("Video unavailable", true) -> "الفيديو غير متاح"
            m.contains("Unsupported URL", true) -> "الرابط غير مدعوم"
            else -> m.lines().lastOrNull { it.contains("ERROR") }?.substringAfter("ERROR:")?.trim()?.take(160)
                ?: m.take(160)
        }
    }

    private fun finish(msg: String, error: Boolean, count: Int) {
        DownloadBus.set(
            DlState(running = false, status = msg, error = error, finishedCount = count,
                progress = if (error) -1 else 100, stamp = System.currentTimeMillis())
        )
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(if (error) android.R.drawable.stat_notify_error else android.R.drawable.stat_sys_download_done)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(msg)
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .build()
        notify(NOTIF_DONE, n)
        stopEverything()
    }

    private fun stopEverything() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun progressNotif(title: String, item: String, progress: Int) =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(if (item.isNotBlank()) "($item) $title" else title)
            .setContentText(if (progress >= 0) "$progress%" else "…")
            .setProgress(100, progress.coerceAtLeast(0), progress < 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp())
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel, "إلغاء",
                PendingIntent.getService(
                    this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .build()

    private fun openApp() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun notify(id: Int, n: android.app.Notification) {
        try { getSystemService(NotificationManager::class.java).notify(id, n) } catch (_: SecurityException) {}
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "التحميلات", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
