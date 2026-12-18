package com.aitoolbox.app

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.aitoolbox.app.asr.ModelStore
import com.aitoolbox.app.image.ImageEngine
import com.aitoolbox.app.image.ImageModelSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** Trạng thái và thao tác của tab Ảnh (phóng to / xoá nền / độ sâu). */
class ImageController(private val app: Application, private val scope: CoroutineScope, private val prefs: Prefs) {
    private val _image = MutableStateFlow<Bitmap?>(null)
    val image: StateFlow<Bitmap?> = _image.asStateFlow()
    private val _name = MutableStateFlow<String?>(null)
    val name = _name.asStateFlow()

    /** Bản xem trước của kết quả (tối đa ~2048 px); bản đầy đủ nằm trong file PNG. */
    private val _result = MutableStateFlow<Bitmap?>(null)
    val result: StateFlow<Bitmap?> = _result.asStateFlow()
    private val _resultInfo = MutableStateFlow<String?>(null)
    val resultInfo = _resultInfo.asStateFlow()
    private val _resultLabel = MutableStateFlow("")
    val resultLabel = _resultLabel.asStateFlow()

    private val _busy = MutableStateFlow<String?>(null)
    val busy = _busy.asStateFlow()
    private val _progress = MutableStateFlow(0f)
    val progress = _progress.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    @Volatile private var cancelFlag = false

    private fun outDir() = File(app.filesDir, "image").apply { mkdirs() }
    private fun outFile() = File(outDir(), "result.png")

    fun pick(uri: Uri) {
        if (_busy.value != null) return
        scope.launch(Dispatchers.Default) {
            try {
                _busy.value = "Đọc ảnh…"; _progress.value = 0f; _error.value = null
                val bmp = loadBitmap(uri)
                clearResult()
                _image.value = bmp
                _name.value = displayName(uri) ?: "anh"
            } catch (e: Throwable) {
                _error.value = e.message ?: "Không đọc được ảnh"
            } finally {
                _busy.value = null
            }
        }
    }

    private fun clearResult() {
        _result.value = null; _resultInfo.value = null
        outFile().delete()
    }

    fun cancel() { cancelFlag = true }

    fun run(spec: ImageModelSpec, style: Int = 0) {
        val src = _image.value ?: return
        if (_busy.value != null) return
        cancelFlag = false
        scope.launch(Dispatchers.Default) {
            try {
                _error.value = null
                _busy.value = "Nạp mô hình…"; _progress.value = 0f
                val store = ModelStore(app)
                if (!store.isInstalled(spec)) error("Chưa tải mô hình này (tab Mô hình → Ảnh)")
                val t0 = System.currentTimeMillis()
                val out = ImageEngine.run(
                    store.dir(spec), spec, src, prefs.threads, prefs.imgMaxSide,
                    { m, p -> _busy.value = m; _progress.value = p }, { cancelFlag }, style,
                )
                _busy.value = "Lưu kết quả…"; _progress.value = 0f
                outFile().outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
                val secs = (System.currentTimeMillis() - t0) / 1000.0
                val info = "${out.width}×${out.height} px · %.1f giây".format(secs)
                val preview = fitPreview(out, 2048)
                if (preview !== out) out.recycle()
                _result.value = preview
                _resultInfo.value = info
                _resultLabel.value = spec.task.name.lowercase()
            } catch (e: ImageEngine.Cancelled) {
                _error.value = "Đã huỷ"
            } catch (e: OutOfMemoryError) {
                _error.value = "Hết RAM. Giảm \"Cạnh dài đầu vào\" ở tab Ảnh hoặc chọn mô hình nhẹ hơn."
            } catch (e: Throwable) {
                _error.value = e.message ?: e.javaClass.simpleName
            } finally {
                _busy.value = null
            }
        }
    }

    private fun fitPreview(b: Bitmap, maxSide: Int): Bitmap {
        val m = max(b.width, b.height)
        if (m <= maxSide) return b
        val s = maxSide.toFloat() / m
        return Bitmap.createScaledBitmap(b, (b.width * s).roundToInt(), (b.height * s).roundToInt(), true)
    }

    fun hasResultFile() = outFile().exists() && outFile().length() > 0

    fun suggestedName(): String {
        val base = (_name.value ?: "anh").substringBeforeLast('.')
        return "${base}_${_resultLabel.value.ifEmpty { "ketqua" }}.png"
    }

    fun share(): Intent? {
        if (!hasResultFile()) return null
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", outFile())
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            "Chia sẻ ảnh",
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun save(dest: Uri) {
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                app.contentResolver.openOutputStream(dest)?.use { o -> outFile().inputStream().use { it.copyTo(o) } }
            }.isSuccess
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(app, if (ok) "Đã lưu" else "Không lưu được", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadBitmap(uri: Uri, maxSide: Int = 2560): Bitmap {
        val cr = app.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var s = 1
        while (max(bounds.outWidth, bounds.outHeight) / s > maxSide) s *= 2
        val o = BitmapFactory.Options().apply { inSampleSize = s }
        val raw = cr.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) } ?: error("Không đọc được ảnh")
        val orient = runCatching {
            cr.openInputStream(uri)!!.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val m = Matrix()
        when (orient) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            else -> return raw
        }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        app.contentResolver.query(uri, null, null, null, null)?.use {
            if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        }
    }.getOrNull()
}
