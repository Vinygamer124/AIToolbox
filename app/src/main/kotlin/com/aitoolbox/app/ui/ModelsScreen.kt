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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.AssistChip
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
    CatId.SPEECH -> Icons.Rounded.RecordVoiceOver
    CatId.SEPARATE -> Icons.Rounded.GraphicEq
    CatId.OCR -> Icons.Rounded.TextFields
    CatId.IMAGE -> Icons.Rounded.AutoFixHigh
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
    val selected = setOfNotNull(asr, sep, det, rec) + imgSel.values.filterNotNull()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Mô hình", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Chia theo danh mục. Tải một lần từ Hugging Face, dùng offline.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Catalog.categories.forEach { cat ->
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
