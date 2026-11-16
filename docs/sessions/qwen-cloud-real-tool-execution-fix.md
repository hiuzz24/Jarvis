# JARVIS · Xác minh thực thi công cụ với Qwen Cloud

Ngày 12/11/2026 trên Windows 11. **PARTIAL.** Core Audio và Edge thật qua cả hai tình huống trên bản sửa. Qwen Cloud thật trả HTTP 401 ở lượt đối chứng. Nghiệm thu phản hồi Cloud sau sửa còn **NOT VERIFIED**.

## Runtime và đối chứng

- Phiên đang dùng là Spring Boot trên `127.0.0.1:8081`, Angular trên `127.0.0.1:4200` và Windows Agent `0.0.1`. Trước sửa, các JAR tại đường dẫn mặc định có SHA-256 Server `2544F548C2A2F70CAFD1A6E7F1FB8401183F37D4018033D06258830E2EF20F2F` và Agent `CC1028460D77FEDA3359CA1B2D09A0DDC1A866BAC59AA73AE95824FA686E4FC3`. PostgreSQL báo Flyway V6 và HIU có heartbeat trong 15 giây.
- Đọc lịch sử PostgreSQL hiện tại ở chế độ chỉ đọc. Lượt 08:33:20 UTC cho câu chỉnh âm lượng có provider `qwen`, model `qwen-plus-character`, trạng thái `SUCCEEDED`, câu trả lời xác nhận đã chỉnh và trường tool rỗng. Lượt YouTube 08:34:13 UTC có `FAILED/NAVIGATION_FAILED`. Lượt YouTube trước đó lúc 08:26:11 UTC nhận HTTP 200.
- Nghiệm thu bản sửa chạy Spring Boot, Angular, PostgreSQL tạm và Agent Windows thật tên `HIU-QWEN-E2E`. Edge 157.0.4341.46 chạy có cửa sổ. Tài khoản và Trusted Scope thử nghiệm nằm trong schema riêng.

## Âm lượng và xác nhận kết quả

Mẫu cũ yêu cầu dấu phần trăm và chỉ nhận một số động từ. “chỉnh âm lượng thành 40” không khớp, đi xuống hội thoại Cloud và được lưu như câu trả lời văn bản thành công. Bản sửa nhận mức tuyệt đối 0–100, có hoặc không có dấu phần trăm, và tạo proposal `set_system_volume` với `{"percent":40}` trước nhánh provider. Yêu cầu âm lượng không phân giải được nhận thông báo cục bộ giải thích chưa thực thi. Lệnh Notepad đã chuyển sang cùng parser cục bộ của cả hai mode.

Server chỉ chấp nhận kết quả được Agent đã ghép nối gửi trên đúng socket. Với `set_system_volume`, Server kiểm tra giá trị Core Audio đọc lại bằng mức đã yêu cầu. Sai lệch ghi `FAILED/VOLUME_NOT_CONFIRMED` cùng giá trị thực đo. Chat chỉ tạo thông báo thành công từ execution đã xác nhận, có kết quả và đã kết thúc. Yêu cầu lỗi, bị từ chối hoặc không có kết quả xác nhận kết thúc ở trạng thái Chat thất bại và giữ trạng thái thật của tool trong thẻ và lịch sử.

Kiểm tra văn bản phía Server chặn các mẫu Qwen tự xác nhận thao tác Windows, gồm câu đã ghi trong lỗi, trước khi lưu reply. Các reply Cloud cũ khớp mẫu được ẩn khi đọc và bỏ khỏi ngữ cảnh hội thoại. Bộ lọc ngôn ngữ nhận các mẫu Việt và Anh thường gặp. Quyền thay đổi trạng thái tool và thông báo xác nhận dựa trên bản ghi Agent nằm riêng trong orchestration. Kiểm thử hồi quy xác nhận câu giả bị loại khỏi cơ sở dữ liệu và kết quả đọc lại sai không thể chuyển sang thành công.

## Edge và YouTube

Mã `NAVIGATION_FAILED` trước sửa gộp nhiều ngoại lệ và không lưu ngoại lệ gốc. Đối chứng bằng Agent cũ ở profile tạm mở được YouTube HTTP 200, nên ngoại lệ gốc của sự kiện 08:34:13 UTC chưa xác định. Qua kiểm tra mã, proxy cũ chỉ thử IPv4 đầu tiên, và lỗi DNS hoặc Playwright được quy về cùng mã chung. Bản sửa ưu tiên Edge, thử các địa chỉ công khai đã kiểm tra trong ngân sách kết nối và tăng thời gian chờ DOM lên 14 giây. Log Agent chỉ ghi giai đoạn và lớp ngoại lệ hoặc mã Chromium, kèm phân loại DNS/proxy khi có. TLS, kiểm tra đích công khai, CONNECT vào cổng 443, kiểm tra địa chỉ cuối và quy tắc redirect hiện có vẫn được áp dụng. Kết quả HTTP lỗi được lưu với trạng thái thất bại. [Playwright Java · Điều hướng](https://playwright.dev/java/docs/api/class-page#page-navigate)

## Bằng chứng

| Kiểm tra | Kết quả |
| --- | --- |
| Qwen Cloud thật qua JARVIS trước sửa | 1 POST `qwen-plus-character` tới `https://dashscope-intl.aliyuncs.com/compatible-mode/v1/chat/completions`. HTTP 401, 547 ms, `PROVIDER_AUTH`, token usage không có. Windows giữ 10%, tool rỗng |
| Bản sửa · âm lượng | Request `54348c80-f4ed-4d01-adb5-21c8da2494c4`. Tool Proposal `set_system_volume {"percent":40}`. Pending Approval trước Allow trên Edge. Agent và một tiến trình Java đọc Core Audio riêng đều xác nhận 40%. Trong lượt này mức gốc là 0% và mute bật. Đã khôi phục 0% và mute bật, rồi đọc lại |
| Bản sửa · YouTube | Request `91980de9-fc1e-4621-9654-7b69c92ef006`. Tool Proposal `browser_open_url {"url":"https://www.youtube.com/"}`. Dùng đúng Trusted Scope, Agent ghi `msedge`, URL cuối đúng và HTTP 200, title YouTube, tab `d2ffa968-58ba-4979-80a6-809fba72142c` |
| Chat và Execution History | Cả hai lệnh chạy với model được chọn là `qwen-plus-character` trong Server bật Cloud Mode. Chúng đi qua router cục bộ, do đó phát sinh 0 request Qwen. Chat hiển thị xác nhận Core Audio và HTTP 200 từ Agent. Lịch sử trên Edge và PostgreSQL có hai bản ghi SUCCEEDED |
| Maven `clean verify` | PASS. 35 bài Server và 13 bài Agent qua, 2 bài Wake Word tùy chọn bỏ qua |
| Angular production build | PASS. Bundle `main-RV7NZD6L.js` |
| Permissions idle và SSE | PASS trên Edge. 0 GET permissions và 0 layout shift trong 30 giây với 7 heartbeat. 1 SSE xuyên 10 vòng Chat ↔ Công cụ, 10 mount và 10 unmount, giữ focus, cuộn và giá trị nhập |
| Approval và Trusted Scope | PASS. Allow/Deny, thu hồi ngoại tuyến, reconnect và URL ngoài phạm vi trở về phê duyệt |
| Windows Session 05 | PASS bộ E2E hiện có, bao gồm âm thanh, metrics, file, Edge và bảy intent Chat |

Tổng số lượt Alibaba Cloud trong đợt này là **1**, HTTP 401. Nguồn key được cấp cho tiến trình thử có mặt nhưng không được endpoint xác thực. Cần key Model Studio đúng workspace/region để xác minh hội thoại Cloud sau sửa. [Alibaba Cloud Model Studio · Regions and endpoints](https://www.alibabacloud.com/help/en/model-studio/regions/)

## Tệp đã sửa

- Agent `ManagedBrowser.java`, `PublicBrowserProxy.java`.
- Server `AdvancedIntents.java`, `AiTurns.java`, `ChatStore.java`, `ChatText.java`, `ToolResults.java`.
- Angular `tool-vi.ts` thêm lỗi tiếng Việt.
- Bài kiểm thử Java cho router, chặn câu xác nhận và kiểm tra readback. E2E `tests/e2e/qwen-real-tools.cjs` chạy cùng UI/API Chat và dùng `tests/e2e/fixtures/CoreAudioProbe.java` để kiểm tra và khôi phục âm lượng. Hồi quy Session 05 xác nhận trạng thái DENIED trên tool tương ứng với Chat không thành công.

## Áp dụng

Hai JAR đã kiểm thử nằm trong `.local/qwen-cloud-real-tools`. Phiên HIU đang dùng tiếp tục chạy với cấu hình hiện tại. Để xác minh Cloud, mở **Edit environment variables for your account** và đặt `QWEN_API_KEY` ở **User variables**. Nếu Model Studio cung cấp endpoint riêng, đặt `QWEN_BASE_URL` theo giá trị workspace Singapore. Mở PowerShell mới để nhận cấu hình.

Dừng **JARVIS - Server** bằng Ctrl+C và dùng **System Tray → Exit** để dừng Agent. Giữ PostgreSQL và Web đang chạy. Từ thư mục gốc, cập nhật Server rồi khởi động Cloud Mode.

```powershell
Copy-Item -LiteralPath .\.local\qwen-cloud-real-tools\jarvis-server-0.0.1.jar -Destination .\jarvis-server\target\jarvis-server-0.0.1.jar -Force
.\scripts\start-server.ps1 -Cloud
```

Sau khi Health API ở 8081 báo UP, mở PowerShell thứ hai và cài Agent bằng launcher hiện có.

```powershell
.\scripts\start-agent.ps1 -InstallJar .\.local\qwen-cloud-real-tools\jarvis-agent-0.0.1.jar
```

Agent dùng lại credential DPAPI. Mở Edge tại `http://127.0.0.1:4200`, chọn `qwen-plus-character` và kiểm tra một lượt hội thoại ngắn trước hai lệnh thiết bị. Script E2E mặc định gọi tối đa hai lượt Qwen cần thiết. Chạy trên database thử nghiệm bằng `node .\tests\e2e\qwen-real-tools.cjs` với JDK 21, `JARVIS_E2E_DB_PORT`, `JARVIS_E2E_DB_PASSWORD`, `QWEN_ENABLED=true` và `JARVIS_AI_PROVIDER=qwen`. Thiết lập key trong môi trường tiến trình thử.
