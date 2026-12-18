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
import com.aitoolbox.app.asr.Srt
import com.aitoolbox.app.ocr.OcrRuntime
import com.aitoolbox.app.ocr.Roi
import com.aitoolbox.app.ocr.VideoOcr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/** Quét chữ trong video ở foreground service để không bị hệ thống giết khi tắt màn hình. */
class OcrService : Service() {
    companion object {
        const val ACTION_START = "start"
        const val ACTION_CANCEL = "cancel"
        private const val CH = "aitoolbox_ocr"
        private const val NID = 44

        fun start(ctx: Context, uri: Uri, roi: Roi, stepMs: Long) {
            val i = Intent(ctx, OcrService::class.java).setAction(ACTION_START)
                .putExtra("uri", uri.toString()).putExtra("roi", roi.serialize()).putExtra("step", stepMs)
            androidx.core.content.ContextCompat.startForegroundService(ctx, i)
        }

        fun outputFile(ctx: Context) = File(File(ctx.filesDir, "ocr").apply { mkdirs() }, "ocr_subtitles.srt")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var wake: PowerManager.WakeLock? = null
    private var running = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> { OcrState.cancel = true; return START_NOT_STICKY }
            ACTION_START -> {
                if (running) return START_NOT_STICKY
                running = true
                createChannel()
                ServiceCompat.startForeground(this, NID, notif("Đang chuẩn bị…", 0, true), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                val uri = Uri.parse(intent.getStringExtra("uri"))
                val roi = Roi.parse(intent.getStringExtra("roi")) ?: Roi.BOTTOM
                val step = intent.getLongExtra("step", 500L)
                scope.launch { run(uri, roi, step) }
            }
        }
        return START_NOT_STICKY
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CH, "Quét chữ trong video", NotificationManager.IMPORTANCE_LOW))
    }

    private fun notif(text: String, progress: Int, indeterminate: Boolean = false): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancel = PendingIntent.getService(
            this, 2, Intent(this, OcrService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("AI Toolbox · Quét chữ video")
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

    private fun set(f: (OcrJob) -> OcrJob) { OcrState.job.value = f(OcrState.job.value) }

    private fun run(uri: Uri, roi: Roi, stepMs: Long) {
        val prefs = Prefs(this)
        OcrState.cancel = false
        val perf = PerfMonitor(this, prefs.thermalThrottle)
        wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AIToolbox:ocr").apply { acquire(4 * 60 * 60 * 1000L) }
        try {
            var threads = prefs.threads
            if (perf.powerSaver) threads = maxOf(1, threads / 2)
            set { OcrJob(OcrPhase.LOADING, 0f, "Nạp mô hình OCR…", thermal = perf.thermalLabel()) }
            val pipe = OcrRuntime.get(this, prefs, threads, { msg, p ->
                set { it.copy(message = msg, progress = p) }
                update(msg, (p * 100).toInt())
            }, { OcrState.cancel })
            if (OcrState.cancel) error("Đã huỷ")
            val opts = OcrRuntime.options(prefs)
            val t0 = System.nanoTime()
            set { it.copy(phase = OcrPhase.RUNNING, progress = 0f, message = "Đang quét chữ trong video…") }
            val cues = VideoOcr.run(this, uri, roi, stepMs, pipe, opts, perf, { OcrState.cancel }) { p, c, n ->
                val el = (System.nanoTime() - t0) / 1e9
                val eta = if (p > 0.01f && el > 2) (el * (1 - p) / p).toLong() else -1L
                set { it.copy(progress = p, cues = c, frames = n, etaSec = eta, thermal = perf.thermalLabel()) }
                update("Đang quét chữ… ${(p * 100).toInt()}%", (p * 100).toInt())
            }
            if (OcrState.cancel) error("Đã huỷ")
            outputFile(this).writeText(Srt.format(cues, prefs.maxLine))
            set { it.copy(phase = OcrPhase.DONE, progress = 1f, cues = cues, message = "Hoàn tất", etaSec = 0) }
        } catch (e: Throwable) {
            val msg = if (OcrState.cancel) "Đã huỷ" else (e.message ?: e.javaClass.simpleName)
            set { it.copy(phase = OcrPhase.ERROR, error = msg, message = "Lỗi") }
        } finally {
            runCatching { wake?.release() }
            running = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
