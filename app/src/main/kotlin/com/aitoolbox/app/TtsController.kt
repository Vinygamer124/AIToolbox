package com.aitoolbox.app

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.aitoolbox.app.tts.TtsKind
import com.aitoolbox.app.tts.TtsModelSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Trạng thái và thao tác của tab Giọng đọc. Việc nặng chạy trong [TtsService]. */
class TtsController(private val app: Application, private val scope: CoroutineScope, private val prefs: Prefs) {
    val job: StateFlow<TtsJob> = TtsState.job

    private val _text = MutableStateFlow(prefs.ttsText)
    val text = _text.asStateFlow()
    private val _mode = MutableStateFlow(prefs.ttsMode)
    val mode = _mode.asStateFlow()
    private val _method = MutableStateFlow(prefs.ttsCloneMethod)
    val method = _method.asStateFlow()
    private val _presetId = MutableStateFlow(prefs.ttsPresetId)
    val presetId = _presetId.asStateFlow()
    private val _cloneId = MutableStateFlow(prefs.ttsCloneId)
    val cloneId = _cloneId.asStateFlow()
    private val _voices = MutableStateFlow<Map<String, String>>(emptyMap())
    val voices = _voices.asStateFlow()
    private val _speed = MutableStateFlow(prefs.ttsSpeed)
    val speed = _speed.asStateFlow()
    private val _strength = MutableStateFlow(prefs.ttsStrength)
    val strength = _strength.asStateFlow()
    private val _exag = MutableStateFlow(prefs.ttsExag)
    val exaggeration = _exag.asStateFlow()
    private val _refUri = MutableStateFlow(prefs.ttsRefUri?.let(Uri::parse))
    val refUri = _refUri.asStateFlow()
    private val _refName = MutableStateFlow(prefs.ttsRefName)
    val refName = _refName.asStateFlow()

    init {
        // Khôi phục kết quả lần trước để nghe / lưu lại sau khi mở app.
        val f = TtsService.outFile(app)
        if (f.exists() && f.length() > 44 && TtsState.job.value.phase == TtsPhase.IDLE) {
            TtsState.job.value = TtsJob(TtsPhase.DONE, 1f, "Kết quả lần trước", null, f.absolutePath, "")
        }
    }

    fun setText(v: String) { _text.value = v; prefs.ttsText = v }
    fun setMode(v: String) { _mode.value = v; prefs.ttsMode = v }
    fun setMethod(v: String) { _method.value = v; prefs.ttsCloneMethod = v }
    fun setSpeed(v: Float) { _speed.value = v; prefs.ttsSpeed = v }
    fun setStrength(v: Float) { _strength.value = v; prefs.ttsStrength = v }
    fun setExaggeration(v: Float) { _exag.value = v; prefs.ttsExag = v }

    fun voiceOf(m: TtsModelSpec): String? =
        _voices.value[m.id] ?: prefs.ttsVoice(m.id) ?: m.voices.firstOrNull()?.id

    fun setVoice(m: TtsModelSpec, v: String) {
        prefs.setTtsVoice(m.id, v); _voices.update { it + (m.id to v) }
    }

    fun selectModel(m: TtsModelSpec) {
        if (m.kind == TtsKind.CLONE) { _cloneId.value = m.id; prefs.ttsCloneId = m.id }
        else { _presetId.value = m.id; prefs.ttsPresetId = m.id }
    }

    /** Chọn mô hình cho chế độ nhân bản thần kinh (Chatterbox / Turbo / Pocket). */
    fun selectClone(m: TtsModelSpec) { _cloneId.value = m.id; prefs.ttsCloneId = m.id }

    fun onDownloaded(m: TtsModelSpec) {
        if (m.kind == TtsKind.CLONE) { if (_cloneId.value == null) selectModel(m) }
        else if (_presetId.value == null) selectModel(m)
    }

    fun onDeleted(m: TtsModelSpec) {
        if (_presetId.value == m.id) { _presetId.value = null; prefs.ttsPresetId = null }
        if (_cloneId.value == m.id) { _cloneId.value = null; prefs.ttsCloneId = null }
    }

    fun pickRef(uri: Uri) {
        runCatching { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val name = runCatching {
            app.contentResolver.query(uri, null, null, null, null)?.use {
                if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
            }
        }.getOrNull() ?: "giong_mau"
        _refUri.value = uri; _refName.value = name
        prefs.ttsRefUri = uri.toString(); prefs.ttsRefName = name
    }

    private fun fail(msg: String) { TtsState.job.value = TtsJob(TtsPhase.ERROR, 0f, "Lỗi", msg) }

    /** [presetModel] / [cloneModel] là mô hình đã chọn (đã xác nhận đã tải) ở giao diện. */
    fun start(presetModel: TtsModelSpec?, cloneModel: TtsModelSpec?) {
        val t = _text.value.trim()
        if (t.isEmpty()) { fail("Chưa nhập văn bản"); return }
        val body = if (t.length > 20000) t.substring(0, 20000) else t
        val clone = _mode.value == "clone"
        val neural = clone && _method.value == "neural"
        val m = (if (neural) cloneModel else presetModel)
            ?: run { fail(if (neural) "Chưa tải mô hình nhân bản giọng" else "Chưa tải mô hình giọng đọc"); return }
        if (clone && _refUri.value == null) { fail("Chưa chọn âm thanh giọng mẫu"); return }
        TtsState.job.value = TtsJob(TtsPhase.LOADING, 0f, "Bắt đầu…")
        TtsService.start(
            app, if (!clone) "preset" else if (neural) "neural" else "lite", m.id, body,
            if (m.voices.isEmpty()) null else voiceOf(m), _speed.value, _strength.value, _exag.value,
            if (clone) _refUri.value else null,
        )
    }

    fun cancel() { TtsState.cancel = true }

    fun hasResult() = TtsService.outFile(app).let { it.exists() && it.length() > 44 }

    fun suggestedName(): String {
        val first = _text.value.trim().take(24).replace(Regex("[^\\p{L}\\p{N}]+"), "_").trim('_')
        return "tts_${first.ifEmpty { "ket_qua" }}.wav"
    }

    fun share(): Intent? {
        if (!hasResult()) return null
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", TtsService.outFile(app))
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("audio/wav")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Chia sẻ âm thanh",
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun save(dest: Uri) {
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                app.contentResolver.openOutputStream(dest)?.use { o -> TtsService.outFile(app).inputStream().use { it.copyTo(o) } }
            }.isSuccess
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(app, if (ok) "Đã lưu" else "Không lưu được", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
}
