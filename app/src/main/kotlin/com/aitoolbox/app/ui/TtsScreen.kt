package com.aitoolbox.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.aitoolbox.app.MainViewModel
import com.aitoolbox.app.TtsPhase
import com.aitoolbox.app.tts.TtsCatalog
import com.aitoolbox.app.tts.TtsEngineKind
import com.aitoolbox.app.tts.TtsModelSpec
import java.io.File

@Composable
fun TtsScreen(vm: MainViewModel, goModels: () -> Unit) {
    val ctx = LocalContext.current
    val t = vm.tts
    val text by t.text.collectAsStateWithLifecycle()
    val mode by t.mode.collectAsStateWithLifecycle()
    val method by t.method.collectAsStateWithLifecycle()
    val presetId by t.presetId.collectAsStateWithLifecycle()
    val cloneId by t.cloneId.collectAsStateWithLifecycle()
    val voices by t.voices.collectAsStateWithLifecycle()
    val speed by t.speed.collectAsStateWithLifecycle()
    val strength by t.strength.collectAsStateWithLifecycle()
    val exag by t.exaggeration.collectAsStateWithLifecycle()
    val refName by t.refName.collectAsStateWithLifecycle()
    val job by t.job.collectAsStateWithLifecycle()
    val installed by vm.installed.collectAsStateWithLifecycle()
    val rev by vm.ttsRev.collectAsStateWithLifecycle()

    val running = job.phase == TtsPhase.LOADING || job.phase == TtsPhase.RUNNING
    val clone = mode == "clone"
    val neural = clone && method == "neural"

    val allPresets = remember(installed, rev) { TtsCatalog.presets.filter { it.id in installed } }
    // Mô phỏng nhẹ cần giọng nhẹ hơn Chatterbox
    val presets = if (clone) allPresets.filter { it.engine != TtsEngineKind.CHATTERBOX } else allPresets
    val clones = remember(installed) { TtsCatalog.neuralClone.filter { it.id in installed } }
    val chosenPreset = presets.firstOrNull { it.id == presetId } ?: presets.firstOrNull()
    val chosenClone = clones.firstOrNull { it.id == cloneId } ?: clones.firstOrNull()
    val activeModel = if (neural) chosenClone else chosenPreset
    val hasRef = refName != null

    val pickRef = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? -> if (u != null) t.pickRef(u) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { u -> if (u != null) t.save(u) }

    val player = remember { ExoPlayer.Builder(ctx).build() }
    var playing by remember { mutableStateOf(false) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) playing = false }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release() }
    }
    LaunchedEffect(job.resultPath, running) { player.stop(); playing = false }

    val canRun = !running && text.isNotBlank() && activeModel != null && (!clone || hasRef)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Giọng đọc (TTS)", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Biến văn bản thành giọng nói ngay trên máy, không cần internet sau khi tải mô hình.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!clone, { t.setMode("preset") }, { Text("Giọng có sẵn") }, enabled = !running)
                        FilterChip(clone, { t.setMode("clone") }, { Text("Nhân bản giọng") }, enabled = !running)
                    }
                    Text(
                        if (!clone) "Chọn ngôn ngữ / giọng từ các gói đã tải (tab Mô hình → Giọng đọc)."
                        else "Đọc văn bản bằng giọng gần với đoạn âm thanh mẫu của bạn.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        item {
            OutlinedTextField(
                text, { t.setText(it) }, Modifier.fillMaxWidth(), enabled = !running,
                label = { Text("Văn bản cần đọc") }, minLines = 5, maxLines = 12,
                supportingText = { Text("${text.length} ký tự") },
            )
        }
        if (clone) item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Giọng mẫu", style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.AudioFile, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Text(refName ?: "Chưa chọn", Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    FilledTonalButton({ pickRef.launch(arrayOf("audio/*", "video/*")) }, enabled = !running) {
                        Text(if (hasRef) "Đổi âm thanh mẫu" else "Chọn âm thanh mẫu")
                    }
                    Text("Nên dùng 5–20 giây, một người nói, ít tạp âm và nhạc nền (có thể lọc trước ở tab Tách âm). Chỉ nhân bản giọng của chính bạn hoặc của người đã đồng ý.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Cách nhân bản", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                    MethodRow(method == "lite", "Mô phỏng nhẹ", "Không cần tải thêm. Dùng giọng có sẵn bên dưới, chỉnh cao độ + âm sắc về gần mẫu. Mọi ngôn ngữ.", !running) { t.setMethod("lite") }
                    MethodRow(method == "neural", "Thần kinh", "Nhân bản thật bằng Pocket TTS (nhẹ) hoặc Chatterbox (tiếng Anh, nặng).", !running) { t.setMethod("neural") }
                    if (!neural) {
                        Text("Mức bám giọng mẫu: ${(strength * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                        Slider(strength, { t.setStrength(it) }, valueRange = 0f..1f, enabled = !running)
                    } else if (chosenClone?.engine == TtsEngineKind.CHATTERBOX && chosenClone.variant != "turbo") {
                        Text("Độ biểu cảm: %.1f".format(exag), style = MaterialTheme.typography.bodyMedium)
                        Slider(exag, { t.setExaggeration(it) }, valueRange = 0.25f..1.5f, enabled = !running)
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (neural) "Mô hình nhân bản" else if (clone) "Giọng gốc để mô phỏng" else "Giọng đọc", style = MaterialTheme.typography.titleMedium)
                    val list = if (neural) clones else presets
                    if (list.isEmpty()) {
                        Text(if (neural) "Chưa tải mô hình nhân bản (Pocket TTS hoặc Chatterbox)." else "Chưa tải mô hình giọng đọc nào.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(goModels) { Text("Tải mô hình") }
                    } else list.forEach { m ->
                        ModelRow(m, activeModel?.id == m.id, !running) { if (neural) t.selectClone(m) else t.selectModel(m) }
                    }
                    val m = activeModel
                    if (m != null && !neural && m.voices.isNotEmpty()) {
                        val have = m.voices.filter { v -> File(vm.modelDirOf(m), "voice_${v.id}.bin").exists() }
                        val cur = voices[m.id] ?: t.voiceOf(m)
                        Text("Giọng", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            have.forEach { v -> FilterChip(cur == v.id, { t.setVoice(m, v.id) }, { Text(v.label) }, enabled = !running) }
                        }
                    }
                    if (m != null) {
                        Text("Tốc độ đọc: %.2fx".format(speed), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                        Slider(speed, { t.setSpeed((it * 20).toInt() / 20f) }, valueRange = 0.6f..1.5f, enabled = !running)
                    }
                }
            }
        }
        item {
            if (running) {
                Button({ t.cancel() }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Close, null); Spacer(Modifier.width(8.dp)); Text("Huỷ")
                }
            } else {
                Button({ t.start(chosenPreset, chosenClone) }, Modifier.fillMaxWidth(), enabled = canRun) {
                    Icon(Icons.Rounded.VolumeUp, null); Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            text.isBlank() -> "Nhập văn bản trước"
                            activeModel == null -> "Tải mô hình trước"
                            clone && !hasRef -> "Chọn âm thanh mẫu trước"
                            else -> "Tạo giọng đọc"
                        }
                    )
                }
            }
        }
        if (running) item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(job.message, style = MaterialTheme.typography.titleSmall)
                    if (job.progress > 0f) LinearProgressIndicator({ job.progress }, Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        job.error?.let { e ->
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text("Lỗi: $e", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }
        val path = job.resultPath
        if (job.phase == TtsPhase.DONE && path != null) item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Kết quả", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        IconButton({
                            if (playing) { player.pause(); playing = false }
                            else { player.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path)))); player.prepare(); player.play(); playing = true }
                        }) { Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Dừng" else "Nghe") }
                    }
                    if (job.info.isNotEmpty()) Text(job.info, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ saveAs.launch(t.suggestedName()) }, Modifier.weight(1f)) {
                            Icon(Icons.Rounded.Save, null); Spacer(Modifier.width(6.dp)); Text("Lưu WAV")
                        }
                        OutlinedButton({ t.share()?.let { ctx.startActivity(it) } }, Modifier.weight(1f)) {
                            Icon(Icons.Rounded.Share, null); Spacer(Modifier.width(6.dp)); Text("Chia sẻ")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MethodRow(selected: Boolean, title: String, note: String, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ModelRow(m: TtsModelSpec, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(m.name, style = MaterialTheme.typography.bodyLarge)
            val size = if (m.sizeMb > 0) " · ~${m.sizeMb} MB" else ""
            val ram = if (m.ramGb > 0) " · RAM ≥ ${m.ramGb} GB" else ""
            Text("${m.tier.label} ${m.speedHint}$size$ram", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
