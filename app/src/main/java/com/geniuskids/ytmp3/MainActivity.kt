package com.geniuskids.ytmp3

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var urlInput: TextInputEditText
    private lateinit var chips: ChipGroup
    private lateinit var playlistSwitch: MaterialSwitch
    private lateinit var btnDownload: MaterialButton
    private lateinit var progressCard: View
    private lateinit var tvTitle: TextView
    private lateinit var tvStatus: TextView
    private lateinit var bar: LinearProgressIndicator
    private lateinit var btnCancel: MaterialButton
    private lateinit var emptyText: TextView
    private lateinit var adapter: HistoryAdapter

    private lateinit var playerBar: View
    private lateinit var tvNow: TextView
    private lateinit var btnPlay: ImageButton
    private lateinit var seek: SeekBar
    private lateinit var tvTime: TextView
    private var player: MediaPlayer? = null
    private var playingList: List<HistoryItem> = emptyList()
    private var playingIndex = -1
    private val handler = Handler(Looper.getMainLooper())

    private var lastAutoPasted: String? = null
    private var lastStamp = 0L
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    private val ytRegex = Regex(
        "https?://(?:www\\.|m\\.|music\\.)?(?:youtube\\.com|youtu\\.be)/\\S+", RegexOption.IGNORE_CASE
    )

    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val storagePerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startDownload() else toast("يجب السماح بالتخزين لحفظ الملفات")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        setSupportActionBar(findViewById<MaterialToolbar>(R.id.toolbar))

        urlInput = findViewById(R.id.urlInput)
        chips = findViewById(R.id.qualityChips)
        playlistSwitch = findViewById(R.id.playlistSwitch)
        btnDownload = findViewById(R.id.btnDownload)
        progressCard = findViewById(R.id.progressCard)
        tvTitle = findViewById(R.id.tvTitle)
        tvStatus = findViewById(R.id.tvStatus)
        bar = findViewById(R.id.progressBar)
        btnCancel = findViewById(R.id.btnCancel)
        emptyText = findViewById(R.id.emptyText)
        playerBar = findViewById(R.id.playerBar)
        tvNow = findViewById(R.id.tvNow)
        btnPlay = findViewById(R.id.btnPlay)
        seek = findViewById(R.id.seek)
        tvTime = findViewById(R.id.tvTime)

        // الجودة المحفوظة
        when (prefs.getInt("quality", 192)) {
            128 -> chips.check(R.id.q128)
            320 -> chips.check(R.id.q320)
            else -> chips.check(R.id.q192)
        }
        chips.setOnCheckedStateChangeListener { _, _ -> prefs.edit().putInt("quality", quality()).apply() }

        findViewById<MaterialButton>(R.id.btnPaste).setOnClickListener { pasteFromClipboard(true) }
        findViewById<MaterialButton>(R.id.btnClear).setOnClickListener { urlInput.setText("") }
        btnDownload.setOnClickListener { onDownloadClicked() }
        btnCancel.setOnClickListener { DownloadService.cancel(this) }

        urlInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                if (s?.contains("list=") == true && !playlistSwitch.isChecked) playlistSwitch.isChecked = true
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        adapter = HistoryAdapter(onPlay = { play(it) }, onLong = { askDelete(it) })
        findViewById<RecyclerView>(R.id.historyList).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
        }
        refreshHistory()

        btnPlay.setOnClickListener { togglePlay() }
        findViewById<ImageButton>(R.id.btnNext).setOnClickListener { step(1) }
        findViewById<ImageButton>(R.id.btnPrev).setOnClickListener { step(-1) }
        findViewById<ImageButton>(R.id.btnClosePlayer).setOnClickListener { stopPlayer() }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) player?.seekTo(p)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                DownloadBus.state.collect { render(it) }
            }
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)

        handleShare(intent)
        warmUpEngine()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /** استقبال رابط من زر "مشاركة" في يوتيوب */
    private fun handleShare(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        val text = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val link = ytRegex.find(text)?.value
        if (link == null) { toast("الرابط المُشارك ليس من يوتيوب"); return }
        urlInput.setText(link)
        lastAutoPasted = link
        playlistSwitch.isChecked = link.contains("list=")
        if (!DownloadBus.state.value.running) onDownloadClicked()
    }

    /** لصق تلقائي عند فتح التطبيق إذا كان في الحافظة رابط يوتيوب */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && urlInput.text.isNullOrBlank()) pasteFromClipboard(false)
    }

    private fun pasteFromClipboard(manual: Boolean) {
        val cm = getSystemService(ClipboardManager::class.java)
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        val link = text?.let { ytRegex.find(it)?.value }
        if (link == null) { if (manual) toast("لا يوجد رابط يوتيوب في الحافظة"); return }
        if (!manual && link == lastAutoPasted) return
        lastAutoPasted = link
        urlInput.setText(link)
        playlistSwitch.isChecked = link.contains("list=")
        if (!manual) toast("تم لصق الرابط تلقائياً ✓")
    }

    private fun quality() = when (chips.checkedChipId) {
        R.id.q128 -> 128
        R.id.q320 -> 320
        else -> 192
    }

    private fun onDownloadClicked() {
        val url = urlInput.text?.toString()?.trim().orEmpty()
        if (!ytRegex.matches(url) && ytRegex.find(url) == null) {
            urlInput.error = "ضع رابط فيديو يوتيوب صحيح"
            return
        }
        if (Build.VERSION.SDK_INT <= 28 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            storagePerm.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE); return
        }
        startDownload()
    }

    private fun startDownload() {
        val url = ytRegex.find(urlInput.text.toString())?.value ?: return
        var link = url
        // بدون تفعيل القائمة: نحذف list= حتى لا يُحمّل إلا الفيديو
        if (!playlistSwitch.isChecked && link.contains("watch?")) {
            link = link.replace(Regex("[&?]list=[^&]*"), "").replace(Regex("[&?]index=[^&]*"), "")
        }
        DownloadService.start(this, link, quality(), playlistSwitch.isChecked)
    }

    private fun render(s: DlState) {
        val showCard = s.running || s.status.isNotBlank()
        progressCard.visibility = if (showCard) View.VISIBLE else View.GONE
        btnDownload.isEnabled = !s.running
        btnDownload.text = if (s.running) "جاري التحميل…" else "تحميل MP3"
        btnCancel.visibility = if (s.running) View.VISIBLE else View.GONE
        tvTitle.text = when {
            s.item.isNotBlank() && s.title.isNotBlank() -> "(${s.item})  ${s.title}"
            s.title.isNotBlank() -> s.title
            s.running -> "…"
            else -> if (s.error) "لم يكتمل التحميل" else "اكتمل التحميل"
        }
        tvStatus.text = s.status
        tvStatus.setTextColor(
            ContextCompat.getColor(this, if (s.error && !s.running) R.color.error else R.color.text_secondary)
        )
        if (s.running && s.progress < 0) {
            if (!bar.isIndeterminate) { bar.visibility = View.INVISIBLE; bar.isIndeterminate = true; bar.visibility = View.VISIBLE }
        } else {
            if (bar.isIndeterminate) { bar.visibility = View.INVISIBLE; bar.isIndeterminate = false; bar.visibility = View.VISIBLE }
            bar.setProgressCompat(s.progress.coerceIn(0, 100), true)
        }
        bar.visibility = if (s.running || !s.error) View.VISIBLE else View.GONE
        if (!s.running && s.stamp != lastStamp) {
            lastStamp = s.stamp
            refreshHistory()
            if (!s.error) urlInput.setText("")
        }
    }

    private fun refreshHistory() {
        val list = HistoryStore.load(this)
        adapter.submit(list)
        emptyText.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.historyHeader).text = "سجل التحميلات (${list.size})"
    }

    // ───────────── المشغل المدمج ─────────────
    private fun play(item: HistoryItem) {
        playingList = HistoryStore.load(this)
        playingIndex = playingList.indexOfFirst { it.uri == item.uri && it.time == item.time }
        startTrack(item)
    }

    private fun startTrack(item: HistoryItem) {
        player?.release()
        player = null
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            )
            mp.setDataSource(this, Uri.parse(item.uri))
            mp.setOnPreparedListener {
                it.start()
                seek.max = it.duration
                btnPlay.setImageResource(R.drawable.ic_pause)
                handler.post(ticker)
            }
            mp.setOnCompletionListener { step(1) }
            mp.prepareAsync()
            player = mp
            tvNow.text = item.title
            playerBar.visibility = View.VISIBLE
            adapter.playingUri = item.uri
        } catch (e: Exception) {
            toast("الملف غير موجود — ربما حُذف من الهاتف")
        }
    }

    private fun togglePlay() {
        val p = player ?: return
        if (p.isPlaying) { p.pause(); btnPlay.setImageResource(R.drawable.ic_play) }
        else { p.start(); btnPlay.setImageResource(R.drawable.ic_pause); handler.post(ticker) }
    }

    private fun step(d: Int) {
        if (playingList.isEmpty()) return
        val n = playingIndex + d
        if (n !in playingList.indices) {
            btnPlay.setImageResource(R.drawable.ic_play); return
        }
        playingIndex = n
        startTrack(playingList[n])
    }

    private fun stopPlayer() {
        handler.removeCallbacks(ticker)
        player?.release(); player = null
        playerBar.visibility = View.GONE
        adapter.playingUri = null
    }

    private val ticker = object : Runnable {
        override fun run() {
            val p = player ?: return
            try {
                seek.progress = p.currentPosition
                tvTime.text = "${mmss(p.currentPosition)} / ${mmss(p.duration)}"
                if (p.isPlaying) handler.postDelayed(this, 500)
            } catch (_: IllegalStateException) {}
        }
    }

    private fun mmss(ms: Int): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

    private fun askDelete(item: HistoryItem) {
        MaterialAlertDialogBuilder(this)
            .setTitle(item.title)
            .setItems(arrayOf("تشغيل", "مشاركة الملف", "حذف من السجل")) { _, w ->
                when (w) {
                    0 -> play(item)
                    1 -> share(item)
                    2 -> { HistoryStore.remove(this, item); refreshHistory() }
                }
            }.show()
    }

    private fun share(item: HistoryItem) {
        val uri = Uri.parse(item.uri)
        if (uri.scheme != "content") { toast("المشاركة متاحة على أندرويد 10 فما فوق"); return }
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("audio/mpeg").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "مشاركة"
        ))
    }

    // ───────────── المحرك ─────────────
    private fun warmUpEngine() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                Engine.init(this@MainActivity)
                val day = 24 * 3600 * 1000L
                if (System.currentTimeMillis() - prefs.getLong("lastUpdate", 0) > day) {
                    Engine.update(this@MainActivity)
                    prefs.edit().putLong("lastUpdate", System.currentTimeMillis()).apply()
                }
            } catch (_: Exception) { }
        }
    }

    private fun manualUpdate() {
        toast("جاري تحديث المحرك…")
        lifecycleScope.launch {
            val msg = withContext(Dispatchers.IO) {
                try {
                    val r = Engine.update(this@MainActivity)
                    prefs.edit().putLong("lastUpdate", System.currentTimeMillis()).apply()
                    if (r.contains("ALREADY")) "المحرك محدّث بالفعل ✓" else "تم التحديث ✓"
                } catch (e: Exception) { "فشل التحديث: ${e.message?.take(80)}" }
            }
            toast(msg)
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu); return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_update -> manualUpdate()
            R.id.action_clear -> MaterialAlertDialogBuilder(this)
                .setMessage("مسح كل السجل؟ (الملفات تبقى في مجلد Music/SalimMP3)")
                .setPositiveButton("مسح") { _, _ -> HistoryStore.clear(this); refreshHistory() }
                .setNegativeButton("إلغاء", null).show()
            R.id.action_about -> lifecycleScope.launch {
                val v = withContext(Dispatchers.IO) { Engine.version(this@MainActivity) }
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle(getString(R.string.app_name))
                    .setMessage(
                        "الإصدار 1.0\nمحرك yt-dlp: $v\n\nالملفات تُحفظ في: Music/SalimMP3\n\n" +
                            "استعمله للمحتوى الذي تملك حق تحميله.\n\nSalim Bouzenad — Développeur de programmes\nGenius Kids Academy"
                    )
                    .setPositiveButton("حسناً", null).show()
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        player?.release()
        super.onDestroy()
    }
}
