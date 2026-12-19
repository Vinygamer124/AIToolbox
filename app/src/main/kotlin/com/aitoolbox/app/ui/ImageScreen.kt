package com.aitoolbox.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aitoolbox.app.MainViewModel
import com.aitoolbox.app.image.ImageCatalog
import com.aitoolbox.app.image.ImageTask

private val TASKS = listOf(ImageTask.UPSCALE, ImageTask.MATTE, ImageTask.DEPTH, ImageTask.STYLE, ImageTask.RETOUCH)
private val STYLES = listOf("Tự nhiên", "Rực rỡ", "Điện ảnh", "Chân dung", "Phim", "Trầm tối")

@Composable
fun ImageScreen(vm: MainViewModel, goModels: () -> Unit) {
    val ctx = LocalContext.current
    val img = vm.img
    val src by img.image.collectAsStateWithLifecycle()
    val name by img.name.collectAsStateWithLifecycle()
    val result by img.result.collectAsStateWithLifecycle()
    val info by img.resultInfo.collectAsStateWithLifecycle()
    val busy by img.busy.collectAsStateWithLifecycle()
    val progress by img.progress.collectAsStateWithLifecycle()
    val err by img.error.collectAsStateWithLifecycle()
    val installed by vm.installed.collectAsStateWithLifecycle()
    val sel by vm.imgSel.collectAsStateWithLifecycle()
    val maxSide by vm.imgMaxSide.collectAsStateWithLifecycle()

    var taskName by rememberSaveable { mutableStateOf(ImageTask.UPSCALE.name) }
    val task = ImageTask.valueOf(taskName)
    var style by rememberSaveable { mutableStateOf(0) }
    var showOriginal by rememberSaveable(result) { mutableStateOf(false) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) img.pick(u) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { u -> if (u != null) img.save(u) }

    val models = ImageCatalog.ofTask(task).filter { it.id in installed }
    val chosen = models.firstOrNull { it.id == sel[task] } ?: models.firstOrNull()
    val running = busy != null
    val canRun = src != null && chosen != null && !running

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Ảnh AI", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Phóng to, xoá nền, độ sâu, đổi style, chỉnh màu ngay trên máy, không cần internet.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Image, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            name?.let { n -> src?.let { "$n (${it.width}×${it.height})" } ?: n } ?: "Chưa chọn ảnh",
                            Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    FilledTonalButton({ pick.launch(arrayOf("image/*")) }, enabled = !running) {
                        Text(if (src == null) "Chọn ảnh" else "Đổi ảnh")
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Tác vụ", style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TASKS.forEach { t ->
                            FilterChip(task == t, { taskName = t.name }, { Text(t.title) }, enabled = !running)
                        }
                    }
                    Text(task.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (task == ImageTask.RETOUCH) {
                        Text("Phong cách", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            STYLES.forEachIndexed { i, n -> FilterChip(style == i, { style = i }, { Text(n) }, enabled = !running) }
                        }
                    }
                    Text("Mô hình", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                    if (models.isEmpty()) {
                        Text("Chưa tải mô hình ${task.title.lowercase()} nào (có ${ImageCatalog.ofTask(task).size} mô hình).",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(goModels) { Text("Tải mô hình") }
                    } else models.forEach { m ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(chosen?.id == m.id, { vm.select(m) }, enabled = !running)
                            Column(Modifier.weight(1f)) {
                                Text(m.name, style = MaterialTheme.typography.bodyLarge)
                                Text("${m.speedHint}  ·  ~${m.sizeMb} MB", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Text("Cạnh dài đầu vào tối đa: $maxSide px", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                    Slider(maxSide.toFloat(), { vm.setImgMaxSide((it / 128).toInt() * 128) }, valueRange = 512f..2560f, enabled = !running)
                    Text("Ảnh lớn hơn sẽ thu nhỏ trước khi xử lý. Phóng to x4 trên ảnh 1024 px cho ra 4096 px: lớn = đẹp hơn nhưng chậm, tốn RAM.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            if (running) {
                Button({ img.cancel() }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Close, null); Spacer(Modifier.width(8.dp)); Text("Huỷ")
                }
            } else {
                Button({ chosen?.let { img.run(it, style) } }, Modifier.fillMaxWidth(), enabled = canRun) {
                    Icon(Icons.Rounded.AutoFixHigh, null); Spacer(Modifier.width(8.dp))
                    Text(if (canRun) "Xử lý: ${task.title}" else if (src == null) "Chọn ảnh trước" else "Tải mô hình trước")
                }
            }
        }
        busy?.let {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(it, style = MaterialTheme.typography.titleSmall)
                        if (progress > 0f) LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
        }
        err?.let {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text("Lỗi: $it", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }
        val shownResult = result
        val original = src
        if (shownResult != null || original != null) item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (shownResult != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(!showOriginal, { showOriginal = false }, { Text("Kết quả") })
                            FilterChip(showOriginal, { showOriginal = true }, { Text("Ảnh gốc") })
                        }
                    }
                    val shown = if (shownResult != null && !showOriginal) shownResult else original
                    if (shown != null) {
                        val bmp = remember(shown) { shown.asImageBitmap() }
                        // Nền xám nhạt để thấy phần trong suốt khi xoá nền.
                        Box(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant)) {
                            Image(bmp, null, Modifier.fillMaxWidth().heightIn(max = 520.dp), contentScale = ContentScale.Fit)
                        }
                    }
                    if (shownResult != null) {
                        info?.let { Text("Kết quả: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ saveAs.launch(img.suggestedName()) }, Modifier.weight(1f)) {
                                Icon(Icons.Rounded.Save, null); Spacer(Modifier.width(6.dp)); Text("Lưu PNG")
                            }
                            OutlinedButton({ img.share()?.let { ctx.startActivity(it) } }, Modifier.weight(1f)) {
                                Icon(Icons.Rounded.Share, null); Spacer(Modifier.width(6.dp)); Text("Chia sẻ")
                            }
                        }
                    }
                }
            }
        }
    }
}
