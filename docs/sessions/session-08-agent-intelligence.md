# Session 08 · Agent Intelligence

Ngày 13/11/2026. **PARTIAL.** Đã xác minh điều hướng YouTube bằng Brave, tìm video thật, tác vụ IntelliJ → RAM, Approval và khôi phục sau restart. YouTube trả `PLAYBACK_BLOCKED` trong lượt phát trên Windows, nên chưa nghiệm thu phát, Pause hoặc Resume trên video thật.

## Baseline và nguyên nhân

- Server và Agent 0.0.1 đang chạy từ hai JAR mặc định. SHA-256 khớp hai gói Session 06. Backend cổng 8081 và proxy Angular cổng 4200 trả UP. Có một Server, một Agent và một tiến trình Web phù hợp đường dẫn dự án.
- Frontend hiện hành là Angular Agora Focus Mode. Không tìm thấy ứng dụng Tauri trong source. Java Agent là thành phần Windows có thật. Session 08 không đổi tệp Angular.
- Workspace không có Git. Snapshot nguồn trước sửa được giữ riêng, không chứa file `.env`, database hoặc credentials. Baseline Maven và Angular PASS sau khi dùng script Wake Word hiện có để khôi phục hai dependency Sherpa có checksum cố định.
- `AdvancedIntents.applicationQuery` nhận mọi cụm phù hợp sau động từ mở. Với browser qualifier hoặc nhiều hành động, nhánh URL không khớp, `AiTurns` gọi Application Catalog bằng cả cụm. Router mới phân tích quan hệ browser–URL và các mệnh đề hành động trước nhánh đó. Parser giữ cụm tìm kiếm như “Java và Kotlin”, nhận một số biến thể không dấu, và không dispatch các mẫu câu phủ định hoặc giải thích đã kiểm tra.

## Browser và YouTube

- `browser_open_in` yêu cầu URL HTTPS, họ browser, application ID và fingerprint. Policy đối chiếu catalog. Agent kiểm tra chữ ký từ discovery, họ executable và fingerprint lần nữa, rồi khởi chạy Playwright bằng đường dẫn đã xác minh. Quyền của URL mặc định không áp dụng cho công cụ này. Brave, Edge và Chrome dùng Chromium managed. Firefox báo không khả dụng với cài đặt cá nhân vì Playwright cần bản Firefox tương thích riêng.
- Browser chỉ định sử dụng context tạm và đúng executable, với proxy công khai, Chromium sandbox, chặn download, popup và service worker. Không có DOM trên profile cá nhân. Phiên YouTube bật JavaScript riêng, giới hạn YouTube và các host tài nguyên cần thiết, chặn WebSocket, và tiếp tục dùng proxy kiểm tra địa chỉ đích.
- `youtube_find` đọc video ID từ kết quả DOM YouTube. Yêu cầu “video bất kỳ” dùng truy vấn giáo dục cố định để có kết quả trong phiên không đăng nhập. `youtube_media` chỉ mở URL đã được Agent chọn cho tab tương ứng. Xác minh Play/Resume đòi media sẵn sàng, không pause/ended, không ở trạng thái quảng cáo và thời gian tăng ít nhất 250 ms. Pause và mute kiểm tra trạng thái media riêng. Với lỗi, Chat chỉ báo những bước đã được xác minh.
- Chưa lưu browser mặc định riêng cho Owner. Browser không chỉ định tiếp tục dùng lựa chọn Edge/Chrome hiện có. Phiên managed chỉ giữ trên Agent đang kết nối. Sau khi đổi browser hoặc restart Agent, tab cũ có thể trả `TAB_NOT_FOUND`.

## Planner, thực thi và giọng nói

- Chat POST hiện có khởi động task. `GET /api/v1/ai/tasks/{id}` trả kế hoạch, dependency, mã tool request và kết quả theo Owner. Endpoint cancel của Chat cũng hủy task. Approval vẫn dùng endpoint hiện có. SSE thêm snapshot `task.status` trên cùng kết nối, với task ID và step ID. Chat tiếp tục nhận revision cũ và hiển thị bước hiện hành.
- Flyway V9 thêm ba tool và hai bảng `agent_tasks` / `agent_task_steps`. Mỗi task tối đa 5 bước tuần tự, mặc định 300 giây. `jarvis.tasks.max-steps` và `jarvis.tasks.timeout-seconds` điều chỉnh trong giới hạn. V1–V8 giữ nguyên.
- Mỗi bước có một ID dùng làm idempotency key và gắn với request thực thi. Chỉ tạo bước sau khi dependency được xác minh. Bước được cấp Trusted Scope vẫn được kiểm tra lại khi dispatch. Tác vụ kết thúc `PARTIALLY_SUCCEEDED` nếu có bước thành công rồi bị chặn. Khi trạng thái Agent không xác định, task dừng ở `REQUIRES_RECONCILIATION`. Hủy Approval vô hiệu hóa yêu cầu chờ. Hủy sau khi đã gửi dừng các bước kế tiếp và giữ kết quả đang chạy để đối soát.
- Planner cục bộ ưu tiên ngữ pháp xác định. Với cụm chưa rõ và có consent, Qwen chỉ được đề xuất tách các cụm nguyên văn. Server kiểm tra JSON, thứ tự, nội dung đầy đủ, rồi chạy parser và Registry. Các bước do model đề xuất luôn qua Approval. Tối đa một lượt planning, không replan. Khả năng structured output/function calling riêng của Character chưa được xác minh. Tích hợp dùng [API Chat của Alibaba](https://www.alibabacloud.com/help/en/model-studio/qwen-api-via-openai-chat-completions).
- Ngữ cảnh browser chỉ lấy từ kết quả xác minh trong cùng hội thoại và thiết bị, tối đa 15 phút. Không gửi DOM, output tool hay lịch sử tác vụ vào Cloud Planner. Kết quả từ website không được dùng làm chỉ dẫn. Transcript cuối dùng bằng chứng từng bước. Voice tạo một job cuối, dùng nguyên pipeline TTS và cache Stop/Replay.

## Nghiệm thu

| Hạng mục | Kết quả |
| --- | --- |
| Brave / điều hướng | **PASS.** Brave có chữ ký Brave Software, Inc. Agent dùng browser đã chỉ định, xác minh `https://www.youtube.com/` và HTTP 200. Gửi lại cùng idempotency key trả cùng turn. |
| Brave / tìm video Java | **PASS.** Điều hướng và tìm kiếm hoàn tất trên cùng tab. Kết quả thật `xTtL8E4LzTQ`. |
| Edge / video bất kỳ | **PARTIAL.** Trang YouTube HTTP 200, tìm thấy video thật `RU-i523fflU` và `c5cC2r_P-hc`. Lượt chẩn đoán có media element nhưng hết thời gian chờ ở `PLAY_PROGRESS`. Chat thông báo chưa xác minh phát. |
| IntelliJ → RAM | **PASS.** Hai bước Trusted Scope, PID 27924 và RAM khoảng 13,3 GB trong bản bàn giao. |
| Deny, Cancel và restart | **PASS.** Deny bước Brave giữ kết quả RAM, Cancel trước dispatch không tạo execution. Server restart giữ đúng request đang chờ và không chạy lại bước RAM. Agent offline trả AGENT_OFFLINE, sau đó ghép nối lại bằng credential DPAPI thử. |
| Mất kết nối sau dispatch | **PASS** đối với hành vi an toàn quan sát trong lượt chẩn đoán. Socket bị ngắt khi Server từ chối cấu trúc kết quả Brave ở bản đầu. Task yêu cầu đối soát, bước phụ thuộc bị bỏ qua. Lỗi cấu trúc kết quả đã sửa. |
| Qwen Chat và TTS | **PASS.** Một lượt Chat HTTP 200, 818 ms, 112/39 token. Một lượt TTS tóm tắt task hoàn tất trên Agent, 32/107 token và 81 ký tự. Replay dùng cache, Stop chuyển STOPPED. Các tác vụ Windows trong bài thử dùng 0 lượt planning Cloud. |
| Maven / Angular | **PASS.** Maven clean verify có 48 bài Server và 14 bài Agent qua, hai bài Wake Word tùy chọn bỏ qua. Angular production build PASS trên source Agora nguyên vẹn. |
| Permissions idle qua UI | **PASS.** Edge và Agora trong 30 giây, 8 heartbeat, 0 GET permissions, 1 SSE, 0 layout shift, giữ focus, dữ liệu nhập và cuộn. Bài thử chỉ chạy nhánh idle, chưa chạy đủ các vòng điều hướng của bản kiểm thử cũ. |
| Task SSE | **PASS.** Một kết nối xác thực nhận `task.status`, `chat.status` và `tool.status` khi xử lý Brave. |
| Chưa nghiệm thu | **NOT VERIFIED.** Playback tiến triển, Pause/Resume thực tế, Firefox/Chrome riêng, thiếu Brave, live Qwen planning, thiết bị phát nghe bằng tai, tùy chọn browser mặc định và toàn bộ ma trận kết hợp lỗi/timeout. Tóm tắt tìm kiếm trong chuỗi tự động chưa hỗ trợ. |

## Tệp và cập nhật

- Server sửa Chat, SSE, Tool Policy/Registry/Requests/Results và SpeechService. Thêm `AgentTasks.java`, `TaskIntent.java`, Flyway V9 và bài kiểm thử parser.
- Shared sửa `ToolCatalog.java` và `ToolProtocol.java`. Agent sửa `InstalledApplications.java`, `ManagedBrowser.java` và `WindowsTools.java`.
- Thêm hai bài `tests/e2e/session-08*.cjs` và cập nhật selector Agora trong `tools-permissions-refresh.cjs`. Danh sách đường dẫn chính xác và bản sao tệp trước sửa nằm trong `.local/session-08` cùng hai JAR. Phiên Owner đang chạy chưa được thay JAR hay áp dụng V9.

Sao lưu database trước khi nâng cấp. Dừng Server và Agent hiện hành. Giữ bản sao hai JAR cũ. Chép JAR Server mới vào `jarvis-server/target/jarvis-server-0.0.1.jar` rồi khởi động Server bằng cấu hình hiện có. Sau khi Health UP và Flyway V9 thành công, cài Agent bằng:

```powershell
.\scripts\start-agent.ps1 -InstallJar .\.local\session-08\jarvis-agent-0.0.1.jar
```

Kiểm tra Agent ONLINE, lệnh Brave, Approval, lệnh RAM và Voice. Để rollback đồng bộ, dừng cả hai, khôi phục hai JAR cùng bản backup database trước V9. Nếu cần giữ dữ liệu phát sinh sau khi nâng cấp, xuất và đối chiếu trước khi phục hồi. Không dùng Flyway repair để bỏ dấu migration V9.
