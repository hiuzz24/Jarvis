# Session Wake Word · sherpa-onnx trên Windows

Ngày 12/11/2026. **PARTIAL.** Đã xác minh model với WAV trên Windows x64 và popup với detector giả lập. **MICROPHONE NOT VERIFIED** vì chưa có lượt nói trực tiếp trên máy.

## Thay đổi

Porcupine và cấu hình AccessKey đã được gỡ. Wake word dùng sherpa-onnx 2.0.1 và ONNX Runtime 1.28.2 trên CPU, một thread. Java API và JNI Windows x64 lấy từ release upstream, đối chiếu SHA-256. JDK 21 chạy được cả bài kiểm tra Maven lẫn probe đọc WAV từ JAR đã đóng gói. JAR mới có hai DLL Windows và các file giấy phép. Kiểm tra danh sách thành phần trong JAR xác nhận không có Porcupine, Picovoice, .ppn hoặc ONNX weights. [Release sherpa-onnx 2.0.1](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.1) · [Mã Java KeywordSpotter](https://github.com/k2-fsa/sherpa-onnx/blob/v2.0.1/sherpa-onnx/java-api/src/main/java/com/k2fsa/sherpa/onnx/KeywordSpotter.java)

## Model và giấy phép

- Model `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01`, dùng ba file int8 chính thức cùng `tokens.txt`. Archive SHA-256 `F170013B4716E41B62B9BFD809687C207CEF798EF9BC6534D524E17AF9B6561A`. Đã kiểm tra danh sách file, README với metadata Apache License 2.0, dữ liệu huấn luyện GigaSpeech XL 10.000 giờ và đơn vị BPE. Archive có README, không có LICENSE/NOTICE riêng. Setup giữ README của model và lưu model ngoài JAR. [Archive upstream](https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2) · [Tài liệu model](https://k2-fsa.github.io/sherpa/onnx/kws/pretrained_models/index.html)
- Framework sherpa-onnx dùng Apache-2.0. ONNX Runtime dùng MIT, kèm thông báo phụ thuộc upstream. Metadata model và điều kiện truy cập dữ liệu huấn luyện là hai nguồn riêng. Thảo luận upstream dẫn đến model card khi được hỏi về dùng thương mại. Phiên này xác minh và cài cục bộ, chưa xác nhận quyền phân phối thương mại model. [Framework LICENSE](https://github.com/k2-fsa/sherpa-onnx/blob/v2.0.1/LICENSE) · [ONNX Runtime LICENSE](https://github.com/microsoft/onnxruntime/blob/v1.28.2/LICENSE) · [Trao đổi về quyền model](https://github.com/k2-fsa/sherpa-onnx/issues/3802)
- SentencePiece 0.2.1 dùng chính `bpe.model` trong archive để mã hóa `HEY JARVIS` thành `▁HE Y ▁JA R VI S`. Alias `HEY_JARVIS`, keyword score 1, threshold 0,25, max active paths 4, trailing blanks 1 theo cấu hình upstream. Từ “Jarvis” đứng riêng nằm trong nhóm đối chứng.

## Kiến trúc và vòng đời

Java Sound giữ PCM signed mono 16-bit little-endian. Model nhận 16 kHz, feature dim 80 và float PCM chuẩn hóa. Mỗi lần bật Always Listening, Agent nạp model một lần khi desktop cho phép. Capture và stream được đóng khi khóa màn hình, kích hoạt hoặc trong cooldown. Model được dùng lại khi mở stream mới và được giải phóng khi tắt nghe, lỗi hoặc thoát. Vòng reconnect WebSocket sử dụng cùng tray và detector. Agent xóa bộ đệm ứng dụng sau mỗi frame. Audio chờ được xử lý trong tiến trình và không ghi file, log, database hay gửi qua mạng.

Popup Swing, tín hiệu xác nhận, không tự lấy focus, cooldown 4 giây, Cancel, Mute và System Tray → Exit giữ theo luồng cũ. Microphone đóng trước khi phát tín hiệu xác nhận. Approval Engine vẫn xử lý hành động Windows. Cloud ASR/TTS chưa triển khai.

## Kiểm thử

| Hạng mục | Kết quả |
| --- | --- |
| Baseline trước thay đổi | Maven 37 test qua với PostgreSQL 16.14 tạm và popup Windows. Angular production build qua. |
| Maven clean verify sau thay đổi | 38 test qua, 0 lỗi, 0 bỏ qua. |
| MOCK PASS / WINDOWS POPUP VERIFIED | Popup thật trên Windows dùng detector giả lập. Một popup, không tự lấy focus, capture đóng trước khi popup mở, Mute đóng popup. Fixture vòng đời kiểm tra opt-in, Disable/Exit, khóa desktop, cooldown và lỗi. |
| KWS MODEL VERIFIED | ONNX Runtime thật trên Windows x64. 6/6 WAV dương tính, 0 bỏ sót. 0/6 kích hoạt sai, gồm “Jarvis”, “Hey Travis” và “Hey Siri”. WAV tổng hợp bằng hai giọng Windows ở ba tốc độ. Probe JAR đóng gói nhận đúng một WAV dương tính. |
| Windows Session 01–03 | PASS cho pairing, DPAPI, reconnect, Tool Approval, Deny không mở Notepad, Allow mở cửa sổ thật, Mock Chat và Cloud unavailable. |
| MICROPHONE NOT VERIFIED | Chưa đo trực tiếp 20 lượt, giọng Việt, tiếng ồn nền, loa, mở/đóng thiết bị thật hoặc false positive theo thời gian ngoài đời. Các số từ WAV chỉ áp dụng cho bộ fixture. |

## CPU, RAM và độ trễ

- Model thật với PCM im lặng bơm theo thời gian thực trong khoảng 5 giây. JVM Surefire dùng **2,64% của một lõi** và **142,9 MiB working set**.
- Quyết định nhận diện xuất hiện ở vị trí **1.120–1.440 ms** tính từ đầu WAV dương tính, gồm độ dài phát âm và frame cuối. Chưa đo độ trễ từ lời nói vào microphone tới popup.
- Popup xuất hiện sau **115 ms** từ tín hiệu detector giả lập trong bài kiểm thử Swing.

## Cài đặt và rollback

Chuẩn bị SDK và model bằng `scripts/setup-wake-word.ps1` một lần. JAR đã kiểm thử nằm ở `.local/session-wake-word/sherpa-agent-0.0.1.jar`. Sau khi dừng Agent trong System Tray, chạy `scripts/start-agent.ps1 -InstallJar` với đường dẫn JAR. Bản cũ chưa có tray có thể dừng bằng Ctrl+C trong đúng cửa sổ Agent. Script kiểm tra tiến trình và khóa file, sao lưu trước khi thay JAR, rồi khởi động Agent. Để rollback, dùng lại `-InstallJar` với đường dẫn bản sao lưu. [Hướng dẫn chi tiết](../../README.md#wake-word-trên-windows)

Bài cập nhật trên Windows với Server, Agent và profile thử nghiệm đã xác nhận script từ chối khi Agent cũ đang chạy. Sau khi dừng Agent thử bằng Ctrl+C, script tạo bản sao lưu trùng SHA-256 với JAR cũ, cài đúng JAR mới và kết nối lại với cùng Device ID. Blob DPAPI giống từng byte trước và sau cập nhật. Bản Wake Word Porcupine trước đây nằm trong thư mục rollback `.local/agent-backups`. Agent đang phục vụ phiên chính được giữ nguyên. Quy trình ở trên áp dụng khi dừng phiên đó.

## File thay đổi

- `jarvis-agent/pom.xml`, `scripts/setup-wake-word.ps1`, `scripts/start-agent.ps1`.
- `WakeWordDetector.java`, `SherpaWakeWordDetector.java`, `MicrophoneCapture.java`, `WakeWordController.java`, `WakeWordTray.java` và xóa `PorcupineMicrophone.java`.
- `wake-word/hey-jarvis.txt`, giấy phép sherpa-onnx và ONNX Runtime trong `META-INF/licenses`.
- `SherpaWakeWordDetectorTest.java`, `WakeWordControllerTest.java`, `WakeWordTrayWindowsTest.java`, README và báo cáo này.
