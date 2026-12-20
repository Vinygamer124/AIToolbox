# AI Toolbox

Bộ công cụ AI trên Android: **phụ đề (.srt)**, **tách giọng / nhạc** và **nhận dạng chữ (OCR) ảnh + video**, chạy **hoàn toàn offline** trên điện thoại bằng ONNX Runtime.
Giao diện Material 3 (Jetpack Compose), có xem thử phụ đề trực tiếp trên video.

## Tab "Mô hình"

Mô hình chia theo **danh mục → danh mục con**: Giọng nói → phụ đề (Whisper EN / CTC / đa ngữ), Tách âm thanh (giọng / nhạc nền / karaoke), Nhận dạng chữ (tìm vùng chữ / đọc chữ / emoji), Ảnh (phóng to / xoá nền / độ sâu).

## Ảnh — tab "Ảnh"

Chọn ảnh → chọn tác vụ → chọn mô hình đã tải → **Xử lý** → xem Kết quả / Ảnh gốc → lưu PNG hoặc chia sẻ. Chạy offline bằng ONNX Runtime.

- **Phóng to** (x2 / x4): xử lý theo từng ô (có phần chồng 16 px) nên ảnh lớn không hết RAM. Đầu vào đệm cho chia hết 32.
- **Xoá nền**: RMBG 1.4 (vuông 1024) và MODNet (giữ tỉ lệ, cạnh dài 512); xuất PNG có kênh alpha.
- **Độ sâu**: Depth Anything V2 Small, tô màu (gần = sáng).
- "Cạnh dài đầu vào tối đa" (tab Ảnh) thu nhỏ ảnh lớn trước khi xử lý.

| Mô hình | Repo / file | Dung lượng |
|---|---|---|
| Real-ESRGAN General x4 (nhẹ) | `baker76/upscale-models` / `RealESR_General_x4.onnx` | ~5 MB |
| Real-ESRGAN Anime 6B x4, APISR RRDB x2, AnimeSharp V2 MoSR Soft/Sharp x2 | cùng repo | ~18–19 MB |
| AnimeSharp V2 RealPLKSR Soft/Sharp x2 | cùng repo | ~31 MB |
| Real-ESRGAN x4plus / x2, BSRGAN x2, UltraSharp x4, UltraMix Smooth x4 | cùng repo | ~70 MB |
| Swin2SR RealWorld x4, SwinIR BSRGAN x4 | cùng repo | ~55–72 MB |
| RMBG 1.4 int8 (giấy phép phi thương mại) | `briaai/RMBG-1.4` / `onnx/model_quantized.onnx` | ~45 MB |
| MODNet int8 | `Xenova/modnet` / `onnx/model_quantized.onnx` | ~7 MB |
| Depth Anything V2 Small int8 | `onnx-community/depth-anything-v2-small` / `onnx/model_quantized.onnx` | ~28 MB |
| AdaptivePhotoNet 6M (chỉnh màu) | `Phitran21/AdaptivePhotoNet-6M-ONNX` | ~7 MB |

Các mô hình phóng to đều nhận `[1,3,H,W]` float32 RGB 0..1, H/W động. Giấy phép khác nhau theo từng mô hình (một số GPL / phi thương mại): xem trang repo trước khi dùng thương mại.
**Chỉnh màu**: AdaptivePhotoNet nhận ảnh 224×224 + `style_id` (0 Tự nhiên, 1 Rực rỡ, 2 Điện ảnh, 3 Chân dung, 4 Phim, 5 Trầm tối) và xuất vector 21 tham số. App áp vector này lên ảnh gốc (`ImageEngine.applyRecipe`) theo thứ tự tự chọn: phơi sáng → nhiệt độ/ám màu → vùng tối/sáng → tương phản → đường cong 5 điểm → ám màu vùng tối/sáng → bão hoà/rực màu → fade → vignette. Tác giả chưa công bố công thức chính xác nên đây là bản xấp xỉ; chỉnh hệ số trong `applyRecipe` nếu muốn khớp hơn.
Thêm mô hình phóng to khác: thêm một dòng `up(...)` vào `ImageCatalog` (`image/ImageModels.kt`).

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


## Cập nhật: phụ đề tiếng Việt và lọc ồn video

- **PhoWhisper** (VinAI, repo `huuquyet/PhoWhisper-tiny|base|small`): Whisper tinh chỉnh cho tiếng Việt, cùng bố cục ONNX (`onnx/encoder_model_quantized.onnx`, `onnx/decoder_model_merged_quantized.onnx`, `vocab.json`), vocab 51865 và 80 mel nên chạy bằng engine Whisper đa ngữ sẵn có. Thêm cả `Xenova/whisper-tiny` (đa ngữ).
- **Lọc ồn cho video** (tab "Tách âm"): bật công tắc "Lọc ồn cho video" → app tách GIỌNG bằng MDX-Net, rồi `sep/AudioMux.kt` mã hoá AAC-LC 192 kbps và ghép vào video gốc thành `*_loc_on.mp4` (hình giữ nguyên, không mã hoá lại). Nên dùng mô hình tách giọng (Voc FT) và bật "Giảm nhiễu".
- Thêm model ảnh: AnimeSharp V2 ESRGAN Soft x2, AnimeSharp V3 x2, Swin2SR Classical x2/x4, Real-ESRGAN x4 (ai-forever).
- **CTC lớn hơn**: `Wav2Vec2 Large LV60 self` (int8, ~318 MB) từ repo `shinjibass/singscope-align` (`en/model_int8.onnx` + `en/vocab.json`), lượng tử hoá từ `facebook/wav2vec2-large-960h-lv60-self`. Chưa kiểm tra tên tensor, engine lấy đầu vào đầu tiên nên không phụ thuộc tên.

## Cập nhật: tách âm, độ sâu, đổi style

- **Đổi style** (tab Ảnh): Fast Neural Style của ONNX Model Zoo (`onnxmodelzoo/{mosaic,candy,rain-princess,udnie,pointilism}-9`, ~7 MB mỗi cái, RGB 0..255, kích thước ảnh tuỳ ý) và AnimeGAN v2 (`akhaliq/AnimeGANv2-ONNX`, `vumichien/AnimeGANv2_Shinkai`, thang −1..1). `ImageEngine.restyle` tự nhận NCHW/NHWC và kích thước cố định nếu có.
- **Độ sâu**: thêm Depth Anything V2 Base (102 MB) và Large (347 MB), int8.
- **Tách âm** (repo `debugzxcv/uvr`): Kim Vocal 1/2, Kim Inst, Inst HQ 1/2, Karaoke (nhẹ), Reverb HQ (khử vang). Tên file đã kiểm tra nhưng `n_fft`, `compensate` lấy theo mặc định UVR nên đều đặt `verified = false`; `dim_f` được engine đối chiếu với file ONNX khi nạp.


## Giọng đọc (TTS) — tab "Giọng đọc"

Hai loại, chọn ở đầu tab; mô hình tải ở tab Mô hình → "Giọng đọc (Text To Speech)". Chạy trong foreground service, có nút Huỷ.

**1. Giọng có sẵn** (chọn gói ngôn ngữ / giọng, tải gói nào dùng gói đó):

| Bậc | Mô hình | Repo | Dung lượng | Ghi chú |
|---|---|---|---|---|
| Nhẹ | MMS-TTS int8 (VITS, theo ký tự) | `Xenova/mms-tts-<mã>` | ~40 MB/ngôn ngữ | vie, eng, fra, deu, spa, por, rus, kor, ind, tha, tur, hin, ara; một giọng mỗi ngôn ngữ; CC-BY-NC |
| Vừa | MMS-TTS fp32 | cùng repo | ~145 MB | vie, eng |
| Nhẹ | Pocket TTS English Tiny / Small / Medium | `btxev3/pocket-tts-onnx` | 30–55 MB | tiếng Anh, 10 giọng, nhanh hơn thời gian thực; CC-BY-4.0 |
| Vừa | Pocket TTS English Standard + 14 gói ngôn ngữ (Pháp, Đức, Tây Ban Nha, Ý, Bồ, Hà Lan, Nhật, Hàn, Indonesia, Hindi, Thổ, Ba Lan, Séc, Hy Lạp) | cùng repo | ~150 MB/gói | chưa có tiếng Việt |
| Nặng | Chatterbox Turbo q4 | `ResembleAI/chatterbox-turbo-ONNX` | ~800 MB | tiếng Anh, thẻ [laugh] [chuckle]…, giọng mặc định; MIT |
| Nặng | Kokoro 82M int8 | `onnx-community/Kokoro-82M-v1.0-ONNX` | ~100 MB | tiếng Anh, 12 giọng Mỹ / Anh; Apache-2.0 |
| Rất nặng | Kokoro 82M fp32 | cùng repo | ~335 MB | như trên, chất lượng cao nhất |

- MMS không cần bộ phiên âm (token là ký tự); số được đọc thành chữ cho tiếng Việt / Anh (`TextNorm`).
- Kokoro cần phiên âm IPA: `EnglishG2p` tra CMUdict (tải từ GitHub) rồi đổi ARPAbet → IPA kiểu misaki; từ lạ dùng luật dự phòng thô nên có thể đọc chưa chuẩn. Kokoro tiếng Việt chưa hỗ trợ (cần espeak-ng).
- **Thêm gói ngôn ngữ**: nếu repo Xenova thiếu ngôn ngữ nào (nhất là tiếng Việt, chưa kiểm chứng), dùng nút "Thêm gói ngôn ngữ từ repo của bạn" với repo Hugging Face có ONNX VITS (`input_ids` + `attention_mask` → `waveform`) và `vocab.json`.

**2. Nhân bản giọng** (chọn file âm thanh / video mẫu 5–20 giây):

- **Mô phỏng nhẹ** (không tải thêm): lấy giọng của mô hình có sẵn rồi `VoiceMimic` dịch cao độ trung vị và áp đường bao phổ dài hạn của giọng mẫu. Chỉ gần âm sắc và cao độ, KHÔNG phải nhân bản thật; mọi ngôn ngữ.
- **Chatterbox q4** (rất nặng, ~1,7 GB ước lượng, RAM ≥ 8 GB, chỉ tiếng Anh): `onnx-community/chatterbox-ONNX` gồm speech_encoder, embed_tokens, language_model (KV-cache), conditional_decoder. Giải mã ở giai đoạn riêng để giảm RAM đỉnh. Chỉ nhân bản giọng của chính bạn hoặc người đã đồng ý.

**Chưa kiểm chứng** (code viết khi không có máy build / mạng): tên file và tensor của Chatterbox, vị trí position_ids / token [START] của tokenizer, sự tồn tại repo MMS từng ngôn ngữ, vocab Kokoro trong `tokenizer.json`. Lỗi 404 khi tải = sửa tên file trong `tts/TtsModels.kt`.


### Cập nhật 2.1.1
- **ONNX Runtime nâng 1.19.2 → 1.23.0**: sửa lỗi `GroupQueryAttention ... input size 11 not in range [7,9]` khi nạp `language_model_q4.onnx` của Chatterbox.
- Màn "Xem thử phụ đề": bọc trong `Surface` nên màu chữ / nền theo giao diện Material của máy (trước đây chữ đen trên nền tối).
- Thêm **Chatterbox Turbo q4** (giọng có sẵn, cũng nhân bản được) và **Pocket TTS** (Kyutai) nhiều kích thước và ngôn ngữ. Pocket đọc `bundle.json` để tự dựng danh sách trạng thái KV / Mimi; nhân bản qua `mimi_encoder`.
- Mọi engine mới chưa chạy thử trên máy thật (không có thiết bị khi viết): tên tensor Pocket lấy từ session, thứ tự byte của file giọng `.bin` tự dò.
