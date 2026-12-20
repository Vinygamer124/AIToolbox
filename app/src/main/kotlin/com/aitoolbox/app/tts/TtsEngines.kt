package com.aitoolbox.app.tts

import java.io.File

object TtsEngines {
    fun create(spec: TtsModelSpec, dir: File, threads: Int, ref24k: FloatArray? = null): TtsEngine = when (spec.engine) {
        TtsEngineKind.MMS -> VitsEngine(dir, spec, threads)
        TtsEngineKind.KOKORO -> KokoroEngine(dir, spec, threads)
        TtsEngineKind.CHATTERBOX -> ChatterboxEngine(dir, threads, ref24k ?: error("Cần âm thanh giọng mẫu"), spec.variant == "turbo")
        TtsEngineKind.POCKET -> PocketEngine(dir, spec, threads, ref24k)
    }
}
