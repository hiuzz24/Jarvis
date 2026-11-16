# Session 06 · Tự động thực hiện và phản hồi giọng nói

Ngày 13/11/2026. Kiểm thử với Windows Agent thật, Microsoft Edge và PostgreSQL riêng.

## Tự động thực hiện

Phiên chính dùng đúng JAR của Dynamic Application Discovery. Bản đó đã có Trusted Scope cho ứng dụng đủ điều kiện và URL cụ thể. Ngoài phạm vi hoặc chưa cấp quyền thì luồng phê duyệt vẫn hoạt động theo chính sách từng thiết bị. Bản trước luôn yêu cầu đánh dấu đồng ý trong Qwen mode, kể cả với lệnh xử lý cục bộ, và form Chat chưa gửi bằng Enter.

Chat gửi một lượt bằng Enter. Router nhận diện ý định trên Server và kiểm tra Tool Registry trước khi đưa yêu cầu tới Policy Engine. Lệnh cục bộ xử lý được trong Qwen mode khi không có đồng ý gửi Cloud. Lượt hội thoại cần Qwen tiếp tục kiểm tra đồng ý trước khi gửi, kể cả khi router phải chuyển sang nhánh Cloud. Những lượt cục bộ chưa đồng ý không được đưa vào ngữ cảnh Qwen sau này.

Owner có thể cấp phạm vi cho đọc CPU/RAM, dung lượng ổ đĩa, pin và âm lượng. Đặt âm lượng chỉ tự thực hiện nếu mức tuyệt đối nằm trong khoảng đã cấp. Tăng giảm tương đối, mute, thao tác tệp và cấp thư mục vẫn cần luồng quyền hiện có. Ứng dụng và website giữ phạm vi fingerprint và URL. Thiết bị, capability, schema, quyền và mã lần cấp được kiểm tra lại trước dispatch. Chat và lịch sử lấy kết quả từ Windows Agent. Gửi lặp cùng request ID không tạo yêu cầu mới.

## TTS và phát âm thanh

Server gọi API SpeechSynthesizer của workspace Singapore qua HTTPS và đọc các frame SSE của `qwen-audio-3.1-tts-flash`. Danh sách giọng gồm Long An Huan và Long An Lingxin (nữ), Xu Nanchuan (nam). Tài liệu Alibaba liệt kê ba ID hỗ trợ tiếng Việt tại Singapore. [API Qwen Audio TTS](https://www.alibabacloud.com/help/en/model-studio/qwen-audio-tts-http-api) · [Danh sách giọng](https://www.alibabacloud.com/help/en/model-studio/qwen-audio-tts-voice-list)

Server ghép WAV 24 kHz mono PCM 16 bit trong bộ nhớ, kiểm tra frame kết thúc và sửa trường độ dài tạm trong header WAV của stream. Agent nhận frame trên WebSocket đã ghép nối, mỗi chunk tối đa 1.800 byte trước Base64 và mỗi message dưới 4.096 byte. Agent kiểm tra thứ tự, tổng kích thước và SHA-256 trước khi mở Java Sound `SourceDataLine` của Windows. Giới hạn âm thanh 4 MB. Chỉ có một lượt phát trên mỗi Agent, với timeout và lệnh dừng. Trạng thái phát được gửi về qua socket rồi cập nhật UI trên SSE sẵn có.

Voice mặc định OFF. Khi bật, Server dùng một job cho mỗi giai đoạn của lượt Chat. Trạng thái công cụ quyết định lời xác nhận. Bộ lọc chặn key đã cấu hình và mẫu thông tin nhạy cảm thường gặp, đồng thời loại code block và giảm độ dài trước khi tổng hợp. Với tệp và trình duyệt, Voice dùng câu xác nhận tổng quát thay vì đọc dữ liệu thô. Bộ lọc dựa trên mẫu nên không thể nhận diện mọi dạng dữ liệu riêng tư trong câu hội thoại.

Server giới hạn 600 ký tự, 6 lượt gọi mỗi phút và 60 lượt mỗi ngày. Lỗi Cloud được ghi riêng và không tự retry. Audio gần nhất của thiết bị được giữ tối đa 5 phút trong bộ nhớ để phát lại. Việc phát lại audio còn cache không tạo lượt tổng hợp mới. Lượt đang chờ được hủy khi Server khởi động lại. Stream từ Cloud được kiểm tra và ghép hoàn chỉnh trước khi phát trên Agent.

## Kết quả nghiệm thu

| Hạng mục | Kết quả |
| --- | --- |
| Chat một lần trên Windows | **PASS.** Hai lần nhấn Enter liên tiếp tạo một lượt Chat. Edge tự mở với PID 38556, History SUCCEEDED và không có Approval. Sau thu hồi, lệnh trở về PENDING_APPROVAL. Deny không tạo execution. Agent ngoại tuyến báo AGENT_OFFLINE và kết nối lại bằng DPAPI. |
| Phạm vi công cụ | **PASS.** 40% tự thực hiện trong khoảng 20–60%, Core Audio đọc lại 40%. 80% cần Approval. RAM, ổ C và âm lượng được đọc từ Agent. Mức gốc 10% được khôi phục. |
| YouTube, định tuyến và Approval | **PASS.** URL đã cấp trả HTTP 200 từ Edge, đường dẫn ngoài phạm vi cần duyệt. Phủ định, câu hỏi mở website và lệnh mơ hồ không thực thi. |
| Dynamic Application Discovery | **PASS.** 209 mục trong bộ thử, Edge tự mở, Calculator đóng gói cần Allow, thu hồi và executable đổi fingerprint được kiểm tra. |
| Qwen Chat thật | **PASS.** qwen-plus-character trả HTTP 200, 726 ms, 113 input và 28 output token trong lượt cuối. Kết quả Chat được đọc qua Agent. |
| Qwen TTS thật | **PASS** cho API, giải mã và truyền đến Agent. Bốn lượt cuối dùng 74 input token, 262 output token và 298 ký tự. Agent mở, ghi và drain Windows SourceDataLine thành công với Long An Huan và Xu Nanchuan. Long An Lingxin có trong tài liệu, chưa thử trực tiếp. |
| Điều khiển phát | **PASS.** Phản hồi công cụ phát xong khi Edge thu nhỏ. Phát lại từ cache không tăng usage. Dừng chuyển sang STOPPED. Voice OFF, reload và reconnect không phát thêm. |
| Lỗi TTS và nội dung nhạy cảm | **PASS** ở bài kiểm thử Java cho lỗi xác thực không tự retry, lọc secret, frame hỏng và thông báo thất bại không thành lời xác nhận thành công. Chưa thử ngắt mạng vật lý trong lúc loa đang phát. |
| Loa và chất lượng giọng | **NOT VERIFIED.** Agent xác nhận ghi và drain thiết bị Windows. Chưa có xác nhận trực tiếp từ người nghe về âm lượng và phát âm qua loa. |
| Maven và Angular | **PASS.** Maven clean verify có 44 bài Server và 14 bài Agent qua, 2 bài Wake Word tùy chọn bỏ qua. Angular production tạo `main-U2Y47WPZ.js`. |
| Regression Windows | **PASS.** Bộ E2E Session 01, 02, 03, 05, Trusted Website và Dynamic Applications. Session 05 không tìm thấy Chrome ở vị trí cài đặt hỗ trợ. |
| Permissions và SSE | **PASS.** Idle 30 giây có 7 heartbeat, 0 GET permissions, 0 layout shift. 10 lượt đổi trang dùng một SSE và cân bằng số lần mount/unmount. |

Tổng trong quá trình chẩn đoán và nghiệm thu có 6 lượt TTS thật và 2 lượt Qwen Chat thật. Hai lượt TTS ngoài lần nghiệm thu cuối gồm một lượt phát lỗi do header và một mẫu ngắn để kiểm tra định dạng WAV. Tổng TTS do provider báo là 100 input token và 340 output token. Hai lượt Chat dùng tổng 226 input và 59 output token.

## Tệp thay đổi

- Server gồm `AdvancedIntents`, `AiTurns`, `ChatStore`, `ChatChanges`, `AgentConnections`, `DeviceEvents`, `SecurityConfig`, gói `speech`, `AutomaticScope`, `ToolPermissions`, `ToolPolicy`, `ToolRequests` và `ToolsController`.
- Shared và Agent gồm `SpeechProtocol`, `AgentProtocol`, `ToolCatalog`, `AgentConnection` và `SpeechPlayback`.
- Angular gồm route và menu Cài đặt, `settings.ts`, `voice-controls.ts`, `speech-service.ts`, Chat, DeviceFeed, model và dịch vụ quyền cùng danh sách ứng dụng.
- Flyway `V8__automatic_scopes_and_voice_output.sql` thêm phạm vi tự động, cấu hình Voice và job/usage. V1–V7 được giữ nguyên byte.
- Hai launcher Server/Agent xử lý nguồn biến Windows User và lọc secret khỏi tiến trình Agent. Các bài test gồm Java cho policy, Cloud, WAV và giao thức, cùng `tests/e2e/session-06.cjs` và các chỉnh sửa harness.

## Cập nhật

Hai JAR đã kiểm thử nằm trong `.local/session-06`. Dừng Server bằng Ctrl+C và dừng Agent bằng **System Tray → Exit**. Từ thư mục `D:\jarvis`, sao lưu JAR Server hiện có và cài Server mới.

```powershell
Copy-Item -LiteralPath .\jarvis-server\target\jarvis-server-0.0.1.jar -Destination .\.local\session-06\server-before-session-06.jar
Copy-Item -LiteralPath .\.local\session-06\jarvis-server-0.0.1.jar -Destination .\jarvis-server\target\jarvis-server-0.0.1.jar -Force
.\scripts\start-server.ps1 -Cloud
```

Sau khi Server báo UP trên cổng 8081, mở PowerShell khác từ thư mục dự án và chạy.

```powershell
.\scripts\start-agent.ps1 -InstallJar .\.local\session-06\jarvis-agent-0.0.1.jar
```

Tải lại Edge tại `http://127.0.0.1:4200`. Mở **Cài đặt**, chọn Agent, cấp phạm vi cần thiết và bật Voice nếu muốn. TTS dùng `QWEN_TTS_BASE_URL` và `QWEN_TTS_API_KEY` hoặc `QWEN_API_KEY` từ Server. Cổng, database và credentials DPAPI hiện tại được sử dụng lại. Flyway V8 chạy khi Server mới khởi động.
