package com.aitoolbox.app

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.aitoolbox.app.asr.Srt
import com.aitoolbox.app.ocr.OcrResult
import com.aitoolbox.app.ocr.OcrRuntime
import com.aitoolbox.app.ocr.Roi
import com.aitoolbox.app.ocr.VideoFrames
import com.aitoolbox.app.ocr.VideoOcr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.max

/** Trạng thái và thao tác của tab OCR (ảnh + video), tách khỏi MainViewModel cho gọn. */
class OcrController(private val app: Application, private val scope: CoroutineScope, private val prefs: Prefs) {
    // ---------- Ảnh ----------
    private val _image = MutableStateFlow<Bitmap?>(null)
    val image: StateFlow<Bitmap?> = _image.asStateFlow()
    private val _imageName = MutableStateFlow<String?>(null)
    val imageName = _imageName.asStateFlow()
    private val _result = MutableStateFlow<OcrResult?>(null)
    val result: StateFlow<OcrResult?> = _result.asStateFlow()
    /** Chữ trạng thái khi đang chạy (null = rảnh). */
    private val _busy = MutableStateFlow<String?>(null)
    val busy = _busy.asStateFlow()
    private val _busyProgress = MutableStateFlow(0f)
    val busyProgress = _busyProgress.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _ms = MutableStateFlow(0L)
    val elapsedMs = _ms.asStateFlow()

    fun pickImage(uri: Uri) {
        scope.launch(Dispatchers.Default) {
            try {
                _busy.value = "Đọc ảnh…"; _error.value = null; _result.value = null
                val bmp = loadBitmap(uri)
                _image.value = bmp
                _imageName.value = displayName(uri) ?: "ảnh"
                runImageNow()
            } catch (e: Throwable) {
                _error.value = e.message ?: "Không đọc được ảnh"
                _busy.value = null
            }
        }
    }

    fun rescan() {
        if (_busy.value != null || _image.value == null) return
        scope.launch(Dispatchers.Default) { runImageNow() }
    }

    private fun runImageNow() {
        val bmp = _image.value ?: return
        try {
            _error.value = null
            OcrRuntime.missing(app, prefs)?.let { error(it) }
            _busy.value = "Nạp mô hình OCR…"; _busyProgress.value = 0f
            val pipe = OcrRuntime.get(app, prefs, prefs.threads, { m, p -> _busy.value = m; _busyProgress.value = p })
            _busy.value = "Đang nhận dạng chữ…"; _busyProgress.value = 0f
            val t0 = System.currentTimeMillis()
            val r = pipe.run(bmp, OcrRuntime.options(prefs))
            _ms.value = System.currentTimeMillis() - t0
            _result.value = r
        } catch (e: Throwable) {
            _error.value = e.message ?: e.javaClass.simpleName
        } finally {
            _busy.value = null
        }
    }

    private fun loadBitmap(uri: Uri, maxSide: Int = 2560): Bitmap {
        val cr = app.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var s = 1
        while (max(bounds.outWidth, bounds.outHeight) / s > maxSide) s *= 2
        val o = BitmapFactory.Options().apply { inSampleSize = s }
        val raw = cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) } ?: error("Không đọc được ảnh")
        val orient = runCatching {
            cr.openInputStream(uri)!!.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val m = Matrix()
        when (orient) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            else -> return raw
        }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        app.contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        }
    }.getOrNull()

    // ---------- Video ----------
    private val _video = MutableStateFlow<Uri?>(prefs.ocrVideoUri?.let(Uri::parse))
    val video = _video.asStateFlow()
    private val _videoName = MutableStateFlow(prefs.ocrVideoName)
    val videoName = _videoName.asStateFlow()
    private val _duration = MutableStateFlow(0L)
    val durationMs = _duration.asStateFlow()
    private val _frame = MutableStateFlow<Bitmap?>(null)
    val frame: StateFlow<Bitmap?> = _frame.asStateFlow()
    private val _framePos = MutableStateFlow(0L)
    val framePos = _framePos.asStateFlow()
    private val _roi = MutableStateFlow(Roi.parse(prefs.ocrRoi) ?: Roi.BOTTOM)
    val roi = _roi.asStateFlow()
    private val _step = MutableStateFlow(prefs.ocrStepMs)
    val stepMs = _step.asStateFlow()
    private val _testText = MutableStateFlow<String?>(null)
    val testText = _testText.asStateFlow()
    val job: StateFlow<OcrJob> = OcrState.job

    init { _video.value?.let { loadFrame(it, 0L, true) } }

    fun pickVideo(uri: Uri) {
        runCatching { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        _video.value = uri
        val name = displayName(uri) ?: "video"
        _videoName.value = name
        prefs.ocrVideoUri = uri.toString(); prefs.ocrVideoName = name
        _testText.value = null
        OcrState.job.value = OcrJob()
        loadFrame(uri, 0L, true)
    }

    private fun loadFrame(uri: Uri, ms: Long, readDuration: Boolean) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                VideoFrames(app, uri).use { vf ->
                    if (readDuration) _duration.value = vf.durationMs
                    val f = vf.frame(ms)
                    if (f != null) { _frame.value = f; _framePos.value = ms }
                }
            }.onFailure { _error.value = "Không mở được video: ${it.message}" }
        }
    }

    fun seekFrame(ms: Long) { _video.value?.let { loadFrame(it, ms, false) } }
    fun setRoi(r: Roi) { _roi.value = r; prefs.ocrRoi = r.serialize() }
    fun setStep(ms: Long) { _step.value = ms; prefs.ocrStepMs = ms }

    /** Thử OCR ngay trên khung đang hiển thị (đúng vùng đã khoanh) để kiểm tra trước khi quét cả video. */
    fun testFrame() {
        val f = _frame.value ?: return
        if (_busy.value != null) return
        scope.launch(Dispatchers.Default) {
            try {
                _error.value = null; _testText.value = null
                OcrRuntime.missing(app, prefs)?.let { error(it) }
                _busy.value = "Nạp mô hình OCR…"
                val pipe = OcrRuntime.get(app, prefs, prefs.threads, { m, p -> _busy.value = m; _busyProgress.value = p })
                _busy.value = "Đang đọc khung hình…"
                val c = VideoOcr.crop(f, _roi.value)
                val r = pipe.run(c, OcrRuntime.options(prefs))
                c.recycle()
                _testText.value = r.text.ifBlank { "(không thấy chữ trong vùng này)" }
            } catch (e: Throwable) {
                _error.value = e.message ?: e.javaClass.simpleName
            } finally {
                _busy.value = null
            }
        }
    }

    fun startVideo() {
        val uri = _video.value ?: return
        OcrRuntime.missing(app, prefs)?.let { _error.value = it; return }
        _error.value = null
        OcrState.job.value = OcrJob(OcrPhase.LOADING, 0f, "Bắt đầu…")
        OcrService.start(app, uri, _roi.value, _step.value)
    }

    fun cancelVideo() { OcrState.cancel = true }

    fun srtText(): String {
        val s = Srt.format(OcrState.job.value.cues, prefs.maxLine)
        OcrService.outputFile(app).writeText(s)
        return s
    }

    fun suggestedSrtName() = (_videoName.value ?: "ocr").substringBeforeLast('.') + ".srt"

    fun shareSrt(): Intent {
        srtText()
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", OcrService.outputFile(app))
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("application/x-subrip")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Chia sẻ file SRT"
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun allVideoText(): String = OcrState.job.value.cues.joinToString("\n") { it.text }
}
