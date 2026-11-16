# JARVIS Desktop Assistant · Session 03

Ngày 12/11/2026. **PARTIAL** — luồng Mock, tool calling và Windows đã được xác minh. Qwen thật ở trạng thái **NOT VERIFIED** vì chưa có credential riêng và quyền sử dụng quota được xác nhận cho JARVIS.

## Kiến trúc và provider

- `AiProvider` trả văn bản, một đề xuất tool hoặc token usage. Chat lưu lượt trước khi xử lý. Worker giới hạn một lượt provider đang thực hiện trong tiến trình Server và ghi lại trạng thái trong PostgreSQL.
- **MockAiProvider** là fixture phát triển mặc định. `mock-fixed` trả lời chào tiếng Việt/Anh và đề xuất mở Notepad cho các mẫu thử.
- **QwenCloudProvider** gọi HTTPS `/compatible-mode/v1/chat/completions` của Alibaba Cloud Model Studio. Ví dụ base URL Singapore là `https://workspace-id.ap-southeast-1.maas.aliyuncs.com/compatible-mode/v1`. Adapter chấp nhận `qwen-plus`, `qwen-max` và `qwen-flash`, là các model Alibaba công bố hỗ trợ function calling. Endpoint/model thật trong phiên này chưa được sử dụng. [API tương thích](https://www.alibabacloud.com/help/en/model-studio/compatibility-of-openai-with-dashscope) · [Bảng model](https://www.alibabacloud.com/help/en/model-studio/text-generation-model)
- Spring AI 1.0.9 hỗ trợ Spring Boot 3.5.x. Session này dùng adapter JDK HTTP và Jackson đã có để kiểm soát rõ payload, timeout và giới hạn một đề xuất, đồng thời giữ toàn quyền thực thi ở pipeline của JARVIS. [Tài liệu tương thích Spring AI](https://docs.spring.io/spring-ai/reference/1.0/getting-started.html)

## Conversation API và Flyway V4

| Method | Endpoint |
| --- | --- |
| POST, GET | `/api/v1/conversations` |
| GET, POST | `/api/v1/conversations/{id}/messages` |
| DELETE | `/api/v1/conversations/{id}` |
| GET | `/api/v1/ai/providers/status` |
| POST | `/api/v1/ai/turns/{id}/cancel` |

V4 thêm `conversations`, `messages`, `ai_requests`, `ai_usage` và revision SSE theo Owner. UUID và FK ràng buộc message với đúng lượt/hội thoại. Xóa hội thoại xóa nội dung chat. Tool History vẫn thuộc Session 02. Usage chỉ giữ số lượng token, model và thời điểm để việc xóa chat không đặt lại quota. SSE `chat.status` chỉ gửi revision; Angular đọc lại lượt theo ID. `Idempotency-Key` UUID chặn tạo trùng. [API contract](../api-contract.md) · [Database](../database.md)

## Tool calling và kiểm tra bảo mật

```text
User → Chat REST → Mock hoặc Qwen → đề xuất
     → Tool Registry → Policy → Approval → Dispatcher → Windows Agent
     → Tool History → phản hồi dựa trên kết quả thật → SSE
```

Chỉ Owner có phiên hợp lệ mới gọi Chat API. Các thao tác ghi cần CSRF. Model không chọn thiết bị, cấp quyền hoặc quyết định approval. Đề xuất không hợp lệ, tool lạ, Agent offline/revoked và quyền thiếu bị từ chối qua Policy hiện có. Lượt chờ approval dùng dialog Allow/Deny của Tools. Kết quả cuối đọc từ Tool History và dùng PID do Agent báo khi thành công. Với `UNCERTAIN`, chat yêu cầu kiểm tra thủ công.

Mỗi lượt Qwen cần đồng ý rõ ràng trước khi gửi văn bản. Ngữ cảnh chỉ gồm lượt Qwen cùng hội thoại đã hoàn tất dạng văn bản và tin nhắn hiện tại. Device ID, credential, file, ảnh màn hình và kết quả Agent không nằm trong payload provider. Mẫu credential phổ biến và key Qwen đã cấu hình được chặn trước khi lưu hoặc gửi. Bộ lọc mẫu có giới hạn, nên UI nhắc người dùng giữ dữ liệu cá nhân và bí mật ngoài prompt. Chỉ cấu hình Server nhận API key. Adapter giới hạn HTTPS đến domain Model Studio cho phép và tắt redirect.

Mặc định tối đa 20 context messages, 8.000 byte văn bản, 512 output tokens, 30 giây, 8 lượt Qwen/phút và ngân sách ước lượng 20.000 token/ngày theo UTC. Giới hạn một tool proposal/lượt. Khi có usage thật, số provider trả về thay cho phần dự trữ. Khi timeout hoặc hủy và usage chưa rõ, phần dự trữ vẫn được giữ. Hủy lượt ngăn lưu phản hồi hoặc tạo tool proposal từ kết quả muộn. Yêu cầu Cloud đã gửi vẫn có thể tiêu quota.

## File chính

- `jarvis-server/src/main/java/dev/jarvis/server/chat/` và migration `V4__conversations_and_ai.sql`.
- `application.yml`, SecurityConfig, DeviceEvents, ToolRequests, ToolRegistry, ToolHistory và ToolState.
- Angular `features/chat/`, ChatService, DeviceFeed, router và thanh điều hướng.
- `AiProviderTest`, `ChatIntegrationTest`, assertion Flyway V3 của test regression và `tests/e2e/session-03.cjs` dùng Windows harness hiện có.
- README, API contract, tài liệu database/kiến trúc và bằng chứng Windows.

## Kiểm thử và bằng chứng

| Hạng mục | Kết quả |
| --- | --- |
| Baseline Session 00–02 | **PASS** — 20 test Maven và Angular production build trước chỉnh sửa. Thư mục hiện tại chưa có Git repository, nên đối chiếu source và migration bằng checksum. |
| Maven sau thay đổi | **PASS** — 29 test, gồm tích hợp PostgreSQL V4, WebSocket, owner/CSRF, replay, injection, deny/allow, offline/revoke, timeout, hủy lượt, usage/quota và regression. |
| Angular | **PASS** — production build và Edge E2E kiểm tra trạng thái gửi, proposal, approval, SSE, lịch sử, reload, chuyển hội thoại và provider unavailable. |
| MOCK VERIFIED | **PASS** — Edge trên Windows, Agent trong ConPTY. Deny không sinh tiến trình. Allow mở Notepad thật; PID được dùng trong phản hồi, và Windows xác nhận cửa sổ hiển thị. |
| Regression Windows | **PASS** — Session 01 pairing, heartbeat, Ctrl+C, DPAPI reconnect, Server restart và revoke. Luồng Session 03 cũng kiểm tra Health API, từ chối từ trang Tools và Tool History của Session 02. |
| Qwen adapter với HTTP mô phỏng | **PASS** — cấu hình/allowlist, parse function call và usage, timeout, quota, lỗi xác thực và lọc credential. |
| CLOUD VERIFIED | **NOT VERIFIED** — không có lần gọi Alibaba thật trong phiên. Không có số token hoặc chi phí cloud để đối soát. |

[Bằng chứng PID và handle Notepad](evidence/session-03-chat-notepad.json) · [Kịch bản Windows E2E](../../tests/e2e/session-03.cjs)

E2E Windows hoàn tất trước khi bổ sung chặn credential ở bước nhận tin nhắn. Sau thay đổi này, toàn bộ Maven verify đã chạy lại thành công. Lần lặp E2E mở Notepad được bỏ qua để giữ cửa sổ đã mở.

## Chạy lại

Chạy PostgreSQL, Server, Angular và Agent theo [README](../../README.md), đăng nhập rồi mở **Chat**. Chọn Mock, tạo hội thoại, gửi `Xin chào Jarvis` hoặc `Mở Notepad`. Với đề xuất Notepad, bật quyền thiết bị trong Tools rồi chọn **Review Approval**. Chỉ cấu hình Qwen trong cửa sổ Server nếu bạn có API key và được phép dùng quota của workspace Alibaba.

Chạy bộ Maven với `JARVIS_TEST_DB_URL`, `JARVIS_TEST_DB_USER`, `JARVIS_TEST_DB_PASSWORD` của PostgreSQL tạm. Đặt `JARVIS_E2E_DB_PASSWORD` trước E2E, giữ 18080/14200 trống và dùng một Windows session chưa có cửa sổ Notepad đang mở.

```powershell
Set-Location D:\jarvis
$env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks\ms-21.0.9'
$env:QWEN_ENABLED = 'false'
.\mvnw.cmd -B -ntp clean verify
npm.cmd ci --prefix jarvis-web
npm.cmd run build --prefix jarvis-web
npm.cmd ci --prefix tests/e2e
npm.cmd run test:session03 --prefix tests/e2e
```

## Session 04

Ưu tiên một lượt gọi Qwen đã được phép với nội dung thử nghiệm, xác minh tool proposal bằng quy trình approval hiện có và đối soát usage thực tế của workspace. Kiểm tra tiếp hành vi timeout, quota và hủy trên provider thật trước khi mở thêm capability.


## Kiểm tra volume hiện có

Flyway V4 đã áp dụng trên volume JARVIS. Lịch sử V1–V4 thành công, dữ liệu baseline và số lượng Owner, Device, Tool Request, Tool Execution được đối chiếu trước/sau. Hai Health API đều UP.
