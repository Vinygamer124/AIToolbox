package com.subtitleai.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.subtitleai.app.MainViewModel
import com.subtitleai.app.Phase
import com.subtitleai.app.SepPhase
import com.subtitleai.app.asr.ModelCatalog
import com.subtitleai.app.asr.ModelSpec

private fun fmt(sec: Long): String {
    if (sec < 0) return "--:--"
    val h = sec / 3600; val m = sec / 60 % 60; val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

@Composable
fun AppRoot(vm: MainViewModel) {
    var tab by remember { mutableIntStateOf(0) }
    val preview by vm.preview.collectAsStateWithLifecycle()
    BackHandler(enabled = preview) { vm.openPreview(false) }
    if (preview) { PreviewScreen(vm) { vm.openPreview(false) }; return }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Rounded.Subtitles, null) }, label = { Text("Phụ đề") })
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Rounded.GraphicEq, null) }, label = { Text("Tách âm") })
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Rounded.Memory, null) }, label = { Text("Mô hình") })
                NavigationBarItem(tab == 3, { tab = 3 }, { Icon(Icons.Rounded.Settings, null) }, label = { Text("Hiệu năng") })
            }
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            when (tab) {
                0 -> HomeScreen(vm) { tab = 2 }
                1 -> SeparateScreen(vm) { tab = 0 }
                2 -> ModelsScreen(vm)
                else -> SettingsScreen(vm)
            }
        }
    }
}

@Composable
private fun HomeScreen(vm: MainViewModel, goModels: () -> Unit) {
    val ctx = LocalContext.current
    val job by vm.job.collectAsStateWithLifecycle()
    val installed by vm.installed.collectAsStateWithLifecycle()
    val modelId by vm.modelId.collectAsStateWithLifecycle()
    val video by vm.video.collectAsStateWithLifecycle()
    val videoName by vm.videoName.collectAsStateWithLifecycle()
    val saved by vm.savedCues.collectAsStateWithLifecycle()

    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.pickVideo(u) }
    val saveSrt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { u ->
        if (u != null) ctx.contentResolver.openOutputStream(u)?.use { it.write(vm.srtText().toByteArray()) }
    }
    val askNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.startJob() }

    val running = job.phase == Phase.EXTRACT || job.phase == Phase.LOADING || job.phase == Phase.RUNNING
    val sepJob by vm.sepJob.collectAsStateWithLifecycle()
    val sepBusy = sepJob.phase == SepPhase.DECODE || sepJob.phase == SepPhase.LOADING || sepJob.phase == SepPhase.RUNNING
    val ready = video != null && modelId != null && modelId in installed && !running && !sepBusy
    val hasResult = job.phase == Phase.DONE || (job.phase == Phase.IDLE && saved.isNotEmpty())

    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Subtitle AI", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Tạo phụ đề tiếng Anh (.srt) ngay trên máy, không cần internet.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.VideoLibrary, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Text(videoName ?: "Chưa chọn video", Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium)
                    }
                    FilledTonalButton({ pickVideo.launch(arrayOf("video/*")) }, enabled = !running) {
                        Text(if (video == null) "Chọn video" else "Đổi video")
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Mô hình", style = MaterialTheme.typography.titleMedium)
                    val list = ModelCatalog.all.filter { it.id in installed }
                    if (list.isEmpty()) {
                        Text("Chưa có mô hình nào trên máy.", Modifier.padding(vertical = 8.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(goModels) { Text("Tải mô hình") }
                    } else list.forEach { m ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(modelId == m.id, { vm.selectModel(m.id) }, enabled = !running)
                            Column(Modifier.weight(1f)) {
                                Text(m.name, style = MaterialTheme.typography.bodyLarge)
                                Text("${m.speedHint}  ·  ~${m.sizeMb} MB", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        item {
            if (running) {
                Button({ vm.cancelJob() }, Modifier.fillMaxWidth().height(56.dp)) {
                    Icon(Icons.Rounded.Close, null); Spacer(Modifier.width(8.dp)); Text("Huỷ")
                }
            } else {
                ExtendedFloatingActionButton(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) askNotif.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.startJob()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = if (ready) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Icon(Icons.Rounded.Subtitles, null); Spacer(Modifier.width(8.dp))
                    Text(if (ready) "Tạo phụ đề" else if (sepBusy) "Đang tách âm — chờ xong" else "Chọn video và mô hình")
                }
            }
        }
        if (job.phase != Phase.IDLE) item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (job.phase == Phase.ERROR) "Lỗi: ${job.error}" else job.message,
                        style = MaterialTheme.typography.titleSmall
                    )
                    if (job.phase != Phase.ERROR) {
                        LinearProgressIndicator({ job.progress }, Modifier.fillMaxWidth())
                        Text("${(job.progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                    }
                    if (job.phase == Phase.RUNNING || job.phase == Phase.DONE) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip({}, { Text(if (job.speed > 0) "%.1fx realtime".format(job.speed) else "đo tốc độ…") },
                                leadingIcon = { Icon(Icons.Rounded.Speed, null, Modifier.size(18.dp)) })
                            if (job.phase == Phase.RUNNING)
                                AssistChip({}, { Text("còn ${fmt(job.etaSec)}") })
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
        if (running && job.cues.isNotEmpty()) {
            item { Text("Phụ đề mới nhất", style = MaterialTheme.typography.titleSmall) }
            items(job.cues.takeLast(4).reversed()) { c ->
                Text("[${fmt(c.start.toLong())}] ${c.text}", style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (hasResult) {
            item {
                val n = if (job.phase == Phase.DONE) job.cues.size else saved.size
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.CheckCircle, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Đã tạo $n dòng phụ đề", style = MaterialTheme.typography.titleMedium)
                        }
                        Button({ vm.openPreview(true) }, Modifier.fillMaxWidth(), enabled = video != null) {
                            Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text("Xem thử trên video")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ saveSrt.launch(vm.suggestedName()) }, Modifier.weight(1f)) {
                                Icon(Icons.Rounded.Save, null); Spacer(Modifier.width(6.dp)); Text("Lưu .srt")
                            }
                            OutlinedButton({ ctx.startActivity(vm.shareIntent()) }, Modifier.weight(1f)) {
                                Icon(Icons.Rounded.Share, null); Spacer(Modifier.width(6.dp)); Text("Chia sẻ")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelsScreen(vm: MainViewModel) {
    val installed by vm.installed.collectAsStateWithLifecycle()
    val dls by vm.downloads.collectAsStateWithLifecycle()
    val sel by vm.modelId.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Mô hình ONNX", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Bản int8 từ Hugging Face (tiếng Anh + đa ngữ có tiếng Việt) · tải một lần, dùng offline.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(ModelCatalog.all) { m -> ModelCard(vm, m, m.id in installed, dls[m.id], sel == m.id) }
    }
}

@Composable
private fun ModelCard(vm: MainViewModel, m: ModelSpec, installed: Boolean, dl: com.subtitleai.app.Dl?, selected: Boolean) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (selected && installed) AssistChip({}, { Text("Đang dùng") })
            }
            Text(m.desc, style = MaterialTheme.typography.bodyMedium)
            Text("${m.speedHint}  ·  ~${m.sizeMb} MB  ·  ${m.repo}", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                dl?.active == true -> {
                    LinearProgressIndicator({ dl.progress }, Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${(dl.progress * 100).toInt()}%", Modifier.weight(1f))
                        TextButton({ vm.cancelDownload(m) }) { Text("Huỷ") }
                    }
                }
                installed -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!selected) FilledTonalButton({ vm.selectModel(m.id) }) { Text("Dùng") }
                    OutlinedButton({ vm.deleteModel(m) }) {
                        Icon(Icons.Rounded.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Xoá")
                    }
                }
                else -> {
                    if (dl?.error != null) Text("Lỗi: ${dl.error}", color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                    Button({ vm.download(m) }) {
                        Icon(Icons.Rounded.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                        Text(if (dl?.error != null) "Thử lại" else "Tải về")
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(vm: MainViewModel) {
    val (threads, thermal, maxLine) = vm.settings.collectAsStateWithLifecycle().value
    val psize by vm.previewSize.collectAsStateWithLifecycle()
    val lang by vm.lang.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SettingCard("Ngôn ngữ (mô hình đa ngữ)", "Áp dụng cho Whisper đa ngữ. Chọn Tiếng Việt nếu người nói pha tiếng Anh: từ tiếng Anh vẫn được nhận ra.") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(lang == "vi", { vm.setLang("vi") }); Text("Tiếng Việt (pha Anh)")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(lang == "auto", { vm.setLang("auto") }); Text("Tự nhận diện")
                }
            }
        }
        item { Text("Hiệu năng", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }
        item {
            SettingCard("Số luồng CPU: $threads", "Nhiều luồng = nhanh hơn nhưng nóng và hao pin hơn. Mặc định ~ nửa số nhân.") {
                Slider(threads.toFloat(), { vm.setThreads(it.toInt()) }, valueRange = 1f..vm.prefs.maxThreads.toFloat(),
                    steps = (vm.prefs.maxThreads - 2).coerceAtLeast(0))
            }
        }
        item {
            SettingCard("Tự giảm tốc khi máy nóng", "Theo dõi nhiệt độ: nóng thì nghỉ giữa các đoạn, rất nóng thì tạm dừng tới khi nguội. Bật tiết kiệm pin sẽ tự giảm một nửa số luồng.") {
                Switch(thermal, { vm.setThermal(it) })
            }
        }
        item {
            SettingCard("Độ dài mỗi dòng SRT: $maxLine ký tự", "Câu dài hơn sẽ tự ngắt thành 2 dòng.") {
                Slider(maxLine.toFloat(), { vm.setMaxLine(it.toInt()) }, valueRange = 28f..60f)
            }
        }
        item {
            SettingCard("Cỡ chữ xem thử: $psize sp", "") {
                Slider(psize.toFloat(), { vm.setPreviewSize(it.toInt()) }, valueRange = 12f..32f)
            }
        }
    }
}

@Composable
private fun SettingCard(title: String, sub: String, control: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            control()
        }
    }
}
