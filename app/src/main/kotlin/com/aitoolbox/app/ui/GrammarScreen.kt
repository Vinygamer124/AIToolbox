package com.aitoolbox.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aitoolbox.app.MainViewModel
import com.aitoolbox.app.grammar.*
import kotlinx.coroutines.*

@Composable
fun GrammarScreen(vm: MainViewModel, goModels: () -> Unit) {
    val installed by vm.installed.collectAsStateWithLifecycle()
    val models = GrammarCatalog.all.filter { it.id in installed }
    var pick by rememberSaveable { mutableStateOf("") }
    val spec = models.firstOrNull { it.id == pick } ?: models.firstOrNull()
    var text by rememberSaveable { mutableStateOf("") }
    var fixes by remember { mutableStateOf<List<Fix>>(emptyList()) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val error = MaterialTheme.colorScheme.error

    fun apply(f: Fix) {
        val shift = f.replacement.length - (f.end - f.start)
        text = text.replaceRange(f.start, f.end, f.replacement)
        fixes = fixes.filter { it != f }.map { if (it.start >= f.end) Fix(it.start + shift, it.end + shift, it.replacement) else it }
    }

    val underline = VisualTransformation { src ->
        val b = AnnotatedString.Builder(src)
        fixes.filter { it.end <= src.length }.forEach {
            b.addStyle(SpanStyle(color = error, textDecoration = TextDecoration.Underline), it.start, it.end)
        }
        TransformedText(b.toAnnotatedString(), OffsetMapping.Identity)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (spec == null) {
            Text("Cần tải mô hình kiểm tra ngữ pháp trước.")
            Button(goModels) { Text("Tải mô hình") }
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            models.forEach { m ->
                FilterChip(m.id == spec.id, { pick = m.id; fixes = emptyList() },
                    { Text(if (m.id.startsWith("gec-en")) "English" else "Tiếng Việt") }, enabled = progress == null)
            }
        }
        OutlinedTextField(text, { text = it; fixes = emptyList(); status = "" }, Modifier.fillMaxWidth().heightIn(min = 180.dp),
            placeholder = { Text("Nhập hoặc dán văn bản") }, readOnly = progress != null, visualTransformation = underline)
        progress?.let { p -> LinearProgressIndicator({ p }, Modifier.fillMaxWidth()) }
        Button({
            progress = 0f; status = ""
            val input = text
            scope.launch {
                try {
                    val found = withContext(Dispatchers.Default) {
                        GrammarEngine(vm.modelDirOf(spec), spec).use { e -> e.check(input, { !isActive }) { progress = it } }
                    }
                    fixes = found
                    if (found.isEmpty()) status = "Không phát hiện lỗi."
                } catch (e: CancellationException) { throw e }
                catch (e: Throwable) { status = "Lỗi: ${e.message}" }
                finally { progress = null }
            }
        }, Modifier.fillMaxWidth(), enabled = text.isNotBlank() && progress == null) { Text("Kiểm tra") }
        if (status.isNotEmpty()) Text(status)
        if (fixes.size > 1) TextButton({ fixes.sortedByDescending { it.start }.forEach { apply(it) } }) { Text("Sửa tất cả (${fixes.size})") }
        fixes.forEach { f ->
            ListItem(
                headlineContent = { Text(f.replacement.ifEmpty { "(xoá)" }) },
                supportingContent = { Text(text.substring(f.start, f.end), textDecoration = TextDecoration.LineThrough) },
                trailingContent = { TextButton({ apply(f) }) { Text("Sửa") } },
            )
        }
    }
}
