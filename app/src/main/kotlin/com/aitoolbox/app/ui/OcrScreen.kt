package com.aitoolbox.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aitoolbox.app.MainViewModel
import com.aitoolbox.app.OcrPhase
import com.aitoolbox.app.Phase
import com.aitoolbox.app.SepPhase
import com.aitoolbox.app.ocr.FlatToken
import com.aitoolbox.app.ocr.OcrCatalog
import com.aitoolbox.app.ocr.OcrResult
import com.aitoolbox.app.ocr.Roi
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private fun fmtMs(ms: Long): String {
    val s = ms / 1000
    return "%02d:%02d".format(s / 60, s % 60)
}

private fun shareText(ctx: android.content.Context, text: String) {
    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    ctx.startActivity(Intent.createChooser(i, "Chia sẻ văn bản").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
fun OcrScreen(vm: MainViewModel, goModels: () -> Unit) {
    var mode by rememberSaveable { mutableIntStateOf(0) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Nhận chữ (OCR)", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Đọc chữ trong ảnh và video ngay trên máy: biết vùng chữ, bôi chọn, sao chép, nhận cả emoji.",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(mode == 0, { mode = 0 }, { Text("Ảnh") }, leadingIcon = { Icon(Icons.Rounded.Image, null, Modifier.size(18.dp)) })
                FilterChip(mode == 1, { mode = 1 }, { Text("Video / phụ đề cứng") }, leadingIcon = { Icon(Icons.Rounded.VideoLibrary, null, Modifier.size(18.dp)) })
            }
        }
        item { ModelStatus(vm, goModels) }
        if (mode == 0) item { ImageSection(vm) } else videoItems(vm)
    }
}

@Composable
private fun ModelStatus(vm: MainViewModel, goModels: () -> Unit) {
    val installed by vm.installed.collectAsStateWithLifecycle()
    val dls by vm.downloads.collectAsStateWithLifecycle()
    val detId by vm.ocrDet.collectAsStateWithLifecycle()
    val recId by vm.ocrRec.collectAsStateWithLifecycle()
    val det = OcrCatalog.byId(detId)
    val rec = OcrCatalog.byId(recId)
    val emoji = OcrCatalog.byId(OcrCatalog.EMOJI_ID)!!
    val ready = det != null && det.id in installed && rec != null && rec.id in installed
    val ocrDl = OcrCatalog.all.mapNotNull { dls[it.id] }.filter { it.active }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Bộ nhận dạng", style = MaterialTheme.typography.titleMedium)
            Text("Tìm vùng chữ: " + (det?.takeIf { it.id in installed }?.name ?: "chưa tải"), style = MaterialTheme.typography.bodyMedium)
            Text("Đọc chữ: " + (rec?.takeIf { it.id in installed }?.name ?: "chưa tải"), style = MaterialTheme.typography.bodyMedium)
            Text("Emoji: " + if (emoji.id in installed) "đã tải (bật/tắt ở tab Hiệu năng)" else "chưa tải (tuỳ chọn)",
                style = MaterialTheme.typography.bodyMedium)
            if (ocrDl.isNotEmpty()) {
                LinearProgressIndicator({ ocrDl.map { it.progress }.average().toFloat() }, Modifier.fillMaxWidth().padding(top = 6.dp))
            } else if (!ready) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    Button({ vm.downloadOcrRecommended(false) }) { Text("Tải bộ khuyên dùng") }
                    OutlinedButton(goModels) { Text("Tab Mô hình") }
                }
            } else if (emoji.id !in installed) {
                OutlinedButton({ vm.download(emoji) }, Modifier.padding(top = 6.dp)) { Text("Tải bộ nhận emoji (~46 MB)") }
            }
        }
    }
}

// ============================ ẢNH ============================

@Composable
private fun ImageSection(vm: MainViewModel) {
    val ctx = LocalContext.current
    val ocr = vm.ocr
    val img by ocr.image.collectAsStateWithLifecycle()
    val name by ocr.imageName.collectAsStateWithLifecycle()
    val result by ocr.result.collectAsStateWithLifecycle()
    val busy by ocr.busy.collectAsStateWithLifecycle()
    val bp by ocr.busyProgress.collectAsStateWithLifecycle()
    val err by ocr.error.collectAsStateWithLifecycle()
    val ms by ocr.elapsedMs.collectAsStateWithLifecycle()
    val clip = LocalClipboardManager.current
    var sel by remember(result) { mutableStateOf(emptySet<Int>()) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) ocr.pickImage(u) }

    fun copy(text: String) {
        clip.setText(AnnotatedString(text))
        Toast.makeText(ctx, "Đã sao chép", Toast.LENGTH_SHORT).show()
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Image, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text(name ?: "Chưa chọn ảnh", Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ pick.launch(arrayOf("image/*")) }, enabled = busy == null) {
                        Text(if (img == null) "Chọn ảnh" else "Đổi ảnh")
                    }
                    if (img != null) OutlinedButton({ ocr.rescan() }, enabled = busy == null) { Text("Quét lại") }
                }
            }
        }
        busy?.let {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(it, style = MaterialTheme.typography.titleSmall)
                    if (bp > 0f) LinearProgressIndicator({ bp }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        err?.let {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text("Lỗi: $it", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
        img?.let { bmp ->
            OcrImageView(bmp, result, sel) { sel = it }
            result?.let { r ->
                val words = r.flat.size
                Text(
                    "${r.lines.size} dòng · $words từ · ${ms} ms. Chạm vào từ để chọn, đặt ngón tay lên chữ rồi kéo để bôi cả đoạn.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ sel = r.flat.indices.toSet() }, Modifier.weight(1f)) {
                        Icon(Icons.Rounded.SelectAll, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Tất cả")
                    }
                    OutlinedButton({ sel = emptySet() }, Modifier.weight(1f), enabled = sel.isNotEmpty()) { Text("Bỏ chọn") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ copy(if (sel.isEmpty()) r.text else r.textOf(sel)) }, Modifier.weight(1f), enabled = r.flat.isNotEmpty()) {
                        Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                        Text(if (sel.isEmpty()) "Sao chép tất cả" else "Sao chép (${sel.size})")
                    }
                    OutlinedButton({ shareText(ctx, if (sel.isEmpty()) r.text else r.textOf(sel)) }, Modifier.weight(1f), enabled = r.flat.isNotEmpty()) {
                        Icon(Icons.Rounded.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Chia sẻ")
                    }
                }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    SelectionContainer {
                        Text(r.text.ifBlank { "(không thấy chữ trong ảnh)" }, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}

private fun nearestToken(flat: List<FlatToken>, p: Offset, s: Float, maxDistPx: Float = 48f): Int {
    if (flat.isEmpty() || s <= 0f) return -1
    val ix = p.x / s
    val iy = p.y / s
    var best = -1
    var bd = Float.MAX_VALUE
    for (i in flat.indices) {
        val t = flat[i].token
        val dx = max(max(t.x0 - ix, ix - t.x1), 0f)
        val dy = max(max(t.y0 - iy, iy - t.y1), 0f)
        val d = hypot(dx, dy)
        if (d < bd) { bd = d; best = i }
    }
    return if (best >= 0 && bd * s < maxDistPx) best else -1
}

@Composable
private fun OcrImageView(bmp: Bitmap, res: OcrResult?, sel: Set<Int>, onSel: (Set<Int>) -> Unit) {
    val img = remember(bmp) { bmp.asImageBitmap() }
    val flat = res?.flat ?: emptyList()
    val curSel by rememberUpdatedState(sel)
    val curOnSel by rememberUpdatedState(onSel)
    val primary = MaterialTheme.colorScheme.primary
    Box(Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height).clip(RoundedCornerShape(12.dp))) {
        Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(flat) {
                    detectTapGestures(onTap = { p ->
                        val i = nearestToken(flat, p, size.width.toFloat() / bmp.width)
                        if (i >= 0) curOnSel(if (i in curSel) curSel - i else curSel + i)
                    })
                }
                // Kéo là bôi ngay (không cần giữ), như Google Lens: đặt ngón tay lên chữ rồi kéo.
                // Nếu chạm xuống chỗ không có chữ thì bỏ qua để danh sách vẫn cuộn được.
                .pointerInput(flat) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val sc = size.width.toFloat() / bmp.width
                        val anchor = nearestToken(flat, down.position, sc)
                        if (anchor < 0) return@awaitEachGesture
                        val moved = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                            ?: return@awaitEachGesture          // chạm nhanh: để onTap xử lý
                        curOnSel(setOf(anchor))
                        var last = anchor
                        drag(moved.id) { change ->
                            // khi kéo, lấy từ gần nhất bất kể xa (kể cả kéo ra khoảng trống giữa các dòng)
                            val i = nearestToken(flat, change.position, sc, Float.MAX_VALUE)
                            if (i >= 0 && i != last) {
                                last = i
                                curOnSel((min(anchor, i)..max(anchor, i)).toSet())
                            }
                            change.consume()
                        }
                    }
                }
        ) {
            val s = size.width / bmp.width
            res?.lines?.forEach { l ->
                drawRect(
                    primary.copy(alpha = 0.55f), Offset(l.x0 * s, l.y0 * s),
                    Size((l.x1 - l.x0) * s, (l.y1 - l.y0) * s), style = Stroke(width = 2f),
                )
            }
            for (i in sel) {
                val t = flat.getOrNull(i)?.token ?: continue
                drawRect(primary.copy(alpha = 0.40f), Offset(t.x0 * s, t.y0 * s), Size((t.x1 - t.x0) * s, (t.y1 - t.y0) * s))
            }
        }
    }
}

// ============================ VIDEO ============================

private fun LazyListScope.videoItems(vm: MainViewModel) {
    item { VideoPickCard(vm) }
    item { RoiCard(vm) }
    item { VideoRunCard(vm) }
    item { VideoProgressCard(vm) }
    item { VideoResultCard(vm) }
    item { VideoCueList(vm) }
}

@Composable
private fun VideoPickCard(vm: MainViewModel) {
    val ocr = vm.ocr
    val video by ocr.video.collectAsStateWithLifecycle()
    val name by ocr.videoName.collectAsStateWithLifecycle()
    val job by ocr.job.collectAsStateWithLifecycle()
    val running = job.phase == OcrPhase.LOADING || job.phase == OcrPhase.RUNNING
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) ocr.pickVideo(u) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.VideoLibrary, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text(name ?: "Chưa chọn video", Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium)
            }
            FilledTonalButton({ pick.launch(arrayOf("video/*")) }, enabled = !running) {
                Text(if (video == null) "Chọn video" else "Đổi video")
            }
        }
    }
}

@Composable
private fun RoiCard(vm: MainViewModel) {
    val ocr = vm.ocr
    val frame by ocr.frame.collectAsStateWithLifecycle()
    val roi by ocr.roi.collectAsStateWithLifecycle()
    val pos by ocr.framePos.collectAsStateWithLifecycle()
    val dur by ocr.durationMs.collectAsStateWithLifecycle()
    val test by ocr.testText.collectAsStateWithLifecycle()
    val busy by ocr.busy.collectAsStateWithLifecycle()
    val err by ocr.error.collectAsStateWithLifecycle()
    val job by ocr.job.collectAsStateWithLifecycle()
    val running = job.phase == OcrPhase.LOADING || job.phase == OcrPhase.RUNNING
    val f = frame ?: return
    var slider by remember(pos) { mutableFloatStateOf(pos.toFloat()) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Khoanh vùng chữ", style = MaterialTheme.typography.titleMedium)
            Text("Kéo để vẽ khung mới, kéo góc để đổi cỡ, kéo trong khung để dời. Chỉ quét trong khung nên nhanh và ít nhiễu.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            RoiEditor(f, roi) { ocr.setRoi(it) }
            if (dur > 0) {
                Text("Khung hình tại ${fmtMs(slider.toLong())} / ${fmtMs(dur)}", style = MaterialTheme.typography.labelMedium)
                Slider(slider, { slider = it }, valueRange = 0f..max(1f, dur.toFloat()),
                    onValueChangeFinished = { ocr.seekFrame(slider.toLong()) }, enabled = !running)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(roi == Roi.BOTTOM, { ocr.setRoi(Roi.BOTTOM) }, { Text("Dải dưới") })
                FilterChip(roi == Roi.FULL, { ocr.setRoi(Roi.FULL) }, { Text("Cả khung") })
                FilterChip(roi == Roi(0.04f, 0.40f, 0.96f, 0.60f), { ocr.setRoi(Roi(0.04f, 0.40f, 0.96f, 0.60f)) }, { Text("Giữa") })
            }
            OutlinedButton({ ocr.testFrame() }, enabled = busy == null && !running) { Text("Thử đọc khung này") }
            if (busy != null) Text(busy ?: "", style = MaterialTheme.typography.bodySmall)
            test?.let {
                SelectionContainer { Text(it, style = MaterialTheme.typography.bodyLarge) }
            }
            err?.let { Text("Lỗi: $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun RoiEditor(frame: Bitmap, roi: Roi, onRoi: (Roi) -> Unit) {
    val img = remember(frame) { frame.asImageBitmap() }
    val curRoi by rememberUpdatedState(roi)
    val cb by rememberUpdatedState(onRoi)
    val primary = MaterialTheme.colorScheme.primary
    Box(Modifier.fillMaxWidth().aspectRatio(frame.width.toFloat() / frame.height).clip(RoundedCornerShape(12.dp))) {
        Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                var mode = 0               // 1 = dời, 2 = kéo góc, 3 = vẽ mới
                var fx = 0f
                var fy = 0f
                var startRoi = Roi.FULL
                var startPt = Offset.Zero
                detectDragGestures(
                    onDragStart = { p ->
                        val w = size.width.toFloat(); val h = size.height.toFloat()
                        val r = curRoi
                        val px = p.x / w; val py = p.y / h
                        val tol = 36.dp.toPx()
                        mode = 0
                        for (cx in listOf(r.l, r.r)) for (cy in listOf(r.t, r.b)) {
                            if (mode == 0 && abs(px - cx) * w < tol && abs(py - cy) * h < tol) {
                                fx = if (cx == r.l) r.r else r.l
                                fy = if (cy == r.t) r.b else r.t
                                mode = 2
                            }
                        }
                        if (mode == 0) {
                            if (px in r.l..r.r && py in r.t..r.b) { mode = 1; startRoi = r; startPt = p }
                            else { mode = 3; fx = px; fy = py }
                        }
                    },
                    onDrag = { ch, _ ->
                        ch.consume()
                        val w = size.width.toFloat(); val h = size.height.toFloat()
                        val px = (ch.position.x / w).coerceIn(0f, 1f)
                        val py = (ch.position.y / h).coerceIn(0f, 1f)
                        if (mode == 1) {
                            val rw = startRoi.r - startRoi.l; val rh = startRoi.b - startRoi.t
                            val nl = (startRoi.l + (ch.position.x - startPt.x) / w).coerceIn(0f, 1f - rw)
                            val nt = (startRoi.t + (ch.position.y - startPt.y) / h).coerceIn(0f, 1f - rh)
                            cb(Roi(nl, nt, nl + rw, nt + rh))
                        } else if (mode == 2 || mode == 3) {
                            val l = min(fx, px); val r = max(fx, px); val t = min(fy, py); val b = max(fy, py)
                            if (r - l > 0.03f && b - t > 0.02f) cb(Roi(l, t, r, b))
                        }
                    },
                )
            }
        ) {
            val w = size.width; val h = size.height
            val x0 = roi.l * w; val y0 = roi.t * h; val x1 = roi.r * w; val y1 = roi.b * h
            val dim = Color.Black.copy(alpha = 0.5f)
            drawRect(dim, Offset(0f, 0f), Size(w, y0))
            drawRect(dim, Offset(0f, y1), Size(w, h - y1))
            drawRect(dim, Offset(0f, y0), Size(x0, y1 - y0))
            drawRect(dim, Offset(x1, y0), Size(w - x1, y1 - y0))
            drawRect(primary, Offset(x0, y0), Size(x1 - x0, y1 - y0), style = Stroke(width = 4f))
            for (cx in listOf(x0, x1)) for (cy in listOf(y0, y1)) drawCircle(primary, 14f, Offset(cx, cy))
        }
    }
}

@Composable
private fun VideoRunCard(vm: MainViewModel) {
    val ctx = LocalContext.current
    val ocr = vm.ocr
    val video by ocr.video.collectAsStateWithLifecycle()
    val step by ocr.stepMs.collectAsStateWithLifecycle()
    val job by ocr.job.collectAsStateWithLifecycle()
    val asr by vm.job.collectAsStateWithLifecycle()
    val sep by vm.sepJob.collectAsStateWithLifecycle()
    val installed by vm.installed.collectAsStateWithLifecycle()
    val detId by vm.ocrDet.collectAsStateWithLifecycle()
    val recId by vm.ocrRec.collectAsStateWithLifecycle()
    val busy by ocr.busy.collectAsStateWithLifecycle()
    val running = job.phase == OcrPhase.LOADING || job.phase == OcrPhase.RUNNING
    val other = asr.phase == Phase.EXTRACT || asr.phase == Phase.LOADING || asr.phase == Phase.RUNNING ||
        sep.phase == SepPhase.DECODE || sep.phase == SepPhase.LOADING || sep.phase == SepPhase.RUNNING
    val ready = video != null && detId in installed && recId in installed && !running && !other && busy == null
    val askNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ocr.startVideo() }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Quét cả video", style = MaterialTheme.typography.titleMedium)
            Text("Lấy khung hình theo chu kỳ trong vùng đã khoanh, gộp các khung cùng chữ thành phụ đề (.srt). Khung giống nhau được bỏ qua nên rất nhanh với phụ đề ít đổi.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Chu kỳ lấy khung", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(250L to "0,25 s", 500L to "0,5 s", 1000L to "1 s").forEach { (ms, label) ->
                    FilterChip(step == ms, { ocr.setStep(ms) }, { Text(label) }, enabled = !running)
                }
            }
            if (running) {
                Button({ ocr.cancelVideo() }, Modifier.fillMaxWidth().height(56.dp)) {
                    Icon(Icons.Rounded.Close, null); Spacer(Modifier.width(8.dp)); Text("Huỷ")
                }
            } else {
                ExtendedFloatingActionButton(
                    onClick = {
                        if (!ready) return@ExtendedFloatingActionButton
                        if (Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) askNotif.launch(Manifest.permission.POST_NOTIFICATIONS) else ocr.startVideo()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = if (ready) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Icon(Icons.Rounded.TextFields, null); Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            other -> "Đang có tác vụ khác — chờ xong"
                            ready -> "Quét chữ trong video"
                            else -> "Chọn video và tải mô hình"
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoProgressCard(vm: MainViewModel) {
    val job by vm.ocr.job.collectAsStateWithLifecycle()
    if (job.phase == OcrPhase.IDLE || job.phase == OcrPhase.DONE) return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (job.phase == OcrPhase.ERROR) "Lỗi: ${job.error}" else job.message, style = MaterialTheme.typography.titleSmall)
            if (job.phase != OcrPhase.ERROR) {
                LinearProgressIndicator({ job.progress }, Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip({}, { Text("${(job.progress * 100).toInt()}%") })
                    if (job.phase == OcrPhase.RUNNING) {
                        AssistChip({}, { Text("${job.frames} khung") })
                        AssistChip({}, { Text("còn ${if (job.etaSec < 0) "--:--" else fmtMs(job.etaSec * 1000)}") })
                    }
                    if (job.thermal.isNotEmpty()) AssistChip({}, { Text(job.thermal) })
                }
            }
        }
    }
}

@Composable
private fun VideoResultCard(vm: MainViewModel) {
    val ctx = LocalContext.current
    val ocr = vm.ocr
    val job by ocr.job.collectAsStateWithLifecycle()
    val clip = LocalClipboardManager.current
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { u ->
        if (u != null) ctx.contentResolver.openOutputStream(u)?.use { it.write(ocr.srtText().toByteArray()) }
    }
    if (job.phase != OcrPhase.DONE) return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, null)
                Spacer(Modifier.width(8.dp))
                Text(if (job.cues.isEmpty()) "Không thấy chữ nào trong vùng đã khoanh" else "Đã quét ${job.cues.size} dòng chữ",
                    style = MaterialTheme.typography.titleMedium)
            }
            if (job.cues.isNotEmpty()) {
                Button({ vm.openOcrPreview() }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text("Xem thử trên video")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ save.launch(ocr.suggestedSrtName()) }, Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Save, null); Spacer(Modifier.width(6.dp)); Text("Lưu .srt")
                    }
                    OutlinedButton({ ctx.startActivity(ocr.shareSrt()) }, Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Share, null); Spacer(Modifier.width(6.dp)); Text("Chia sẻ")
                    }
                }
                OutlinedButton({
                    clip.setText(AnnotatedString(ocr.allVideoText()))
                    Toast.makeText(ctx, "Đã sao chép toàn bộ chữ", Toast.LENGTH_SHORT).show()
                }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.ContentCopy, null); Spacer(Modifier.width(6.dp)); Text("Sao chép toàn bộ chữ")
                }
            }
        }
    }
}

@Composable
private fun VideoCueList(vm: MainViewModel) {
    val job by vm.ocr.job.collectAsStateWithLifecycle()
    if (job.cues.isEmpty()) return
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        SelectionContainer {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (job.phase == OcrPhase.DONE) "Chữ đã quét" else "Chữ mới nhất", style = MaterialTheme.typography.titleSmall)
                val shown = if (job.phase == OcrPhase.DONE) job.cues else job.cues.takeLast(6)
                shown.forEach { c ->
                    Text("[${fmtMs((c.start * 1000).toLong())}] ${c.text.replace('\n', ' ')}", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
