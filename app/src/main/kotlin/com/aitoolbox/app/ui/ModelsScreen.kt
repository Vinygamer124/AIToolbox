package com.aitoolbox.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.rounded.Spellcheck
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aitoolbox.app.Dl
import com.aitoolbox.app.MainViewModel
import com.aitoolbox.app.asr.RemoteModel
import com.aitoolbox.app.catalog.CatId
import com.aitoolbox.app.catalog.Catalog
import com.aitoolbox.app.catalog.Category
import com.aitoolbox.app.image.ImageModelSpec
import com.aitoolbox.app.ocr.OcrModelSpec
import com.aitoolbox.app.ocr.OcrRole

private fun iconOf(id: CatId): ImageVector = when (id) {
    CatId.GRAMMAR -> Icons.Rounded.Spellcheck
    CatId.SPEECH -> Icons.Rounded.RecordVoiceOver
    CatId.SEPARATE -> Icons.Rounded.GraphicEq
    CatId.OCR -> Icons.Rounded.TextFields
    CatId.IMAGE -> Icons.Rounded.AutoFixHigh
    CatId.TTS -> Icons.Rounded.VolumeUp
}

@Composable
fun ModelsScreen(vm: MainViewModel) {
    val installed by vm.installed.collectAsStateWithLifecycle()
    val dls by vm.downloads.collectAsStateWithLifecycle()
    val asr by vm.modelId.collectAsStateWithLifecycle()
    val sep by vm.sepModel.collectAsStateWithLifecycle()
    val det by vm.ocrDet.collectAsStateWithLifecycle()
    val rec by vm.ocrRec.collectAsStateWithLifecycle()
    val imgSel by vm.imgSel.collectAsStateWithLifecycle()
    val ttsPre by vm.tts.presetId.collectAsStateWithLifecycle()
    val ttsClone by vm.tts.cloneId.collectAsStateWithLifecycle()
    val rev by vm.ttsRev.collectAsStateWithLifecycle()
    val cats = remember(rev) { Catalog.categories }
    val selected = setOfNotNull(asr, sep, det, rec, ttsPre, ttsClone) + imgSel.values.filterNotNull()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Mô hình", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Chia theo danh mục. Tải một lần từ Hugging Face, dùng offline.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        cats.forEach { cat ->
            item(key = cat.id.name) { CategoryBlock(vm, cat, installed, dls, selected) }
        }
    }
}

@Composable
private fun CategoryBlock(vm: MainViewModel, cat: Category, installed: Set<String>, dls: Map<String, Dl>, selected: Set<String>) {
    var open by rememberSaveable(cat.id.name) { mutableStateOf(cat.id == CatId.OCR) }
    val have = cat.models.count { it.id in installed }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(bottom = if (open) 12.dp else 0.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(iconOf(cat.id), null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(cat.title, style = MaterialTheme.typography.titleMedium)
                    Text("${cat.note} · đã tải $have/${cat.models.size}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open) "Thu gọn" else "Mở rộng")
            }
            if (open) {
                if (cat.id == CatId.OCR) OcrQuickStart(vm, installed, dls)
                if (cat.id == CatId.TTS) TtsAddLanguage(vm)
                cat.subs.forEach { sub ->
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Text(sub.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text(sub.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    sub.models.forEach { m ->
                        ModelItem(vm, m, m.id in installed, dls[m.id], m.id in selected)
                    }
                }
            }
        }
    }
}

@Composable
private fun OcrQuickStart(vm: MainViewModel, installed: Set<String>, dls: Map<String, Dl>) {
    val core = listOf("ocr-det-small", "ocr-rec-small")
    val missingCore = core.any { it !in installed }
    val busy = dls.values.any { it.active }
    if (!missingCore) return
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Bắt đầu nhanh: tải bộ khuyên dùng (~31 MB) gồm tìm vùng chữ Small + đọc chữ Small.",
            style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ vm.downloadOcrRecommended(false) }, enabled = !busy) { Text("Tải bộ khuyên dùng") }
            OutlinedButton({ vm.downloadOcrRecommended(true) }, enabled = !busy) { Text("+ emoji (~77 MB)") }
        }
    }
}

@Composable
private fun ModelItem(vm: MainViewModel, m: RemoteModel, installed: Boolean, dl: Dl?, selected: Boolean) {
    // Emoji và mô hình ảnh chưa chạy được không có bước "chọn dùng": chỉ tải / xoá.
    val isEmoji = (m is OcrModelSpec && m.role == OcrRole.EMOJI) || (m is ImageModelSpec && !m.runnable)
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (installed && (selected || isEmoji)) AssistChip({}, { Text(if (isEmoji) "Đã tải" else "Đang dùng") })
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
                    if (!selected && !isEmoji) FilledTonalButton({ vm.select(m) }) { Text("Dùng") }
                    OutlinedButton({ vm.deleteModel(m) }) {
                        Icon(Icons.Rounded.Delete, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Xoá")
                    }
                }
                else -> {
                    if (dl?.error != null) Text("Lỗi: ${dl.error}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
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
private fun TtsAddLanguage(vm: MainViewModel) {
    var show by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var repo by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("onnx/model_quantized.onnx") }
    var err by remember { mutableStateOf<String?>(null) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Gói MMS có sẵn trên repo Xenova chưa chắc đủ mọi ngôn ngữ (kể cả tiếng Việt). Có file ONNX riêng thì thêm tại đây.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton({ show = true }) {
            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Thêm gói ngôn ngữ từ repo của bạn")
        }
    }
    if (show) AlertDialog(
        onDismissRequest = { show = false },
        title = { Text("Thêm gói ngôn ngữ MMS") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Tên (vd. Tiếng Việt)") }, singleLine = true)
                OutlinedTextField(code, { code = it }, label = { Text("Mã ngôn ngữ (vd. vie)") }, singleLine = true)
                OutlinedTextField(repo, { repo = it }, label = { Text("Repo Hugging Face (user/repo)") }, singleLine = true)
                OutlinedTextField(path, { path = it }, label = { Text("File ONNX trong repo") }, singleLine = true)
                Text("Repo cần có file ONNX kiểu VITS của MMS (vào input_ids + attention_mask, ra waveform) và vocab.json ở thư mục gốc.",
                    style = MaterialTheme.typography.bodySmall)
                err?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton({
                err = vm.addCustomTts(name, code, repo, path)
                if (err == null) { show = false; name = ""; code = ""; repo = "" }
            }) { Text("Thêm") }
        },
        dismissButton = { TextButton({ show = false }) { Text("Đóng") } },
    )
}
