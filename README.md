# AI Toolbox

Bộ công cụ AI trên Android: **phụ đề (.srt)**, **tách giọng / nhạc** và **nhận dạng chữ (OCR) ảnh + video**, chạy **hoàn toàn offline** trên điện thoại bằng ONNX Runtime.
Giao diện Material 3 (Jetpack Compose), có xem thử phụ đề trực tiếp trên video.

## Tab "Mô hình"

Mô hình chia theo **danh mục → danh mục con**: Giọng nói → phụ đề (Whisper EN / CTC / đa ngữ), Tách âm thanh (giọng / nhạc nền / karaoke), Nhận dạng chữ (tìm vùng chữ / đọc chữ / emoji), Ảnh (chỉnh ảnh).

### Mô hình ảnh

| Mô hình | Repo | File | Dung lượng |
|---|---|---|---|
| AdaptivePhotoNet 6M (int8 QDQ) | `Phitran21/AdaptivePhotoNet-6M-ONNX` | `adaptive_photo_mobile_int8_qdq.onnx` | ~7 MB |

Hiện app tải / xoá được mô hình; chưa có màn hình chạy chỉnh ảnh.

### Mô hình phụ đề (int8, tải từ Hugging Face trong app)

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

## Nhận chữ (OCR) — tab "Nhận chữ"

Quy trình kiểu Google Lens, chạy offline bằng ONNX Runtime: **tìm vùng chữ (DB) → đọc từng dòng (CTC) → chia từ để bôi chọn**.
Không đổ cả đoạn chữ ra một ô: mỗi dòng/từ có khung riêng trên ảnh.

| Vai trò | Mô hình | Repo | Dung lượng |
|---|---|---|---|
| Tìm vùng chữ | PP-OCRv6 Tiny / **Small** / Medium det | `PaddlePaddle/PP-OCRv6_tiny_det_onnx`, `42ailab/PaddleOCR-ONNX` | 2 / 10 / 60 MB |
| Đọc chữ (50 ngôn ngữ, có tiếng Việt) | PP-OCRv6 **Small** / Medium rec + `ppocrv6_dict.txt` | `42ailab/PaddleOCR-ONNX` | 21 / 73 MB |
| Emoji (tuỳ chọn) | MobileCLIP S0 (bộ mã hoá ảnh) | `Xenova/mobileclip_s0` | 46 MB |

**Ảnh**: chọn ảnh → thấy khung vùng chữ; chạm một từ để chọn, đặt ngón tay lên chữ rồi kéo để bôi cả đoạn ngay (theo thứ tự đọc, như Google Lens); Sao chép / Chia sẻ phần đã chọn hoặc toàn bộ.
**Video / phụ đề cứng**: chọn video → kéo khoanh vùng chứa phụ đề (có nút "Thử đọc khung này") → quét theo chu kỳ 0,25–1 s, bỏ qua khung giống nhau, gộp thành cue `.srt` (xem thử trên video, lưu, chia sẻ, sao chép chữ).

**Emoji**: PP-OCRv6 *phát hiện* được vùng có emoji nhưng bộ đọc không xuất emoji. App tách khối nhiều màu gần vuông trong dòng chữ, mã hoá bằng MobileCLIP và so với từng emoji do **font emoji của máy** vẽ ra (chỉ mục ~1.500 emoji lập 1 lần ở lần quét đầu, lưu cạnh mô hình). Chưa hỗ trợ emoji ghép (cờ, màu da, ZWJ). Emoji khác phong cách font máy có thể nhận kém — chỉnh "Độ chặt khi nhận emoji" ở tab Hiệu năng.
Giấy phép MobileCLIP là giấy phép nghiên cứu của Apple; PP-OCR là Apache-2.0.

Giới hạn: khung chữ là hình chữ nhật (chưa xoay/cong), chữ dọc chưa hỗ trợ; ảnh lớn bị thu về cạnh dài 960 px khi tìm chữ (chỉnh ở tab Hiệu năng).

## Phụ đề — quy trình

1. `MediaExtractor` + `MediaCodec` giải mã âm thanh → PCM 16 kHz mono ghi ra file tạm (video dài vẫn không tốn RAM).
2. Cắt cửa sổ 30 s (Whisper) hoặc 20 s (CTC), log-mel (Whisper), chạy ONNX Runtime.
3. Gom thành cue, tách câu dài, ngắt dòng, ghi `.srt`.
4. Xem thử: ExoPlayer + lớp phụ đề; bấm dòng để tua.

## Tách giọng / nhạc (tab "Tách âm")

Chọn file nhạc hoặc video → chọn mô hình → chọn lấy **Giọng**, **Nhạc** hay **Cả hai** → xuất `.wav` stereo 44,1 kHz (nghe thử, lưu, chia sẻ).
Nút **"Tạo phụ đề từ giọng này"** chuyển thẳng giọng đã tách sang tab Phụ đề (ít nhạc nền ⇒ nhận dạng đúng hơn).

| Mô hình | Repo | Stem chính | Dung lượng | n_fft / dim_f |
|---|---|---|---|---|
| UVR-MDX-NET Voc FT | `masszhou/mdxnet` | Giọng | ~67 MB | 7680 / 3072 |
| UVR-MDX-NET Inst HQ 3 | `masszhou/mdxnet` | Nhạc | ~67 MB | 6144 / 3072 |
| UVR-MDX-NET Karaoke 2 | `masszhou/mdxnet` | Nhạc + giọng bè (bỏ giọng chính) | ~53 MB | 5120 / 2048 |
| UVR-MDX-NET 1 (nhẹ) | `Brizm/audio-models` | Giọng | ~30 MB | 6144 / 2048 (*) |

(*) Bản nhẹ dùng thông số mặc định của MDX-Net gốc, chưa đối chiếu với `model_data.json` — nếu kết quả lạ thì dùng bản khác.
Thông số ba bản đầu lấy từ `model_data.json` nằm cạnh mô hình trong repo `masszhou/mdxnet`.

Quy trình (giống UVR): giải mã → PCM stereo 44,1 kHz ra file tạm → cắt khối `1024·(256−1)` mẫu → STFT (Hann, hop 1024, đệm reflect) →
ONNX nhận `[1,4,dim_f,256]` → iSTFT → bỏ `n_fft/2` mẫu mỗi đầu khối → ghi WAV theo luồng (bài dài vẫn không tốn RAM).
Mỗi mô hình chỉ tạo trực tiếp MỘT stem; stem còn lại suy ra bằng phép trừ trong miền sóng, từng mẫu:
`Nhạc = Gốc − Giọng` (mô hình ra giọng) hoặc `Giọng = Gốc − Nhạc` (mô hình ra nhạc), với stem chính đã nhân hệ số `compensate`.
Vì vậy chọn "Giọng", "Nhạc" hay "Cả hai" đều dùng được với mọi mô hình, và Giọng + Nhạc luôn cộng lại đúng bản gốc. "Giảm nhiễu" chạy mô hình hai lần (±phổ) và lấy trung bình.
STFT dùng FFT hỗn hợp radix 2/3/4/5 tự viết (n_fft của MDX-Net không phải luỹ thừa của 2), chạy song song trên nhiều luồng.

Thêm mô hình MDX-Net khác: thêm một dòng vào `SepCatalog` (`sep/SepModels.kt`) với `n_fft`, `dim_f`, `compensate`, stem chính — lấy từ `model_data.json` của UVR.

## Quản lý hiệu năng

- Chạy trong **foreground service** + wake lock, có nút Huỷ trên thông báo.
- Số luồng CPU chỉnh được (mặc định ~ nửa số nhân), `allow_spinning=0` để đỡ hao pin.
- Theo dõi **nhiệt độ** (`PowerManager` thermal status): nóng thì nghỉ giữa các đoạn, rất nóng thì tạm dừng đến khi nguội.
- Chế độ tiết kiệm pin → tự giảm một nửa số luồng.
- Bỏ qua đoạn im lặng (nhanh hơn, tránh Whisper "bịa" chữ), phát hiện lặp token.
- Hiển thị tốc độ (x realtime) và thời gian còn lại.

## Build

Đẩy code lên GitHub → workflow **Build APK** tự chạy, tạo Release kèm `AIToolbox.apk`.
Build local: `gradle :app:assembleRelease` (Gradle 8.9, JDK 17).

## Chữ ký cố định

`keystore/aitoolbox.jks` nằm trong repo, cả debug và release đều ký bằng nó ⇒ cài đè giữa các bản build luôn được.
Nếu repo công khai và bạn muốn app thật, hãy tự tạo keystore riêng và thay file + mật khẩu trong `app/build.gradle.kts`.

## Giới hạn đã biết

- Tiếng Việt chỉ có ở 2 mô hình đa ngữ (nên dùng Small). Thời gian theo cửa sổ 30 s của Whisper nên có thể lệch vài trăm ms.
- Mô hình Small chậm trên máy yếu; nên dùng Tiny/Base cho video dài.
- Mô hình tách âm 67 MB nặng và tốn RAM (ước tính vài GB lúc chạy, tuỳ máy); máy yếu nên dùng bản Karaoke 2 hoặc bản nhẹ. Hai tác vụ nặng (phụ đề / tách âm) không chạy cùng lúc.
- Đầu ra tách âm là WAV 44,1 kHz 16-bit (khoảng 10 MB/phút mỗi stem); chưa có xuất AAC/MP3.
