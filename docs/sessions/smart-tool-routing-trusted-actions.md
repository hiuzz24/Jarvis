# JARVIS · Định tuyến công cụ và hành động tin cậy

Ngày 12/11/2026 trên Windows 11. **PASS.**

## Vì sao câu mở YouTube rơi xuống Qwen

Router cũ ghép lệnh mở với tên ứng dụng hoặc địa chỉ có tên miền. “Mở YouTube cho tôi” chứa tên website và đuôi lịch sự nên bỏ qua cả hai mẫu. Luồng Chat tiếp tục gửi hội thoại đến provider đã chọn.

Router trên Server nhận lời gọi “Jarvis”, đuôi lịch sự, câu Việt, Anh và pha trộn. Tên YouTube, Google, GitHub và Stack Overflow đi tới URL trang chủ chuẩn. Với “Mở YouTube cho tôi”, proposal chứa `browser_open_url` và `{"url":"https://www.youtube.com/"}`. Router xử lý trước nhánh provider. Câu hỏi, câu hướng dẫn và phủ định trong bộ thử tạo hội thoại văn bản. Câu có nhiều đích phù hợp nhận câu hỏi chọn lại. Lệnh IntelliJ, âm lượng và các intent Session 05 đi qua Tool Catalog hiện có.

Context Qwen mô tả Windows Agent và các công cụ website, ứng dụng, âm thanh, hệ thống và tệp đã đăng ký. Câu trả lời chỉ được xác nhận hoàn tất sau kết quả Agent. Routing dựa trên parser của Server và Qwen Character dùng phản hồi văn bản.

## Hành động tin cậy và bảo mật

- **Luôn hỏi** (`ALWAYS_ASK`) tạo Approval như trước. Quyền đã bật từ phiên cũ tự ánh xạ sang Luôn hỏi.
- **Chặn** (`BLOCKED`) từ chối yêu cầu ở Policy Engine. Quyền chưa bật tiếp tục ở chế độ Chặn.
- **Tin cậy theo phạm vi** (`TRUSTED_SCOPE`) do Owner cấp trong **Công cụ → Trình duyệt → Mở trang web → Cài đặt công cụ**. Chọn chính xác một URL trang chủ trong danh sách YouTube, Google, GitHub và Stack Overflow. Mỗi quyền gắn với một Device ID, Tool ID và URL chính xác. Đường dẫn, query, thiết bị hoặc tool khác cần Allow theo quyền tương ứng.
- API bổ sung `PUT /api/v1/devices/{id}/permissions/{toolCode}/policy` dùng Owner session và CSRF hiện có. Cấu hình tin cậy mặc định trống. Hai lối tạo yêu cầu có thể dùng quyền này là thao tác trực tiếp của Owner và intent Chat được parser xác định. Mặc định nội dung phản hồi AI không dùng quyền tin cậy (mọi bước AI đều mở modal duyệt); chỉ khi Owner chủ động bật chế độ **"Tự động cho phép thao tác AI đề xuất"** theo từng thiết bị qua `PUT /api/v1/devices/{id}/ai-auto-approve` (Owner session + CSRF) thì Server mới áp dụng allowlist hằng phía Server (thông tin hệ thống, âm lượng, `open_application` đã resolve identity/fingerprint hợp lệ, nhóm trình duyệt/YouTube, và `browser_read_page` chỉ trên URL `https` đã được Server xác minh thuộc `www.youtube.com`, `youtube.com`, `m.youtube.com`, `www.google.com` đúng path `/search`, `github.com`, `www.facebook.com`, `facebook.com` ngoài các path đăng nhập/tài khoản/cài đặt/thanh toán), trong khi mọi tool tệp/thư mục, tool ngoài allowlist, tool HIGH khác và tool bị Chặn vẫn giữ duyệt/chặn, AI không thể bật/tắt cài đặt này và bước tự cho phép được ghi audit `TOOL_AI_AUTO_QUEUED`.
- Flyway V6 thêm metadata phạm vi và mã định danh của lần cấp quyền. Yêu cầu tin cậy vào hàng đợi hiện có, lưu tham số bất biến và loại quyền trong lịch sử, đồng thời ghi audit `TOOL_TRUSTED_QUEUED`. Yêu cầu Allow vẫn lưu quyết định Approval riêng.
- Dispatcher kiểm tra registry, schema, thiết bị, capability, quyền và mã lần cấp khi lấy yêu cầu khỏi hàng đợi và ngay trước khi gửi WebSocket. Lần kiểm tra cuối giữ khóa thiết bị. Chọn **Luôn hỏi** hoặc **Chặn** thu hồi phạm vi, kể cả khi Agent ngoại tuyến. Integration test giữ yêu cầu cũ trong transaction rồi thu hồi và cấp lại cùng URL, sau đó xác nhận `TRUST_REVOKED` và 0 frame thực thi.
- Scope ràng buộc tham số điều hướng ban đầu. Điều hướng và tài nguyên tiếp theo của trình duyệt do proxy HTTPS công khai và các kiểm tra Agent hiện có quản lý. Thu hồi chặn yêu cầu chưa gửi tại thời điểm commit, còn thao tác đã gửi tuân theo vòng đời thực thi hiện có. V6 chỉ áp dụng vào database thử nghiệm trong lượt này.

## Màn hình đã cập nhật

**Công cụ** có mô tả, quyền, trạng thái, nút, form, thông báo và lịch sử tiếng Việt. Danh mục bản dịch dùng ID ổn định và fallback metadata Server. **Yêu cầu xác nhận** hiển thị công cụ, thiết bị, mức rủi ro và từng tham số với nhãn tiếng Việt. Mở website hiển thị rủi ro Trung bình theo Registry. Chat hiển thị trạng thái tool và tài nguyên của quyền tin cậy. Dashboard có Lệnh nhanh và dùng chung hộp thoại.

| Nhóm | Công cụ đã Việt hóa |
| --- | --- |
| Ứng dụng | Mở ứng dụng |
| Hệ thống và âm thanh | Xem âm lượng hiện tại, Đặt mức âm lượng, Tăng hoặc giảm âm lượng, Bật hoặc tắt tiếng, Xem thông tin máy tính, Kiểm tra dung lượng ổ đĩa, Xem thông tin pin |
| Tệp và thư mục | Xem thư mục được phép, Cấp quyền truy cập thư mục, Xem nội dung thư mục, Tìm kiếm tệp, Mở tệp, Tạo thư mục |
| Trình duyệt | Mở trang web, Mở tab mới, Tìm kiếm trên Internet, Đọc nội dung trang web, Xem danh sách tab, Đóng tab |

## Bằng chứng kiểm thử

| Kiểm thử | Kết quả |
| --- | --- |
| Baseline Maven và Angular | PASS trên bản trước sửa. Maven dùng PostgreSQL tạm |
| Maven `clean verify` | PASS. 32 bài Server và 15 bài Agent, 0 lỗi, 0 bỏ qua |
| Angular production | PASS. Bundle `main-T75ICDB5.js` |
| Edge và Windows Agent thật | PASS với Edge 157.0.4341.46 ở 1366×768 và 1728×960. Đủ 20 tên và 20 mô tả tiếng Việt |
| YouTube sau Cho phép | PASS. Request `a978ffca-ae82-48a6-9373-c73544f67571` nhận kết quả Agent SUCCEEDED, HTTP 200, tiêu đề YouTube |
| YouTube theo quyền tin cậy | PASS. Request `4c3802b7-1237-4a7e-bb06-0b6bb0ddc667` nhận SUCCEEDED, HTTP 200, cùng tab quản lý `c6d90233-d8e8-4382-8014-1085df957eb7`, không có bản ghi Allow |
| An toàn phạm vi | PASS. Đường dẫn khác trên cùng host trở về Approval. Test tích hợp thêm trường hợp khác Device ID, URL ngoài danh sách, thiếu CSRF, chưa đăng nhập, BLOCKED, idempotency và thu hồi rồi cấp lại |
| Hồi quy permissions | PASS. 1 GET lúc mở, 0 GET và 0 layout shift trong 30 giây có 7 heartbeat. 1 SSE, 0 mount/unmount khi idle, giữ focus, cuộn và giá trị nhập. Sau 10 vòng Chat ↔ Công cụ vẫn có 1 SSE |
| Windows Session 01, 02, 03, 05 | PASS. Pairing, DPAPI và reconnect, Notepad thật qua Allow/Deny, Chat, lịch sử, âm thanh, tệp và browser Agent |
| Wake Word | PASS hồi quy Sherpa với 1 WAV dương tính, 1 WAV đối chứng và popup Windows dùng fixture |

## Tệp thay đổi

- Server Chat gồm `AdvancedIntents.java`, `AiTurns.java`, `QwenCloudProvider.java`.
- Server Tools gồm `TrustedWebsite.java`, `ToolPermissions.java`, `ToolsController.java`, `ToolPolicy.java`, `ToolRequests.java`, `ToolRequestStore.java`, `ToolDispatcher.java`, `ToolHistory.java`. `DeviceStore.java` đưa thay đổi policy vào revision hiện có. `AuditEvents.java` ghi loại ủy quyền. Migration mới `V6__trusted_tool_actions.sql`.
- Angular gồm model và bản dịch tập trung `tool-vi.ts`, `ToolService`, Tools, Approval Dialog, phần tool trong Chat và mục Công cụ trong điều hướng.
- Kiểm thử Maven mở rộng `AdvancedIntentsTest`, `ChatIntegrationTest` và `ToolExecutionIntegrationTest`. Thêm `tests/e2e/smart-tool-routing.cjs` và cập nhật locator theo tiếng Việt trong Session 02, 03, 05 và hồi quy permissions. README ghi cách cấp và thu hồi quyền.

## Giới hạn và cài bản đã kiểm thử

Bản này hỗ trợ một địa chỉ trang chủ chính xác cho mỗi thiết bị và công cụ Mở trang web. Alias bám vào các mẫu lệnh trực tiếp. Các site cần JavaScript chịu giới hạn của trình duyệt quản lý hiện có. Kiểm thử hội thoại Qwen dùng provider giả lập. Wake Word dùng WAV tổng hợp và fixture popup. Chrome không có trong các vị trí cài đặt được hỗ trợ trên máy thử, Edge phục vụ kiểm thử browser.

JAR Server đã kiểm thử nằm ở đường dẫn mặc định `jarvis-server/target/jarvis-server-0.0.1.jar`. Bản trước có sẵn trong `.local/tools-permissions-refresh`. Flyway áp dụng V6 khi Server mới khởi động. Agent dùng JAR Session 05 hiện có.

Khi bàn giao, không có tiến trình Server hoặc Agent JARVIS chạy trực tiếp trên Windows. Cổng 8080 do Docker/WSL giữ và trả HTTP 401 cho Health API. Lượt xác minh dùng các cổng thử nghiệm riêng. Sau khi cổng mặc định trống, chạy `.\scripts\start-dev.ps1` từ thư mục gốc. Nếu phiên trước dùng `-Cloud`, giữ các tham số và nguồn key đang dùng.
