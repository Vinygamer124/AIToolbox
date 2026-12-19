package com.aitoolbox.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.aitoolbox.app.Dl
import com.aitoolbox.app.MainViewModel
import com.aitoolbox.app.Phase
import com.aitoolbox.app.SepOutput
import com.aitoolbox.app.SepPhase
import com.aitoolbox.app.sep.SepCatalog
import com.aitoolbox.app.sep.SepModelSpec
import java.io.File

private fun fmtTime(sec: Long): String {
    if (sec < 0) return "--:--"
    val h = sec / 3600; val m = sec / 60 % 60; val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeparateScreen(vm: MainViewModel, goSubtitles: () -> Unit) {
    val ctx = LocalContext.current
    val job by vm.sepJob.collectAsStateWithLifecycle()
    val asrJob by vm.job.collectAsStateWithLifecycle()
    val installed by vm.installed.collectAsStateWithLifecycle()
    val dls by vm.downloads.collectAsStateWithLifecycle()
    val modelId by vm.sepModel.collectAsStateWithLifecycle()
    val output by vm.sepOutput.collectAsStateWithLifecycle()
    val denoise by vm.sepDenoise.collectAsStateWithLifecycle()
    val mux by vm.sepMux.collectAsStateWithLifecycle()
    val input by vm.sepInput.collectAsStateWithLifecycle()
    val inputName by vm.sepName.collectAsStateWithLifecycle()

    val running = job.phase == SepPhase.DECODE || job.phase == SepPhase.LOADING || job.phase == SepPhase.RUNNING
    val asrBusy = asrJob.phase == Phase.EXTRACT || asrJob.phase == Phase.LOADING || asrJob.phase == Phase.RUNNING
    val ready = input != null && modelId != null && modelId in installed && !running && !asrBusy

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.pickSepInput(u) }
    var pendingSave by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { u ->
        val p = pendingSave
        if (u != null && p != null) vm.saveStem(p, u)
        pendingSave = null
    }
    val saveVideo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { u ->
        val p = pendingSave
        if (u != null && p != null) vm.saveStem(p, u)
        pendingSave = null
    }

    // Trình phát nghe thử các stem.
    val player = remember { ExoPlayer.Builder(ctx).build() }
    var playing by remember { mutableStateOf<String?>(null) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) playing = null }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release() }
    }
    LaunchedEffect(job.outputs, running) { player.stop(); playing = null }
    fun toggle(path: String) {
        if (playing == path) { player.pause(); playing = null }
        else {
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))))
            player.prepare(); player.play(); playing = path
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Tách giọng / nhạc · Lọc ồn", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Chạy hoàn toàn trên máy bằng mô hình ONNX từ Hugging Face. Tách từ file nhạc hoặc video.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.VideoLibrary, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Text(inputName ?: "Chưa chọn tệp", Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium)
                    }
                    FilledTonalButton({ pick.launch(arrayOf("audio/*", "video/*")) }, enabled = !running) {
                        Text(if (input == null) "Chọn nhạc / video" else "Đổi tệp")
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Mô hình", style = MaterialTheme.typography.titleMedium)
                    SepCatalog.all.forEach { m ->
                        SepModelRow(vm, m, m.id in installed, dls[m.id], modelId == m.id, !running)
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Lọc ồn cho video", style = MaterialTheme.typography.titleMedium)
                            Text("Giữ giọng nói, bỏ tiếng ồn và nhạc nền, rồi ghép vào video MP4 mới (hình giữ nguyên, không mã hoá lại). Nên chọn mô hình tách GIỌNG và bật \"Giảm nhiễu\" bên dưới.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(mux, { vm.setSepMux(it) }, enabled = !running)
                    }
                    Text("Lấy ra", style = MaterialTheme.typography.titleMedium)
                    Text("Mô hình chỉ tạo trực tiếp một stem; stem còn lại được tính bằng bản gốc trừ stem đó, nên chọn Giọng hay Nhạc đều dùng được với mọi mô hình.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(output == "vocal" || mux, { vm.setSepOutput("vocal") }, { Text("Giọng") }, enabled = !running && !mux,
                            leadingIcon = { Icon(Icons.Rounded.Mic, null, Modifier.size(18.dp)) })
                        FilterChip(output == "music" && !mux, { vm.setSepOutput("music") }, { Text("Nhạc") }, enabled = !running && !mux,
                            leadingIcon = { Icon(Icons.Rounded.MusicNote, null, Modifier.size(18.dp)) })
                        FilterChip(output == "both" && !mux, { vm.setSepOutput("both") }, { Text("Cả hai") }, enabled = !running && !mux)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Giảm nhiễu", style = MaterialTheme.typography.bodyLarge)
                            Text("Sạch hơn một chút nhưng chậm gấp đôi.", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(denoise, { vm.setSepDenoise(it) }, enabled = !running)
                    }
                }
            }
        }
        item {
            if (running) {
                Button({ vm.cancelSep() }, Modifier.fillMaxWidth().height(56.dp)) {
                    Icon(Icons.Rounded.Close, null); Spacer(Modifier.width(8.dp)); Text("Huỷ")
                }
            } else {
                ExtendedFloatingActionButton(
                    onClick = { if (ready) vm.startSep() },
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = if (ready) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Icon(Icons.Rounded.GraphicEq, null); Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            asrBusy -> "Đang tạo phụ đề — chờ xong"
                            ready -> "Tách ngay"
                            else -> "Chọn tệp và tải mô hình"
                        }
                    )
                }
            }
        }
        if (job.phase != SepPhase.IDLE && job.phase != SepPhase.DONE) item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (job.phase == SepPhase.ERROR) "Lỗi: ${job.error}" else job.message,
                        style = MaterialTheme.typography.titleSmall
                    )
                    if (job.phase != SepPhase.ERROR) {
                        LinearProgressIndicator({ job.progress }, Modifier.fillMaxWidth())
                        Text("${(job.progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                    }
                    if (job.phase == SepPhase.RUNNING) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip({}, { Text(if (job.speed > 0) "%.2fx realtime".format(job.speed) else "đo tốc độ…") },
                                leadingIcon = { Icon(Icons.Rounded.Speed, null, Modifier.size(18.dp)) })
                            AssistChip({}, { Text("còn ${fmtTime(job.etaSec)}") })
                        }
                    }
                    if (running) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip({}, { Text(job.thermal) }, leadingIcon = { Icon(Icons.Rounded.Thermostat, null, Modifier.size(18.dp)) })
                            AssistChip({}, { Text("${job.threads} luồng") })
                        }
                    }
                }
            }
        }
        if (job.phase == SepPhase.DONE && job.outputs.isNotEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.CheckCircle, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Đã tách xong", style = MaterialTheme.typography.titleMedium)
                        }
                        job.outputs.forEach { o ->
                            StemRow(
                                o, playing == o.path,
                                onPlay = { toggle(o.path) },
                                onSave = { pendingSave = o.path; (if (o.kind == "video") saveVideo else save).launch(vm.suggestedStemName(o.path)) },
                                onShare = { ctx.startActivity(vm.shareStem(o.path)) },
                                onSubtitle = if (o.kind == "vocal") ({ player.pause(); playing = null; vm.useForSubtitles(o.path); goSubtitles() }) else null,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SepModelRow(vm: MainViewModel, m: SepModelSpec, installed: Boolean, dl: Dl?, selected: Boolean, enabled: Boolean) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (installed) RadioButton(selected, { vm.selectSepModel(m.id) }, enabled = enabled)
            else Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(m.name, style = MaterialTheme.typography.bodyLarge)
                Text("${m.speedHint}  ·  ~${m.sizeMb} MB  ·  ${m.repo}", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (installed && enabled) IconButton({ vm.deleteModel(m) }) { Icon(Icons.Rounded.Delete, "Xoá") }
        }
        Text(m.desc, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodySmall)
        Text(
            if (m.primaryIsVocal) "Mô hình cho ra giọng · nhạc = bản gốc − giọng"
            else "Mô hình cho ra nhạc · giọng = bản gốc − nhạc",
            Modifier.padding(start = 12.dp), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!m.verified) Text("Thông số theo mặc định MDX-Net gốc, chưa đối chiếu với repo — nếu tiếng ra lạ thì dùng bản khác.",
            Modifier.padding(start = 12.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        when {
            dl?.active == true -> Column(Modifier.padding(start = 12.dp)) {
                LinearProgressIndicator({ dl.progress }, Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${(dl.progress * 100).toInt()}%", Modifier.weight(1f))
                    TextButton({ vm.cancelDownload(m) }) { Text("Huỷ") }
                }
            }
            !installed -> Column(Modifier.padding(start = 12.dp)) {
                if (dl?.error != null) Text("Lỗi: ${dl.error}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                OutlinedButton({ vm.download(m) }) {
                    Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(if (dl?.error != null) "Thử lại" else "Tải về")
                }
            }
        }
    }
}

@Composable
private fun StemRow(o: SepOutput, isPlaying: Boolean, onPlay: () -> Unit, onSave: () -> Unit, onShare: () -> Unit, onSubtitle: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(when (o.kind) { "vocal" -> Icons.Rounded.Mic; "video" -> Icons.Rounded.Videocam; else -> Icons.Rounded.MusicNote }, null)
            Spacer(Modifier.width(8.dp))
            Text(o.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            IconButton(onPlay) { Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (isPlaying) "Dừng" else "Nghe") }
            IconButton(onSave) { Icon(Icons.Rounded.Save, if (o.kind == "video") "Lưu .mp4" else "Lưu .wav") }
            IconButton(onShare) { Icon(Icons.Rounded.Share, "Chia sẻ") }
        }
        if (onSubtitle != null) {
            TextButton(onSubtitle) {
                Icon(Icons.Rounded.Subtitles, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text("Tạo phụ đề từ giọng này")
            }
        }
    }
}
