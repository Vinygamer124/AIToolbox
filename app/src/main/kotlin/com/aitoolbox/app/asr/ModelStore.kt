package com.aitoolbox.app.asr

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

class ModelStore(ctx: Context) {
    private val root = File(ctx.filesDir, "models").apply { mkdirs() }

    fun dir(spec: RemoteModel) = File(root, spec.id)

    fun isInstalled(spec: RemoteModel) =
        spec.files.all { it.optional || File(dir(spec), it.local).let { f -> f.exists() && f.length() > 0 } }

    fun delete(spec: RemoteModel) { dir(spec).deleteRecursively() }

    /** Tải có thể nối tiếp (resume) bằng file .part. onProgress: 0..1 */
    fun download(spec: RemoteModel, shouldStop: () -> Boolean, onProgress: (Float) -> Unit) {
        val d = dir(spec).apply { mkdirs() }
        // Trọng số tiến độ: file onnx lớn chiếm gần hết.
        val weights = spec.files.map { if (it.local.endsWith(".onnx") || it.local.endsWith(".onnx_data")) 1.0 else 0.01 }
        val wTotal = weights.sum()
        var done = 0.0
        spec.files.forEachIndexed { i, mf ->
            val target = File(d, mf.local)
            if (target.exists() && target.length() > 0) {
                done += weights[i]; onProgress((done / wTotal).toFloat()); return@forEachIndexed
            }
            val part = File(d, mf.local + ".part")
            var redirects = 0
            var url = spec.url(mf)
            while (true) {
                val existing = if (part.exists()) part.length() else 0L
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 20000; c.readTimeout = 30000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", "AIToolbox-Android")
                if (existing > 0) c.setRequestProperty("Range", "bytes=$existing-")
                val code = c.responseCode
                if (code in 300..399 && redirects++ < 6) {
                    url = URL(URL(url), c.getHeaderField("Location")).toString(); c.disconnect(); continue
                }
                if (code == 416) { part.renameTo(target); c.disconnect(); break }
                if (code == 404 && mf.optional) { c.disconnect(); break }
                if (code != 200 && code != 206) { c.disconnect(); error("HTTP $code khi tải ${mf.remote}") }
                val append = code == 206
                val len = c.contentLengthLong
                val total = if (append && len > 0) len + existing else len
                var got = if (append) existing else 0L
                c.inputStream.use { ins ->
                    FileOutputStream(part, append).use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            if (shouldStop()) { c.disconnect(); error("Đã huỷ tải") }
                            val n = ins.read(buf); if (n < 0) break
                            out.write(buf, 0, n); got += n
                            if (total > 0) onProgress(((done + weights[i] * got / total) / wTotal).toFloat())
                        }
                    }
                }
                c.disconnect()
                if (!part.renameTo(target)) error("Không đổi được tên file tải")
                break
            }
            done += weights[i]; onProgress((done / wTotal).toFloat())
        }
    }
}
