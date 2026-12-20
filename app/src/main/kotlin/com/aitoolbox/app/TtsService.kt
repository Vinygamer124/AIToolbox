package com.aitoolbox.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.aitoolbox.app.asr.ModelStore
import com.aitoolbox.app.tts.Dsp
import com.aitoolbox.app.tts.RefAudio
import com.aitoolbox.app.tts.TtsCatalog
import com.aitoolbox.app.tts.TtsEngine
import com.aitoolbox.app.tts.TtsEngineKind
import com.aitoolbox.app.tts.TtsEngines
import com.aitoolbox.app.tts.TtsKind
import com.aitoolbox.app.tts.TtsOptions
import com.aitoolbox.app.tts.VoiceMimic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/** Đọc văn bản trong foreground service để không bị hệ thống giết khi tắt màn hình (mô hình nặng chạy lâu). */
class TtsService : Service() {
    companion object {
        const val ACTION_START = "start"
        const val ACTION_CANCEL = "cancel"
        private const val CH = "aitoolbox_tts"
        private const val NID = 44

        /** mode: "preset" (giọng có sẵn) | "lite" (mô phỏng nhẹ trên giọng có sẵn) | "neural" (Chatterbox). */
        fun start(
            ctx: Context, mode: String, modelId: String, text: String, voice: String?, speed: Float,
            strength: Float, exaggeration: Float, refUri: Uri?,
        ) {
            val i = Intent(ctx, TtsService::class.java).setAction(ACTION_START)
                .putExtra("mode", mode).putExtra("model", modelId).putExtra("text", text)
                .putExtra("voice", voice).putExtra("speed", speed).putExtra("strength", strength)
                .putExtra("exag", exaggeration).putExtra("ref", refUri?.toString())
            androidx.core.content.ContextCompat.startForegroundService(ctx, i)
        }

        fun outFile(ctx: Context) = File(File(ctx.filesDir, "tts").apply { mkdirs() }, "result.wav")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var wake: PowerManager.WakeLock? = null
    private var running = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> { TtsState.cancel = true; return START_NOT_STICKY }
            ACTION_START -> {
                if (running) return START_NOT_STICKY
                running = true
                createChannel()
                ServiceCompat.startForeground(this, NID, notif("Đang chuẩn bị…", 0, true), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                val mode = intent.getStringExtra("mode") ?: "preset"
                val model = intent.getStringExtra("model")
                val text = intent.getStringExtra("text") ?: ""
                val voice = intent.getStringExtra("voice")
                val speed = intent.getFloatExtra("speed", 1f)
                val strength = intent.getFloatExtra("strength", 0.7f)
                val exag = intent.getFloatExtra("exag", 0.5f)
                val ref = intent.getStringExtra("ref")?.let(Uri::parse)
                scope.launch { run(mode, model, text, voice, speed, strength, exag, ref) }
            }
        }
        return START_NOT_STICKY
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CH, "Đọc văn bản (TTS)", NotificationManager.IMPORTANCE_LOW))
    }

    private fun notif(text: String, progress: Int, indeterminate: Boolean = false): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancel = PendingIntent.getService(
            this, 3, Intent(this, TtsService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("AI Toolbox · Giọng đọc")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setProgress(100, progress, indeterminate)
            .addAction(0, "Huỷ", cancel)
            .build()
    }

    private fun update(text: String, pct: Int) {
        getSystemService(NotificationManager::class.java).notify(NID, notif(text, pct))
    }

    private fun set(f: (TtsJob) -> TtsJob) { TtsState.job.value = f(TtsState.job.value) }

    private fun run(mode: String, modelId: String?, text: String, voice: String?, speed: Float, strength: Float, exag: Float, ref: Uri?) {
        val prefs = Prefs(this)
        TtsCatalog.loadCustom(prefs.ttsCustom)
        val spec = TtsCatalog.byId(modelId)
        var engine: TtsEngine? = null
        val out = outFile(this)
        TtsState.cancel = false
        val perf = PerfMonitor(this, prefs.thermalThrottle)
        wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AIToolbox:tts").apply { acquire(2 * 60 * 60 * 1000L) }
        var ok = false
        try {
            if (spec == null) error("Chưa chọn mô hình")
            val store = ModelStore(this)
            if (!store.isInstalled(spec)) error("Mô hình chưa được tải")
            if (mode == "neural" && !spec.canClone) error("Mô hình này không nhân bản giọng")
            if (mode != "neural" && spec.kind != TtsKind.PRESET) error("Hãy chọn mô hình giọng có sẵn")
            if (mode == "lite" && spec.engine == TtsEngineKind.CHATTERBOX) error("Mô phỏng nhẹ cần mô hình nhẹ hơn Chatterbox")
            if (mode != "preset" && ref == null) error("Chưa chọn âm thanh giọng mẫu")
            var threads = prefs.threads
            if (perf.powerSaver) threads = maxOf(1, threads / 2)

            out.delete()
            set { TtsJob(TtsPhase.LOADING, 0f, "Nạp mô hình ${spec.name}…") }
            update("Nạp mô hình…", 0)

            var refDecoded: RefAudio.Decoded? = null
            val dir = store.dir(spec)
            // Chatterbox ở chế độ "giọng có sẵn" dùng default_voice.wav làm giọng mẫu.
            val builtIn = mode == "preset" && spec.engine == TtsEngineKind.CHATTERBOX
            if (mode != "preset" || builtIn) {
                set { it.copy(message = "Đọc giọng mẫu…") }
                val src = if (builtIn) Uri.fromFile(File(dir, "default_voice.wav")) else ref!!
                refDecoded = RefAudio.decode(this, src, if (mode == "lite") 20 else 10) { TtsState.cancel }
            }
            engine = if (mode == "neural" || builtIn) {
                val r24 = Dsp.resample(refDecoded!!.pcm, refDecoded.sampleRate, 24000)
                TtsEngines.create(spec, dir, threads, r24)
            } else TtsEngines.create(spec, dir, threads)

            val t0 = System.nanoTime()
            set { it.copy(phase = TtsPhase.RUNNING, progress = 0f, message = "Đang đọc…") }
            var lastPct = -1
            var pcm = engine.synthesize(text, TtsOptions(speed, voice, exag), { TtsState.cancel }) { p, msg ->
                val pct = (p * 100).toInt()
                if (pct != lastPct) {                       // chỉ nghỉ khi nóng + cập nhật UI mỗi khi % đổi
                    lastPct = pct
                    perf.waitIfNeeded { TtsState.cancel }
                    set { it.copy(progress = p, message = msg) }
                    update(msg, pct)
                }
            }
            if (TtsState.cancel) error("Đã huỷ")
            if (mode == "lite") {
                set { it.copy(message = "Mô phỏng giọng mẫu…", progress = 0.95f) }
                update("Mô phỏng giọng mẫu…", 95)
                pcm = VoiceMimic.apply(pcm, engine.sampleRate, refDecoded!!.pcm, refDecoded.sampleRate, strength)
            }
            Dsp.normalize(pcm, 0.92f)
            Dsp.writeWav(out, pcm, engine.sampleRate)
            val audioSec = pcm.size.toFloat() / engine.sampleRate
            val procSec = (System.nanoTime() - t0) / 1e9f
            ok = true
            set {
                TtsJob(
                    TtsPhase.DONE, 1f, "Hoàn tất", null, out.absolutePath,
                    "%.1f giây âm thanh · xử lý %.1f giây (x%.2f thời gian thực)".format(audioSec, procSec, if (procSec > 0) audioSec / procSec else 0f),
                )
            }
        } catch (e: Throwable) {
            val msg = if (TtsState.cancel) "Đã huỷ"
            else if (e is OutOfMemoryError) "Hết bộ nhớ — chọn mô hình nhẹ hơn hoặc giảm số luồng"
            else (e.message ?: e.javaClass.simpleName)
            set { TtsJob(TtsPhase.ERROR, 0f, "Lỗi", msg) }
        } finally {
            runCatching { engine?.close() }
            if (!ok) runCatching { out.delete() }
            runCatching { wake?.release() }
            running = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
