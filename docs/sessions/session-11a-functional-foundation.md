# Session 11A – nền tảng chức năng NEXA

Workspace D:\jarvis. Bản đang vận hành được chụp là SENTIENT 1028/V13. Candidate 1029 yêu cầu V13 và nâng lên V14. Session này giữ production ở release hiện tại.

| Hạng mục | Trạng thái | Bằng chứng | Việc còn thiếu |
|---|---|---|---|
| Maven clean verify | PASS | 109 Server, 17 Agent. 5 opt-in skipped | 3 test cloud thật, 1 wake WAV và 1 Windows tray opt-in không chạy trong suite này |
| Angular production và Tauri release | PASS | native-final.log | Nghiệm thu visual thuộc 11B |
| Migration V13 → V14 | PASS | v14.log trong native-e2e | Nghiệm thu production thuộc lượt triển khai riêng |
| Security và concurrency | PASS trong phạm vi test | Owner/CSRF, consent revision, provider tách biệt, hai request voice đồng thời cho cùng turn, replay sau xóa bị chặn | Nghiệm thu microphone và race xuyên tiến trình |
| Voice | PARTIAL | Agent tích hợp Vosk 0.3.45, decoder thật nạp model + xử lý 1 s PCM im lặng trong 1.387 s ở phép đo này | Thử nhận dạng lời tiếng Việt, độ trễ, false positive trên hardware |
| Wake word | PARTIAL | sherpa-onnx giữ resource NEXA và gọi bridge thay popup Swing trên đường mới | Chưa xác nhận “Hey Nexa” là keyword riêng hoặc 20 lượt thật |
| TTS | PARTIAL | Tái sử dụng WAV playback và cập nhật SPEAKING khi Agent báo đang phát | Chưa nghiệm thu loa/Qwen TTS thật |
| Semantic planner | PARTIAL | GoalPolicyTest và regression với provider giả lập | Chưa xác nhận diễn giải live hay Brave/YouTube/playback thật |
| Approval | PARTIAL | Backend giữ phạm vi/ID và lifecycle hiện có, UI chọn bề mặt Workspace hoặc Ambient | Chưa chứng minh một approval gộp nhiều bước hay nguyên nhân lần xuất hiện Edge lịch sử |
| Release | PASS trong sandbox | release-sandbox.log kiểm hash, tamper, Owner gate, discovery và cài file | DB/process lifecycle mô phỏng trong test cài |

## Root cause

Workspace trước đây gán trạng thái listening trước khi microphone mở và đi qua mode Ambient có thể ẩn Workspace. Wake Agent bật qua tray Swing riêng với native shell. RMS phía WebView chỉ là đo tín hiệu. Session 11A chuyển capture và nhận dạng sang Agent, gửi receipt qua WebSocket đã ghép nối, rồi SSE theo Owner. Native mở Ambient độc lập theo mode voice. Backend chấp nhận final transcript theo session ID có unique key, giữ lịch sử dùng chung và giữ tombstone khi xóa hội thoại.

Cloud Consent cũ là boolean của từng request. V14 lưu ASK / ALWAYS / NEVER theo Owner, provider, policy, scope và revision, kèm audit. Quyền được kiểm lúc enqueue, claim, đáp ứng request và từng lượt Gemini fallback. Thu hồi chặn lượt tiếp theo và kết quả đang về trước lúc dùng để tạo plan. Dữ liệu đã gửi tới provider không thể thu hồi. Qwen NEVER cũng chặn synthesize. TTS vẫn có cấu hình riêng.

Prompt cũ đặt ví dụ mở/phát video cạnh hướng dẫn search-only. Planner V3 yêu cầu structured goal cho ACTION và kiểm consistency, giữ browser, search target và quyền mở/phát qua các vòng. Đây là xác minh hợp đồng do model cung cấp. Nhận diện ý định thực tế vẫn cần test live. Generic browser tool đi qua ManagedBrowser, native launch có lối riêng. Log lịch sử hiện có thiếu trace đủ để quy chính xác lần Edge xuất hiện. Chưa có bằng chứng rằng cả chuỗi search thuần dùng Brave ở mọi bước. Hai popup có thể là Cloud Consent và Windows Approval hoặc hai surface hiển thị cùng approval. Không có trace của lượt lịch sử chứng minh trường hợp nào. Session này ưu tiên một bề mặt approval và giữ Policy / Approval phía backend.

Mã hiện tại thiếu migration V13 dù có trong JAR active. Candidate lấy lại đúng SQL từ JAR và thêm V14. Launcher nhận thêm source path jarvis-shared/src, bản trước sửa giữ tại .local/session-11a-work/launcher-before-shared.ps1. Source đã chỉnh được giữ trong .local/session-11a-work/src. Danh sách file và checksum nằm trong source-manifest.json, release.json và SHA256.txt của candidate.

## ASR và dữ liệu

Vosk model small-vn-0.4 khoảng 32 MB, Apache-2.0 theo [danh mục Vosk chính thức](https://alphacephei.com/vosk/models.html). Chọn vì có API Java nhận PCM và kết quả partial. sherpa-onnx hiện có cho wake, còn Whisper có lựa chọn offline nhưng chưa benchmark model tiếng Việt. Không có số đo so sánh WER, RAM hay latency thực tế giữa ba engine trên máy này.

Audio 16 kHz, mono, PCM S16LE. Wake nghe offline khi bật opt-in. ASR chạy sau activation, có giới hạn 15 s, timeout im lặng và hủy. Không ghi file âm thanh. Model nằm ở .local/session-11a-work/models/vosk-model-small-vn-0.4. Để thử trên checkout riêng, đặt model dưới .local/asr-models/vosk-model-small-vn-0.4 của checkout hoặc truyền -Djarvis.asr.model với đường dẫn tuyệt đối vào Java Agent. Dùng jar riêng, DB riêng, agent state riêng và tài khoản QA.

Stitch MCP không xuất hiện trong tool catalog. Dùng bản export cục bộ docs/design/sentient-reference khi đối chiếu. File zip có đúng tên yêu cầu không tìm thấy trong workspace. Không có đợt redesign mới.

## Rollback

Cài sandbox mô phỏng việc dừng và bật dịch vụ. Trước bất kỳ cập nhật production nào, launcher tạo backup PostgreSQL, JAR, EXE, assets và source theo inventory. Nếu đã nâng V14, bảo toàn dữ liệu trên V14 và diễn tập restore V13 từ dump trong database riêng trước khi lập kế hoạch quay lại. Đừng thay riêng JAR rồi chạy trên schema chưa xác nhận. Giữ update-pending, log và backup khi có lỗi.

Các bằng chứng nằm dưới D:\jarvis\.local\session-11a-work\evidence. Xem checklist nghiệm thu và lệnh test trong handoff 11B.

## WebView2 và candidate cuối

| Hạng mục | Trạng thái | Bằng chứng | Việc còn thiếu |
|---|---|---|---|
| Native Desktop trên Windows | PASS trong phạm vi E2E | Login HTTP 200 bằng Owner đã tạo ở V13, consent Gemini độc lập Qwen, Workspace và Ambient tách cửa sổ. Xem workspace.png, ambient.png và native-e2e.log | Ảnh Ambient ở trạng thái offline do bài thử không ghép Agent. Bài thử mở cửa sổ qua native bridge. Wake word, mic và loa thật chờ nghiệm thu |
| Hiệu năng | PARTIAL | Decoder nạp và xử lý im lặng 1.387 s. Native harness mất 2788 ms tính cả thao tác, screenshot và kiểm tra sau login | Chưa đo cold start riêng, CPU/RAM idle, wake latency hay latency lời nói |
| Production | PASS | PostgreSQL đọc thấy V13, active-release.json vẫn 1028, JAR khớp hash hiện hành | Candidate chưa deploy |
| Rollback | PASS trong QA | Sandbox tạo backup. Restore dump custom V13 sang database riêng giữ nguyên fixture, xem rollback-v13.log | Chưa thực hiện restore trên production |

Gói D:\jarvis\.local\nexa-session-11a-functional-foundation có 53 file source thay đổi. SHA-256 của Server là F30B1412805C5951A83E2C4D6255D3980BF3F7A851D7EA5EC5FC4A00D50A982D, Agent là 9AA7D9DBA425BDB6DC27F286EC865402A2369B5CF56769B0760DE84442A88BF3, Desktop là 74D63E6D26E4AD0B211C73E49423521331209AC8A928BE512C71C3C114A16972 và Angular index là 80BC0D416CC2CDB3644741C27009415DD467480624D9A36C9A58CF91DEDF03F1. Xem release.json, SHA256.txt và evidence trong gói.
