package com.subtitleai.app

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.subtitleai.app.asr.Cue
import com.subtitleai.app.asr.ModelCatalog
import com.subtitleai.app.asr.ModelSpec
import com.subtitleai.app.asr.ModelStore
import com.subtitleai.app.asr.Srt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job as CJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class Dl(val progress: Float = 0f, val active: Boolean = false, val error: String? = null)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    private val store = ModelStore(app)

    val job: StateFlow<Job> = JobState.job

    private val _installed = MutableStateFlow(ModelCatalog.all.filter { store.isInstalled(it) }.map { it.id }.toSet())
    val installed = _installed.asStateFlow()
    private val _dl = MutableStateFlow<Map<String, Dl>>(emptyMap())
    val downloads = _dl.asStateFlow()
    private val dlJobs = HashMap<String, CJob>()
    private val dlCancel = HashSet<String>()

    private val _model = MutableStateFlow(prefs.modelId)
    val modelId = _model.asStateFlow()

    private val _video = MutableStateFlow<Uri?>(prefs.lastVideoUri?.let(Uri::parse))
    val video = _video.asStateFlow()
    private val _videoName = MutableStateFlow(prefs.lastVideoName)
    val videoName = _videoName.asStateFlow()

    private val _preview = MutableStateFlow(false)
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
        _video.value = uri
        val name = ctx.contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        } ?: "video"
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

    fun download(spec: ModelSpec) {
        if (dlJobs[spec.id]?.isActive == true) return
        dlCancel.remove(spec.id)
        _dl.update { it + (spec.id to Dl(0f, true)) }
        dlJobs[spec.id] = viewModelScope.launch(Dispatchers.IO) {
            try {
                store.download(spec, { spec.id in dlCancel }) { p -> _dl.update { it + (spec.id to Dl(p, true)) } }
                _installed.update { it + spec.id }
                _dl.update { it - spec.id }
                if (_model.value == null) selectModel(spec.id)
            } catch (e: Throwable) {
                _dl.update { it + (spec.id to Dl(0f, false, e.message ?: "Lỗi tải")) }
            }
        }
    }

    fun cancelDownload(spec: ModelSpec) { dlCancel += spec.id }

    fun deleteModel(spec: ModelSpec) {
        store.delete(spec)
        _installed.update { it - spec.id }
        if (_model.value == spec.id) { _model.value = null; prefs.modelId = null }
    }

    fun setThreads(v: Int) { prefs.threads = v; _settings.update { it.copy(first = v) } }
    fun setThermal(v: Boolean) { prefs.thermalThrottle = v; _settings.update { it.copy(second = v) } }
    fun setMaxLine(v: Int) { prefs.maxLine = v; _settings.update { it.copy(third = v) } }
    fun setPreviewSize(v: Int) { prefs.previewSize = v; _previewSize.value = v }

    fun openPreview(v: Boolean) { _preview.value = v }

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
}
