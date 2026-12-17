package com.subtitleai.app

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
import com.subtitleai.app.asr.AudioExtractor
import com.subtitleai.app.asr.Cue
import com.subtitleai.app.asr.CtcEngine
import com.subtitleai.app.asr.EngineKind
import com.subtitleai.app.asr.ModelCatalog
import com.subtitleai.app.asr.ModelStore
import com.subtitleai.app.asr.PcmFile
import com.subtitleai.app.asr.SpeechEngine
import com.subtitleai.app.asr.Srt
import com.subtitleai.app.asr.WhisperEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/** Chạy nhận dạng trong foreground service để không bị hệ thống giết khi tắt màn hình. */
class TranscribeService : Service() {
    companion object {
        const val ACTION_START = "start"
        const val ACTION_CANCEL = "cancel"
        private const val CH = "subtitleai_job"
        private const val NID = 42

        fun start(ctx: Context, uri: Uri, modelId: String) {
            val i = Intent(ctx, TranscribeService::class.java).setAction(ACTION_START)
                .putExtra("uri", uri.toString()).putExtra("model", modelId)
            androidx.core.content.ContextCompat.startForegroundService(ctx, i)
        }

        fun outputFile(ctx: Context) = File(File(ctx.filesDir, "output").apply { mkdirs() }, "subtitles.srt")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var wake: PowerManager.WakeLock? = null
    private var running = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> { JobState.cancel = true; return START_NOT_STICKY }
            ACTION_START -> {
                if (running) return START_NOT_STICKY
                running = true
                createChannel()
                ServiceCompat.startForeground(
                    this, NID, notif("Đang chuẩn bị…", 0, true),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
                val uri = Uri.parse(intent.getStringExtra("uri"))
                val modelId = intent.getStringExtra("model")
                scope.launch { run(uri, modelId) }
            }
        }
        return START_NOT_STICKY
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Tạo phụ đề", NotificationManager.IMPORTANCE_LOW))
    }

    private fun notif(text: String, progress: Int, indeterminate: Boolean = false): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, TranscribeService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Subtitle AI")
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

    private fun set(f: (Job) -> Job) { JobState.job.value = f(JobState.job.value) }

    private fun run(uri: Uri, modelId: String?) {
        val prefs = Prefs(this)
        val spec = ModelCatalog.byId(modelId)
        val pcmFile = File(cacheDir, "audio16k.pcm")
        var engine: SpeechEngine? = null
        var pcm: PcmFile? = null
        JobState.cancel = false
        val perf = PerfMonitor(this, prefs.thermalThrottle)
        wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SubtitleAI:job").apply { acquire(4 * 60 * 60 * 1000L) }
        try {
            if (spec == null) error("Chưa chọn mô hình")
            val store = ModelStore(this)
            if (!store.isInstalled(spec)) error("Mô hình chưa được tải")
            var threads = prefs.threads
            if (perf.powerSaver) threads = maxOf(1, threads / 2)

            set { Job(Phase.EXTRACT, 0f, "Tách âm thanh từ video…", threads = threads, thermal = perf.thermalLabel()) }
            update("Tách âm thanh…", 0)
            AudioExtractor.extract(this, uri, pcmFile, { p ->
                set { it.copy(progress = p, thermal = perf.thermalLabel()) }
                update("Tách âm thanh…", (p * 100).toInt())
            }, { JobState.cancel })
            if (JobState.cancel) error("Đã huỷ")

            set { it.copy(phase = Phase.LOADING, progress = 0f, message = "Nạp mô hình ${spec.name}…") }
            update("Nạp mô hình…", 0)
            engine = when (spec.kind) {
                EngineKind.WHISPER -> WhisperEngine(store.dir(spec), threads, spec.multilingual, prefs.lang)
                EngineKind.CTC -> CtcEngine(store.dir(spec), threads)
            }
            pcm = PcmFile(pcmFile)
            val audioSec = pcm.seconds
            if (audioSec < 0.5) error("Âm thanh quá ngắn hoặc không có tiếng")

            val cues = ArrayList<Cue>()
            val t0 = System.nanoTime()
            set { it.copy(phase = Phase.RUNNING, message = "Đang nhận dạng giọng nói…") }
            engine.transcribe(pcm, perf, { JobState.cancel }, { p ->
                val el = (System.nanoTime() - t0) / 1e9
                val done = p * audioSec
                val speed = if (el > 1) (done / el).toFloat() else 0f
                val eta = if (speed > 0.01f) ((audioSec - done) / speed).toLong() else -1L
                set { it.copy(progress = p, speed = speed, etaSec = eta, thermal = perf.thermalLabel()) }
                update("Đang tạo phụ đề… ${(p * 100).toInt()}%", (p * 100).toInt())
            }, { c ->
                cues += c
                set { it.copy(cues = cues.toList()) }
            })
            if (JobState.cancel) error("Đã huỷ")

            val finalCues = Srt.tidy(cues)
            outputFile(this).writeText(Srt.format(finalCues, prefs.maxLine))
            set { it.copy(phase = Phase.DONE, progress = 1f, cues = finalCues, message = "Hoàn tất", etaSec = 0) }
        } catch (e: Throwable) {
            val msg = if (JobState.cancel) "Đã huỷ" else (e.message ?: e.javaClass.simpleName)
            set { it.copy(phase = Phase.ERROR, error = msg, message = "Lỗi") }
        } finally {
            runCatching { engine?.close() }
            runCatching { pcm?.close() }
            runCatching { pcmFile.delete() }
            runCatching { wake?.release() }
            running = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
