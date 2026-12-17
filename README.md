# Subtitle AI

Ứng dụng Android tạo **phụ đề tiếng Anh (.srt)** cho video, chạy **hoàn toàn offline** trên điện thoại bằng ONNX Runtime.
Giao diện Material 3 (Jetpack Compose), có xem thử phụ đề trực tiếp trên video.

## Mô hình (int8, tải từ Hugging Face trong app)

| Mô hình | Repo | Loại | Dung lượng (xấp xỉ) |
|---|---|---|---|
| Whisper Tiny.en | `Xenova/whisper-tiny.en` | Whisper (encoder + decoder KV-cache) | ~41 MB |
| Whisper Base.en | `Xenova/whisper-base.en` | Whisper | ~80 MB |
| Whisper Small.en | `Xenova/whisper-small.en` | Whisper | ~250 MB |
| Distil-Whisper Small.en | `onnx-community/distil-small.en` | Whisper | ~130 MB |
| Whisper Base (đa ngữ) | `Xenova/whisper-base` | Whisper, **có tiếng Việt** | ~80 MB |
| Whisper Small (đa ngữ) | `Xenova/whisper-small` | Whisper, **có tiếng Việt** | ~250 MB |
| Wav2Vec2 Base 960h | `Xenova/wav2vec2-base-960h` | CTC, mốc thời gian từng từ | ~96 MB |

Whisper cho câu có dấu câu + timestamp theo đoạn; Wav2Vec2 (CTC) cho mốc thời gian từng từ nhưng không có dấu câu.

## Quy trình

1. `MediaExtractor` + `MediaCodec` giải mã âm thanh → PCM 16 kHz mono ghi ra file tạm (video dài vẫn không tốn RAM).
2. Cắt cửa sổ 30 s (Whisper) hoặc 20 s (CTC), log-mel (Whisper), chạy ONNX Runtime.
3. Gom thành cue, tách câu dài, ngắt dòng, ghi `.srt`.
4. Xem thử: ExoPlayer + lớp phụ đề; bấm dòng để tua.

## Quản lý hiệu năng

- Chạy trong **foreground service** + wake lock, có nút Huỷ trên thông báo.
- Số luồng CPU chỉnh được (mặc định ~ nửa số nhân), `allow_spinning=0` để đỡ hao pin.
- Theo dõi **nhiệt độ** (`PowerManager` thermal status): nóng thì nghỉ giữa các đoạn, rất nóng thì tạm dừng đến khi nguội.
- Chế độ tiết kiệm pin → tự giảm một nửa số luồng.
- Bỏ qua đoạn im lặng (nhanh hơn, tránh Whisper "bịa" chữ), phát hiện lặp token.
- Hiển thị tốc độ (x realtime) và thời gian còn lại.

## Build

Đẩy code lên GitHub → workflow **Build APK** tự chạy, tạo Release kèm `SubtitleAI.apk`.
Build local: `gradle :app:assembleRelease` (Gradle 8.9, JDK 17).

## Chữ ký cố định

`keystore/subtitle.jks` nằm trong repo, cả debug và release đều ký bằng nó ⇒ cài đè giữa các bản build luôn được.
Nếu repo công khai và bạn muốn app thật, hãy tự tạo keystore riêng và thay file + mật khẩu trong `app/build.gradle.kts`.

## Giới hạn đã biết

- Tiếng Việt chỉ có ở 2 mô hình đa ngữ (nên dùng Small). Thời gian theo cửa sổ 30 s của Whisper nên có thể lệch vài trăm ms.
- Mô hình Small chậm trên máy yếu; nên dùng Tiny/Base cho video dài.
