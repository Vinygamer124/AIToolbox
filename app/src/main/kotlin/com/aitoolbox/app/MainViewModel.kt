package com.aitoolbox.app

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aitoolbox.app.asr.Cue
import com.aitoolbox.app.asr.ModelCatalog
import com.aitoolbox.app.asr.ModelSpec
import com.aitoolbox.app.asr.ModelStore
import com.aitoolbox.app.asr.RemoteModel
import com.aitoolbox.app.catalog.Catalog
import com.aitoolbox.app.image.ImageModelSpec
import com.aitoolbox.app.image.ImageTask
import com.aitoolbox.app.ocr.OcrCatalog
import com.aitoolbox.app.ocr.OcrModelSpec
import com.aitoolbox.app.ocr.OcrRole
import com.aitoolbox.app.ocr.OcrRuntime
import com.aitoolbox.app.sep.SepModelSpec
import com.aitoolbox.app.tts.TtsCatalog
import com.aitoolbox.app.tts.TtsModelSpec
import com.aitoolbox.app.asr.Srt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job as CJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class PreviewData(val uri: Uri, val cues: List<Cue>, val title: String)

data class Dl(val progress: Float = 0f, val active: Boolean = false, val error: String? = null)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    private val store = ModelStore(app)
    init { TtsCatalog.loadCustom(prefs.ttsCustom) }   // phải chạy trước khi tính danh sách đã cài

    val job: StateFlow<Job> = JobState.job

    private val _installed = MutableStateFlow(
        Catalog.all.filter { store.isInstalled(it) }.map { it.id }.toSet()
    )
    val installed = _installed.asStateFlow()
    private val _dl = MutableStateFlow<Map<String, Dl>>(emptyMap())
    val downloads = _dl.asStateFlow()
    private val dlJobs = HashMap<String, CJob>()
    private val dlCancel = HashSet<String>()

    private val _model = MutableStateFlow(prefs.modelId)
    val modelId = _model.asStateFlow()

    val ocr = OcrController(app, viewModelScope, prefs)

    // ---- Giọng đọc (TTS) ----
    val tts = TtsController(app, viewModelScope, prefs)
    private val _ttsRev = MutableStateFlow(0)
    /** Tăng mỗi khi danh sách gói ngôn ngữ tự thêm đổi, để màn Mô hình dựng lại. */
    val ttsRev = _ttsRev.asStateFlow()

    /** Trả về thông báo lỗi, hoặc null nếu thêm được. */
    fun addCustomTts(name: String, code: String, repo: String, onnxPath: String): String? {
        val r = repo.trim().removePrefix("https://huggingface.co/").trim('/')
        if (name.isBlank() || code.isBlank()) return "Nhập tên và mã ngôn ngữ"
        if (!Regex("[\\w.-]+/[\\w.-]+").matches(r)) return "Repo phải có dạng user/ten-repo"
        val path = onnxPath.trim().ifEmpty { "onnx/model_quantized.onnx" }
        val spec = TtsCatalog.makeCustom(name.trim(), r, path, code.trim())
        if (!TtsCatalog.addCustom(spec)) return "Gói này đã có"
        prefs.ttsCustom = TtsCatalog.serializeCustom()
        _ttsRev.update { it + 1 }
        return null
    }

    // ---- Ảnh ----
    val img = ImageController(app, viewModelScope, prefs)
    private val _imgSel = MutableStateFlow(ImageTask.values().associateWith { prefs.imgSel(it.name) })
    val imgSel = _imgSel.asStateFlow()
    private val _imgMaxSide = MutableStateFlow(prefs.imgMaxSide)
    val imgMaxSide = _imgMaxSide.asStateFlow()
    fun setImgMaxSide(v: Int) { prefs.imgMaxSide = v; _imgMaxSide.value = v }
    private fun selectImage(m: ImageModelSpec) {
        prefs.setImgSel(m.task.name, m.id); _imgSel.update { it + (m.task to m.id) }
    }
    private val _ocrDet = MutableStateFlow(prefs.ocrDetId)
    val ocrDet = _ocrDet.asStateFlow()
    private val _ocrRec = MutableStateFlow(prefs.ocrRecId)
    val ocrRec = _ocrRec.asStateFlow()
    private val _ocrEmoji = MutableStateFlow(prefs.ocrEmoji)
    val ocrEmoji = _ocrEmoji.asStateFlow()
    private val _ocrThresh = MutableStateFlow(prefs.ocrEmojiThresh)
    val ocrThresh = _ocrThresh.asStateFlow()
    private val _ocrMaxSide = MutableStateFlow(prefs.ocrMaxSide)
    val ocrMaxSide = _ocrMaxSide.asStateFlow()
    fun setOcrEmoji(v: Boolean) { prefs.ocrEmoji = v; _ocrEmoji.value = v }
    fun setOcrThresh(v: Float) { prefs.ocrEmojiThresh = v; _ocrThresh.value = v }
    fun setOcrMaxSide(v: Int) { prefs.ocrMaxSide = v; _ocrMaxSide.value = v }

    private val _video = MutableStateFlow<Uri?>(prefs.lastVideoUri?.let(Uri::parse))
    val video = _video.asStateFlow()
    private val _videoName = MutableStateFlow(prefs.lastVideoName)
    val videoName = _videoName.asStateFlow()

    private val _preview = MutableStateFlow<PreviewData?>(null)
    val preview = _preview.asStateFlow()

    private val _settings = MutableStateFlow(Triple(prefs.threads, prefs.thermalThrottle, prefs.maxLine))
    val settings = _settings.asStateFlow()
    private val _lang = MutableStateFlow(prefs.lang)
    val lang = _lang.asStateFlow()
    fun setLang(v: String) { prefs.lang = v; _lang.value = v }

    private val _previewSize = MutableStateFlow(prefs.previewSize)
    val previewSize = _previewSize.asStateFlow()

    /** Phụ đề đã lưu từ lần trước (nếu có) để xem thử lại sau khi mở app. */
    val savedCues = MutableStateFlow<List<Cue>>(emptyList())

    init {
        val f = TranscribeService.outputFile(app)
        if (f.exists() && JobState.job.value.phase == Phase.IDLE) {
            savedCues.value = runCatching { Srt.parse(f.readText()) }.getOrDefault(emptyList())
        }
    }

    fun cuesNow(): List<Cue> {
        val j = job.value
        return if (j.phase == Phase.DONE) j.cues else savedCues.value
    }

    fun pickVideo(uri: Uri) {
        val ctx = getApplication<Application>()
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        setVideo(uri, displayName(uri) ?: "video")
    }

    private fun displayName(uri: Uri): String? =
        runCatching {
            getApplication<Application>().contentResolver.query(uri, null, null, null, null)?.use {
                if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
            }
        }.getOrNull()

    private fun setVideo(uri: Uri, name: String) {
        val ctx = getApplication<Application>()
        _video.value = uri
        _videoName.value = name
        prefs.lastVideoUri = uri.toString(); prefs.lastVideoName = name
        savedCues.value = emptyList()
        TranscribeService.outputFile(ctx).delete()
        JobState.job.value = Job()
    }

    fun selectModel(id: String) { _model.value = id; prefs.modelId = id }

    fun startJob() {
        val uri = _video.value ?: return
        val id = _model.value ?: return
        savedCues.value = emptyList()
        JobState.job.value = Job(Phase.EXTRACT, 0f, "Bắt đầu…")
        TranscribeService.start(getApplication(), uri, id)
    }

    fun cancelJob() { JobState.cancel = true }

    fun download(spec: RemoteModel) {
        if (dlJobs[spec.id]?.isActive == true) return
        dlCancel.remove(spec.id)
        _dl.update { it + (spec.id to Dl(0f, true)) }
        dlJobs[spec.id] = viewModelScope.launch(Dispatchers.IO) {
            try {
                store.download(spec, { spec.id in dlCancel }) { p -> _dl.update { it + (spec.id to Dl(p, true)) } }
                _installed.update { it + spec.id }
                _dl.update { it - spec.id }
                if (spec is TtsModelSpec) tts.onDownloaded(spec)
                if (spec is ModelSpec && _model.value == null) selectModel(spec.id)
                if (spec is SepModelSpec && _sepModel.value == null) selectSepModel(spec.id)
                if (spec is ImageModelSpec && spec.runnable && _imgSel.value[spec.task] == null) selectImage(spec)
                if (spec is OcrModelSpec) {
                    if (spec.role == OcrRole.DET && _ocrDet.value == null) select(spec)
                    if (spec.role == OcrRole.REC && _ocrRec.value == null) select(spec)
                }
            } catch (e: Throwable) {
                _dl.update { it + (spec.id to Dl(0f, false, e.message ?: "Lỗi tải")) }
            }
        }
    }

    fun modelDirOf(spec: RemoteModel): File = store.dir(spec)

    fun cancelDownload(spec: RemoteModel) { dlCancel += spec.id }

    fun deleteModel(spec: RemoteModel) {
        store.delete(spec)
        _installed.update { it - spec.id }
        if (_model.value == spec.id) { _model.value = null; prefs.modelId = null }
        if (_sepModel.value == spec.id) { _sepModel.value = null; prefs.sepModelId = null }
        if (_ocrDet.value == spec.id) { _ocrDet.value = null; prefs.ocrDetId = null }
        if (_ocrRec.value == spec.id) { _ocrRec.value = null; prefs.ocrRecId = null }
        if (spec is ImageModelSpec && _imgSel.value[spec.task] == spec.id) {
            prefs.setImgSel(spec.task.name, null); _imgSel.update { it + (spec.task to null) }
        }
        if (spec is OcrModelSpec) OcrRuntime.release()
        if (spec is TtsModelSpec) {
            tts.onDeleted(spec)
            if (spec.custom) {
                TtsCatalog.removeCustom(spec.id); prefs.ttsCustom = TtsCatalog.serializeCustom(); _ttsRev.update { it + 1 }
            }
        }
    }

    /** Chọn mô hình đang dùng cho nhóm của nó (Whisper / tách âm / tìm vùng chữ / đọc chữ). */
    fun select(m: RemoteModel) {
        when (m) {
            is ModelSpec -> selectModel(m.id)
            is SepModelSpec -> selectSepModel(m.id)
            is TtsModelSpec -> tts.selectModel(m)
            is ImageModelSpec -> if (m.runnable) selectImage(m)
            is OcrModelSpec -> when (m.role) {
                OcrRole.DET -> { _ocrDet.value = m.id; prefs.ocrDetId = m.id }
                OcrRole.REC -> { _ocrRec.value = m.id; prefs.ocrRecId = m.id }
                OcrRole.EMOJI -> {}
            }
            else -> {}
        }
    }

    /** Tải nhanh bộ OCR khuyên dùng (tìm vùng chữ Small + đọc chữ Small), tuỳ chọn kèm emoji. */
    fun downloadOcrRecommended(withEmoji: Boolean) {
        val want = buildList {
            add(OcrCatalog.byId(OcrCatalog.DEFAULT_DET)!!)
            add(OcrCatalog.byId(OcrCatalog.DEFAULT_REC)!!)
            if (withEmoji) add(OcrCatalog.byId(OcrCatalog.EMOJI_ID)!!)
        }
        want.filter { it.id !in _installed.value }.forEach { download(it) }
    }

    fun setThreads(v: Int) { prefs.threads = v; _settings.update { it.copy(first = v) } }
    fun setThermal(v: Boolean) { prefs.thermalThrottle = v; _settings.update { it.copy(second = v) } }
    fun setMaxLine(v: Int) { prefs.maxLine = v; _settings.update { it.copy(third = v) } }
    fun setPreviewSize(v: Int) { prefs.previewSize = v; _previewSize.value = v }

    fun openPreview(v: Boolean) {
        _preview.value = if (v) _video.value?.let { PreviewData(it, cuesNow(), "Xem thử phụ đề") } else null
    }

    fun openOcrPreview() {
        val u = ocr.video.value ?: return
        _preview.value = PreviewData(u, OcrState.job.value.cues, "Xem thử chữ quét được")
    }

    /** Ghi lại SRT theo độ dài dòng hiện tại và trả về nội dung. */
    fun srtText(): String {
        val s = Srt.format(cuesNow(), prefs.maxLine)
        TranscribeService.outputFile(getApplication()).writeText(s)
        return s
    }

    fun shareIntent(): Intent {
        val ctx = getApplication<Application>()
        srtText()
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", TranscribeService.outputFile(ctx))
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("application/x-subrip")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Chia sẻ file SRT"
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun suggestedName(): String {
        val base = (_videoName.value ?: "subtitles").substringBeforeLast('.')
        return "$base.srt"
    }

    // ===================== TÁCH GIỌNG / NHẠC =====================
    val sepJob: StateFlow<SepJob> = SepState.job

    private val _sepModel = MutableStateFlow(prefs.sepModelId)
    val sepModel = _sepModel.asStateFlow()
    private val _sepOutput = MutableStateFlow(prefs.sepOutput)
    val sepOutput = _sepOutput.asStateFlow()
    private val _sepMux = MutableStateFlow(prefs.sepMuxVideo)
    val sepMux = _sepMux.asStateFlow()
    fun setSepMux(v: Boolean) { _sepMux.value = v; prefs.sepMuxVideo = v }
    private val _sepDenoise = MutableStateFlow(prefs.sepDenoise)
    val sepDenoise = _sepDenoise.asStateFlow()
    private val _sepInput = MutableStateFlow(prefs.sepUri?.let(Uri::parse))
    val sepInput = _sepInput.asStateFlow()
    private val _sepName = MutableStateFlow(prefs.sepName)
    val sepName = _sepName.asStateFlow()

    init {
        // Khôi phục kết quả tách lần trước (nếu file còn) để nghe/lưu lại sau khi mở app.
        if (SepState.job.value.phase == SepPhase.IDLE) {
            val dir = SeparateService.outDir(app)
            val outs = ArrayList<SepOutput>()
            dir.listFiles()?.sortedBy { it.name }?.forEach { f ->
                if (f.name.endsWith("_loc_on.mp4")) outs += SepOutput("video", "Video đã lọc ồn", f.absolutePath)
                else if (f.name.endsWith("_giong.wav")) outs += SepOutput("vocal", "Giọng", f.absolutePath)
                else if (f.name.endsWith("_nhac.wav")) outs += SepOutput("music", "Nhạc", f.absolutePath)
            }
            if (outs.isNotEmpty()) SepState.job.value = SepJob(SepPhase.DONE, 1f, "Kết quả lần trước", outputs = outs)
        }
    }

    fun pickSepInput(uri: Uri) {
        val ctx = getApplication<Application>()
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val name = displayName(uri) ?: "audio"
        _sepInput.value = uri; _sepName.value = name
        prefs.sepUri = uri.toString(); prefs.sepName = name
        SeparateService.outDir(ctx).deleteRecursively()
        SepState.job.value = SepJob()
    }

    fun selectSepModel(id: String) { _sepModel.value = id; prefs.sepModelId = id }
    fun setSepOutput(v: String) { _sepOutput.value = v; prefs.sepOutput = v }
    fun setSepDenoise(v: Boolean) { _sepDenoise.value = v; prefs.sepDenoise = v }

    fun startSep() {
        val uri = _sepInput.value ?: return
        val id = _sepModel.value ?: return
        SepState.job.value = SepJob(SepPhase.DECODE, 0f, "Bắt đầu…")
        SeparateService.start(getApplication(), uri, id, _sepName.value ?: "audio")
    }

    fun cancelSep() { SepState.cancel = true }

    private fun stemUri(path: String): Uri {
        val ctx = getApplication<Application>()
        return FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", File(path))
    }

    fun shareStem(path: String): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType(if (path.endsWith(".mp4")) "video/mp4" else "audio/wav")
                .putExtra(Intent.EXTRA_STREAM, stemUri(path)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Chia sẻ"
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun suggestedStemName(path: String) = File(path).name

    /** Chép file WAV ra vị trí người dùng chọn (chạy nền vì file có thể vài chục MB). */
    fun saveStem(path: String, dest: Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                ctx.contentResolver.openOutputStream(dest)?.use { out -> File(path).inputStream().use { it.copyTo(out) } }
            }.isSuccess
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(ctx, if (ok) "Đã lưu" else "Không lưu được", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Dùng giọng đã tách làm nguồn tạo phụ đề (ít nhạc nền ⇒ nhận dạng chính xác hơn). */
    fun useForSubtitles(path: String) {
        setVideo(stemUri(path), File(path).name)
    }
}
