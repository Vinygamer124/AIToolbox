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
import com.aitoolbox.app.sep.AudioMux
import com.aitoolbox.app.sep.MdxEngine
import com.aitoolbox.app.sep.SepCatalog
import com.aitoolbox.app.sep.StereoExtractor
import com.aitoolbox.app.sep.StereoPcm
import com.aitoolbox.app.sep.WavWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/** Tách giọng/nhạc trong foreground service để không bị hệ thống giết khi tắt màn hình. */
class SeparateService : Service() {
    companion object {
        const val ACTION_START = "start"
        const val ACTION_CANCEL = "cancel"
        private const val CH = "aitoolbox_sep"
        private const val NID = 43

        fun start(ctx: Context, uri: Uri, modelId: String, name: String) {
            val i = Intent(ctx, SeparateService::class.java).setAction(ACTION_START)
                .putExtra("uri", uri.toString()).putExtra("model", modelId).putExtra("name", name)
            androidx.core.content.ContextCompat.startForegroundService(ctx, i)
        }

        fun outDir(ctx: Context) = File(ctx.filesDir, "separated")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var wake: PowerManager.WakeLock? = null
    private var running = false

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> { SepState.cancel = true; return START_NOT_STICKY }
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
                val name = intent.getStringExtra("name") ?: "audio"
                scope.launch { run(uri, modelId, name) }
            }
        }
        return START_NOT_STICKY
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Tách giọng / nhạc", NotificationManager.IMPORTANCE_LOW))
    }

    private fun notif(text: String, progress: Int, indeterminate: Boolean = false): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancel = PendingIntent.getService(
            this, 2, Intent(this, SeparateService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("AI Toolbox · Tách âm")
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

    private fun set(f: (SepJob) -> SepJob) { SepState.job.value = f(SepState.job.value) }

    private fun safeName(n: String): String {
        val base = n.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N}_-]+"), "_").trim('_')
        return base.take(60).ifEmpty { "audio" }
    }

    private fun run(uri: Uri, modelId: String?, name: String) {
        val prefs = Prefs(this)
        val spec = SepCatalog.byId(modelId)
        val pcmFile = File(cacheDir, "sep44k.pcm")
        var engine: MdxEngine? = null
        var pcm: StereoPcm? = null
        var vw: WavWriter? = null
        var mw: WavWriter? = null
        val dirOut = outDir(this)
        SepState.cancel = false
        val perf = PerfMonitor(this, prefs.thermalThrottle)
        wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AIToolbox:sep").apply { acquire(4 * 60 * 60 * 1000L) }
        var ok = false
        try {
            if (spec == null) error("Chưa chọn mô hình tách")
            val store = ModelStore(this)
            if (!store.isInstalled(spec)) error("Mô hình chưa được tải")
            var threads = prefs.threads
            if (perf.powerSaver) threads = maxOf(1, threads / 2)

            set { SepJob(SepPhase.DECODE, 0f, "Giải mã âm thanh…", threads = threads, thermal = perf.thermalLabel()) }
            update("Giải mã âm thanh…", 0)
            StereoExtractor.extract(this, uri, pcmFile, { p ->
                set { it.copy(progress = p, thermal = perf.thermalLabel()) }
                update("Giải mã âm thanh…", (p * 100).toInt())
            }, { SepState.cancel })
            if (SepState.cancel) error("Đã huỷ")

            set { it.copy(phase = SepPhase.LOADING, progress = 0f, message = "Nạp mô hình ${spec.name}…") }
            update("Nạp mô hình…", 0)
            engine = MdxEngine(store.dir(spec), spec, threads)
            pcm = StereoPcm(pcmFile)
            val audioSec = pcm.seconds
            if (audioSec < 0.5) error("Âm thanh quá ngắn hoặc không có tiếng")

            dirOut.deleteRecursively(); dirOut.mkdirs()
            val base = safeName(name)
            val mux = prefs.sepMuxVideo
            val want = if (mux) "vocal" else prefs.sepOutput  // "both" | "vocal" | "music"
            val vf = File(dirOut, "${base}_giong.wav")
            val mf = File(dirOut, "${base}_nhac.wav")
            if (want != "music") vw = WavWriter(vf)
            if (want != "vocal") mw = WavWriter(mf)

            val t0 = System.nanoTime()
            set { it.copy(phase = SepPhase.RUNNING, progress = 0f, message = "Đang tách ${spec.name}…") }
            engine.separate(pcm, vw, mw, prefs.sepDenoise, perf, { SepState.cancel }, { p ->
                val el = (System.nanoTime() - t0) / 1e9
                val done = p * audioSec
                val speed = if (el > 1) (done / el).toFloat() else 0f
                val eta = if (speed > 0.01f) ((audioSec - done) / speed).toLong() else -1L
                set { it.copy(progress = p, speed = speed, etaSec = eta, thermal = perf.thermalLabel()) }
                update("Đang tách… ${(p * 100).toInt()}%", (p * 100).toInt())
            })
            if (SepState.cancel) error("Đã huỷ")

            vw?.close(); mw?.close()
            val outs = ArrayList<SepOutput>()
            // Stem nào không phải đầu ra trực tiếp của mô hình thì được suy ra bằng phép trừ: gốc − stem chính.
            val vLabel = if (spec.primaryIsVocal) spec.vocalLabel else "${spec.vocalLabel} (gốc − nhạc)"
            val mLabel = if (spec.primaryIsVocal) "${spec.musicLabel} (gốc − giọng)" else spec.musicLabel
            if (vw != null) outs += SepOutput("vocal", vLabel, vf.absolutePath)
            if (mw != null) outs += SepOutput("music", mLabel, mf.absolutePath)
            var doneMsg = "Hoàn tất"
            if (mux && vw != null) {
                set { it.copy(phase = SepPhase.RUNNING, progress = 0f, speed = 0f, etaSec = -1, message = "Ghép âm thanh sạch vào video…") }
                update("Ghép vào video…", 0)
                val vOut = File(dirOut, "${base}_loc_on.mp4")
                try {
                    val hasVideo = AudioMux.replaceAudio(this, uri, vf, vOut, { p ->
                        set { it.copy(progress = p) }; update("Ghép vào video…", (p * 100).toInt())
                    }, { SepState.cancel })
                    if (hasVideo) outs.add(0, SepOutput("video", "Video đã lọc ồn", vOut.absolutePath))
                    else doneMsg = "Hoàn tất (tệp nguồn không có hình nên chỉ xuất âm thanh)"
                } catch (e: AudioMux.Cancelled) {
                    error("Đã huỷ")
                } catch (e: Throwable) {
                    doneMsg = "Đã lọc ồn nhưng không ghép được video: ${e.message ?: e.javaClass.simpleName}. Âm thanh WAV vẫn dùng được."
                }
            }
            ok = true
            set { it.copy(phase = SepPhase.DONE, progress = 1f, message = doneMsg, etaSec = 0, outputs = outs) }
        } catch (e: Throwable) {
            val msg = if (SepState.cancel) "Đã huỷ"
            else if (e is OutOfMemoryError) "Hết bộ nhớ — thử mô hình nhẹ hơn hoặc giảm số luồng"
            else (e.message ?: e.javaClass.simpleName)
            set { it.copy(phase = SepPhase.ERROR, error = msg, message = "Lỗi", outputs = emptyList()) }
        } finally {
            runCatching { engine?.close() }
            runCatching { pcm?.close() }
            runCatching { vw?.close() }
            runCatching { mw?.close() }
            if (!ok) runCatching { dirOut.deleteRecursively() }     // bỏ file dở dang
            runCatching { pcmFile.delete() }
            runCatching { wake?.release() }
            running = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
