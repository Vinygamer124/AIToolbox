package com.aitoolbox.app.ocr

import ai.onnxruntime.OrtSession

internal object OrtUtil {
    fun options(threads: Int): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(threads)
        setInterOpNumThreads(1)
        addConfigEntry("session.intra_op.allow_spinning", "0")
    }
}
