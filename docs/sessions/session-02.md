# JARVIS Desktop Assistant · Session 02

Ngày 11/11/2026. **PASS** — Windows Tool Execution, Approval Engine và mở Notepad thật đã được xác minh trên Windows.

## Tính năng và tệp thay đổi

| Thành phần | Tệp chính và chức năng |
| --- | --- |
| Backend | `jarvis-server/src/main/java/dev/jarvis/server/tools/` — registry, permission, policy, tạo yêu cầu, approval, dispatcher, xử lý kết quả và lịch sử |
| Kết nối và bảo mật | `AgentConnections.java`, `DeviceEvents.java`, `SecurityConfig.java`, `AuditEvents.java` — định tuyến theo socket và thiết bị, SSE, quyền Owner/CSRF và audit |
| Giao thức | `jarvis-shared/.../protocol/AgentProtocol.java`, `ToolProtocol.java` — DTO và kiểu message |
| Windows Agent | `AgentConnection.java`, `PairingClient.java`, `JarvisAgentApplication.java`, `ToolRunner.java`, `WindowsApplicationLauncher.java` — kiểm tra cục bộ, chống trùng, timeout và ProcessBuilder |
| Angular | `features/tools/`, `ToolService`, `DeviceFeed`, route `/tools`, thanh điều hướng và lệnh nhanh Dashboard |
| PostgreSQL | `V3__tool_execution_and_approvals.sql` — registry, quyền, request, approval, execution và audit |
| Kiểm thử | `ToolPolicyTest`, `ToolExecutionIntegrationTest`, `ToolRunnerTest`, `tests/e2e/session-02.cjs` và harness Windows dùng chung với regression Session 01 |
| Tài liệu | `README.md`, `docs/api-contract.md`, `docs/database.md`, `docs/architecture.md` và báo cáo này |

Project dùng JDK 21.0.9, Spring Boot 3.5.16, Angular 21.2.26 và PostgreSQL 16.14 như Session 01. Java mặc định Windows là 17.0.12.

## Registry, permission và policy

Tool `open_application` có tên **Open Notepad**, risk `LOW`, trạng thái `enabled`, timeout 10 giây, quyền riêng theo thiết bị và schema chỉ nhận `{"appKey":"notepad"}`. Owner bật quyền cho thiết bị trước lần dùng đầu. Mỗi yêu cầu vẫn cần duyệt riêng.

Policy từ chối tool lạ hoặc bị tắt, input ngoài allowlist, thiết bị ngoài quyền Owner, đã bị thu hồi, offline hoặc thiếu capability/quyền. Dispatcher chạy lại policy ngay trước khi ghi frame vào socket. Khóa hàng device được giữ trong lúc dispatch để tuần tự hóa việc gửi lệnh với revoke và thay đổi quyền. Windows Agent kiểm tra lại tool, đúng một tham số và deadline trước khi launch. Đường dẫn lấy từ thư mục hệ thống Windows với tên tệp cố định `notepad.exe`. [Win32 GetSystemDirectoryW](https://learn.microsoft.com/en-us/windows/win32/api/sysinfoapi/nf-sysinfoapi-getsystemdirectoryw)

## V3 và state machine

`tools` lưu metadata. `tool_permissions` unique theo thiết bị/tool. `tool_requests` unique theo Owner/idempotency key. `approvals` và `tool_executions` mỗi bảng có tối đa một hàng theo request. Các bảng domain dùng UUID, FK, CHECK, index và TIMESTAMPTZ. Trigger PostgreSQL bảo vệ tham số bất biến và các transition. `audit_events.tool_request_id` liên kết người dùng, thiết bị, tool, tham số chuẩn hóa, các mốc thời gian và kết quả.

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> PENDING_APPROVAL
    PENDING_APPROVAL --> DENIED
    PENDING_APPROVAL --> EXPIRED
    PENDING_APPROVAL --> QUEUED
    QUEUED --> CANCELLED
    QUEUED --> EXPIRED
    QUEUED --> RUNNING
    RUNNING --> CANCELLED
    RUNNING --> SUCCEEDED
    RUNNING --> FAILED
    RUNNING --> UNCERTAIN
```

Approval hết hạn sau 120 giây và chỉ quyết định một lần trong transaction. Request đã approve có tối đa 20 giây để claim khỏi hàng đợi. Claim ghi `RUNNING` bền vững trước khi gửi và cố định socket nhận lệnh. Dispatch có deadline 10 giây. Timeout, mất kết nối hoặc Server restart khi kết quả chưa rõ tạo `UNCERTAIN`. Yêu cầu kết thúc giữ nguyên trạng thái. Agent giữ registry UUID trong vòng đời tiến trình; Server không phát lại yêu cầu `UNCERTAIN`.

## REST, WebSocket và SSE

Tất cả REST tools yêu cầu Owner. POST/PUT yêu cầu CSRF. Tạo yêu cầu dùng header `Idempotency-Key` dạng UUID.

| Method | API |
| --- | --- |
| GET | `/api/v1/tools`, `/api/v1/tools/executions`, `/api/v1/tool-requests/{id}` |
| POST | `/api/v1/tool-requests`, `/api/v1/approvals/{id}/approve`, `/api/v1/approvals/{id}/deny` |
| GET | `/api/v1/devices/{id}/permissions` |
| PUT | `/api/v1/devices/{id}/permissions/{toolCode}` |

Trên WebSocket Agent hiện có, Server gửi `tool.execute` và `tool.cancel`. Agent trả `tool.accepted` và `tool.result`. Frame giới hạn 4.096 byte. Server chỉ nhận kết quả từ đúng thiết bị và socket đã dispatch. SSE hiện có thêm event `tool.status` với snapshot lịch sử. Dashboard và Tools đọc chung luồng, đồng bộ lại sau reconnect. [API contract và JSON mẫu](../api-contract.md)

## Kiểm thử và bằng chứng

| Hạng mục | Kết quả |
| --- | --- |
| Baseline trước chỉnh sửa | **PASS** — Maven 9 bài Session 00/01, Angular production build |
| Maven cuối | **PASS** — 20 test, 0 lỗi, 0 bỏ qua. Bao gồm registry, policy, approval hết hạn, trạng thái bất biến, CSRF, idempotency, hai approve đồng thời, offline/revoke, kết quả giả mạo, timeout, chống phát lại và Windows DPAPI. |
| Angular | **PASS** — production build và E2E Tool Panel, approval dialog, lỗi quyền/offline, deny, history SSE và command matcher |
| Regression Windows | **PASS** — Edge, pairing, heartbeat, Ctrl+C, DPAPI reconnect, restart Spring Boot, SSE và revoke của Session 01 |
| E2E Windows Session 02 | **PASS** — Edge headless và Java Agent trong Windows ConPTY dưới user thường. Deny không sinh tiến trình Notepad; Allow sinh PID thật và cửa sổ Notepad được xác minh qua handle của Windows. |
| Flyway V3 trên volume hiện có | **PASS** — V1/V2/V3 thành công, `schema_baseline=1` và số Owner/thiết bị được giữ. Health API và database health đều UP. |
| Screenshot Angular | Không tạo ảnh theo điều 15 của brief. Kiểm thử Angular có assertions trong kịch bản Edge và bằng chứng native ở dưới. |

[E2E Notepad — request ID, PID, thời điểm và handle cửa sổ](evidence/session-02-notepad.json) · [Kịch bản Windows E2E](../../tests/e2e/session-02.cjs)

E2E đọc tiến trình trong cùng Windows session trước và sau Allow. PID do ProcessBuilder trả về và PID sở hữu cửa sổ được ghi riêng để kiểm tra cả trường hợp Windows dùng tiến trình chuyển tiếp. Các cổng mặc định 8080/4200 đang phục vụ phiên JARVIS đang chạy; E2E dùng loopback 18080/14200 và PostgreSQL tạm ở 55433. V3 đã được kiểm chứng trên volume chính bằng Server mới chạy cổng tạm. Các JAR và bản web đã kiểm thử nằm trong `.local/session-02/` để giữ phiên đang chạy.

## Chạy lại bằng PowerShell

Khi sẵn sàng chuyển phiên JARVIS đang chạy sang Session 02, dùng Ctrl+C trong cửa sổ Agent, Web và Server đang chạy. Container PostgreSQL có thể tiếp tục chạy.

```powershell
Set-Location D:\jarvis
$env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks\ms-21.0.9'
.\scripts\start-db.ps1
.\mvnw.cmd -B -ntp clean verify
```

Mở các cửa sổ riêng và chạy `.\scripts\start-server.ps1`, `.\scripts\start-web.ps1` và `.\scripts\start-agent.ps1`. Vào [Dashboard](http://127.0.0.1:4200). Sau khi Agent ONLINE, mở **Tools → Enable Permission → Open Notepad → Allow**. Kiểm tra **Execution history**. Dashboard cũng nhận đúng chuỗi `Mở Notepad` hoặc `Open Notepad`.

Để chạy integration test, dùng PostgreSQL tạm như hướng dẫn Session 01 và đặt `JARVIS_TEST_DB_URL`, `JARVIS_TEST_DB_USER`, `JARVIS_TEST_DB_PASSWORD`. Để chạy E2E, đặt `JARVIS_E2E_DB_PASSWORD`, giữ cổng thử 18080/14200 trống và dùng một Windows session chưa có Notepad đang chạy. Lệnh kiểm thử sẽ mở một cửa sổ Notepad thật.

```powershell
npm.cmd ci --prefix tests/e2e
npm.cmd run test:session02 --prefix tests/e2e
```

## Giới hạn và Session 03

MVP dùng một Server loopback và tin cậy endpoint Server cục bộ. `SUCCEEDED` xác nhận ProcessBuilder đã tạo tiến trình; cửa sổ được kiểm chứng riêng trong E2E. `UNCERTAIN` yêu cầu kiểm tra thủ công trước khi tạo yêu cầu mới. Cancel chỉ áp dụng trước khi Agent gọi launcher. Lịch sử API/SSE trả 50 yêu cầu mới nhất. Capability thực thi hiện chỉ có mở Notepad theo app key cố định, dưới user Windows hiện tại.

Session 03 có thể bổ sung phân trang lịch sử, hardening xác thực Server với Agent và đối soát kết quả sau crash trước khi mở thêm tool.
