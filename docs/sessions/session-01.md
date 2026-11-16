# JARVIS Desktop Assistant · Session 01

Ngày 11/11/2026. **PASS** — xác thực Owner, pairing, heartbeat, trạng thái trực tiếp, reconnect và revoke đã chạy trên Windows với PostgreSQL 16.14.

## Tính năng đã triển khai

- Setup tạo đúng một Owner. Login và logout dùng session cookie HttpOnly, SameSite=Strict và CSRF. Spring Session JDBC duy trì phiên qua khởi động lại.
- Devices tạo mã ghép nối dùng một lần, hết hạn sau 5 phút. Tạo mã mới hủy mã trước đó. Agent nhận credential riêng, lưu bằng DPAPI theo user Windows và có thể dùng lại khi mở Agent.
- Agent dùng raw WebSocket. Server xác thực trước upgrade, chỉ đánh dấu ONLINE sau hello hợp lệ và ghi thời điểm nhận heartbeat. Agent tự kết nối lại với exponential backoff có jitter, giới hạn 15 giây.
- Dashboard và Devices nhận trạng thái từ SSE có phiên Owner. Mất luồng chuyển trạng thái sang UNAVAILABLE, và kết nối lại lấy snapshot đầy đủ. Thu hồi thiết bị đóng socket hiện tại và chặn credential cũ.
- Health API và bố cục Dashboard của Session 00 được giữ lại. Setup, Login và Devices dùng cùng giao diện tối hiện có.

## Tệp đã tạo hoặc đổi

| Thành phần | Tệp hoặc thư mục |
| --- | --- |
| Server | `jarvis-server/pom.xml`, `JarvisServerApplication.java`, `application.yml`, các package `auth`, `security`, `audit`, `devices` |
| Flyway | `jarvis-server/src/main/resources/db/migration/V2__auth_devices_and_sessions.sql` |
| Shared | `jarvis-shared/pom.xml`, `protocol/AgentProtocol.java` |
| Agent | `jarvis-agent/pom.xml`, `JarvisAgentApplication.java`, `connection/PairingClient.java`, `connection/AgentConnection.java`, `security/CredentialStore.java` |
| Angular | `package.json`, lockfile, routes, auth guard, AuthService, DeviceFeed, OwnerLayout, Setup/Login, Devices, Dashboard, StatusIndicator và SCSS |
| Test | `HealthApiIntegrationTest`, `AttemptLimiterTest`, `Session01IntegrationTest`, `CredentialStoreTest`, `tests/e2e/session-01.cjs` và dependencies kiểm thử riêng |
| Tài liệu | `README.md`, `docs/architecture.md`, `docs/database.md`, `docs/api-contract.md`, báo cáo này và ảnh E2E |

Spring Boot 3.5.16, Maven 3.9.12, Angular 21.2.26 và JDK 21.0.9 của project được giữ nguyên. Spring Security, WebSocket, Spring Session JDBC, Jackson, JNA Platform 5.18.1 và Angular Forms là các dependency được thêm theo nhu cầu triển khai.

## ERD và Flyway

```mermaid
erDiagram
    USERS ||--o{ DEVICES : owns
    USERS ||--o{ DEVICE_PAIRING_CODES : issues
    USERS o|--o{ AUDIT_EVENTS : actor
    DEVICES o|--o{ AUDIT_EVENTS : subject
    SPRING_SESSION ||--o{ SPRING_SESSION_ATTRIBUTES : contains
```

Các bảng domain có UUID PK, FK rõ ràng và cột thời gian TIMESTAMPTZ. Unique slot ở PostgreSQL bảo vệ setup khi hai request đến đồng thời. Migration V2 bổ sung các bảng và index, giữ V1 nguyên trạng. Schema Spring Session dùng định dạng cột chuẩn của Spring Session JDBC.

## API và giao thức

| Nhóm | Đường dẫn |
| --- | --- |
| Setup | `GET /api/v1/setup/status`, `POST /api/v1/setup/owner` |
| Phiên Owner | `GET /api/v1/auth/csrf`, `POST /api/v1/auth/login`, `POST /api/v1/auth/logout`, `GET /api/v1/auth/me` |
| Pairing | `POST /api/v1/devices/pair/start`, `POST /api/v1/agent/pair` |
| Thiết bị | `GET /api/v1/devices`, `GET /api/v1/devices/{id}/status`, `DELETE /api/v1/devices/{id}` |
| Trạng thái browser | `GET /api/v1/devices/events` qua SSE |
| Kết nối Agent | `ws://127.0.0.1:8080/ws/agent` |

Socket Agent xác thực bằng `Authorization: Bearer` và giới hạn frame JSON 4.096 byte. `agent.hello` mang phiên bản, nền tảng và capability. `agent.heartbeat` gửi mỗi 4 giây với sequence tăng. `agent.heartbeat_ack` trả cùng sequence và thời điểm Server nhận. Server chờ hello tối đa 8 giây và heartbeat tối đa 15 giây. SSE gửi `agent.status` và keepalive. Angular đóng và mở lại luồng nếu 12 giây không nhận tín hiệu.

[API contract và ví dụ message](../api-contract.md) · [Ràng buộc và schema](../database.md)

## Luồng ghép nối và bảo mật

1. Owner đăng nhập rồi chọn **Devices → Add Device**. Backend sinh mã 80 bit bằng SecureRandom, lưu SHA-256 và trả mã một lần cho giao diện.
2. Agent gửi mã và hostname qua loopback. Một câu lệnh UPDATE có điều kiện claim mã còn hạn. Claim, insert thiết bị và audit nằm trong cùng transaction.
3. Backend sinh credential 256 bit, lưu hash SHA-256. Agent lưu blob DPAPI hoặc dùng credential trong bộ nhớ khi DPAPI không khả dụng.
4. Socket được gắn với device ID do server xác định từ credential. Revoke xóa hash, đóng socket với mã 4003 và chặn handshake cũ.

Mật khẩu dùng BCrypt cost 12 với giới hạn 72 byte UTF-8. Login đổi session ID, thay CSRF token, trả lỗi chung cho credentials sai và có ngân sách 8 lần/phút. Pairing có ngân sách 12 lần/phút, handshake 30 lần/phút. Backend xác thực loopback và kiểm soát Origin bằng allowlist. Browser chỉ nhận metadata thiết bị. Audit ghi Owner setup, login/logout, pairing, kết nối, timeout và revoke.

## Kiểm thử đã chạy

| Kiểm tra | Kết quả |
| --- | --- |
| Maven Wrapper `.\mvnw.cmd -B -ntp clean verify` | **PASS** — 9 test, 0 lỗi, 0 bỏ qua. |
| Owner, auth và CSRF | **PASS** — setup đồng thời chỉ một request 201, login đúng/sai, đổi session và CSRF, logout, bảo vệ REST/SSE, Origin và giới hạn thử sai. |
| Pairing với PostgreSQL thật | **PASS** — mã sai, hết hạn, bị thay thế, đã dùng và hai request đồng thời. Hash mã và credential được kiểm tra. |
| WebSocket thật | **PASS** — handshake thiếu credential, query bị từ chối, hello, heartbeat ACK, OFFLINE, reconnect, timeout, revoke đang kết nối và từ chối credential cũ. |
| Agent DPAPI | **PASS** — mã hóa trên đĩa, đọc lại trong store mới, khóa một Agent theo profile và xóa credential. |
| Angular `npm ci` và `npm run build` | **PASS** — production build. |
| Edge trên Windows và Java Agent chạy trong ConPTY | **PASS** — Setup, login, Devices, pairing từ console, ONLINE, Ctrl+C → OFFLINE, mở Agent lại, Spring Boot restart → Agent tự kết nối lại và SSE đồng bộ, reload, revoke và thử lại credential cũ. |
| Volume PostgreSQL Session 00 | **PASS** — V2 áp dụng trên volume hiện tại, Flyway có V1 và V2, `schema_baseline=1` còn nguyên. |

Kịch bản E2E điều khiển Edge headless bằng Playwright và nhập mã, gửi Ctrl+C vào console Windows thật bằng ConPTY dưới token user thông thường. Owner thử nghiệm nằm trong schema riêng trên container tạm. Không có lỗi CORS hoặc lỗi JavaScript chưa xử lý.

- [Devices ONLINE và heartbeat](evidence/session-01-devices-online.png)
- [Dashboard ONLINE sau restart](evidence/session-01-dashboard-online.png)
- [Thiết bị đã thu hồi](evidence/session-01-device-revoked.png)

Trong lần kiểm tra restart đầu, Angular dev proxy giữ luồng SSE mở sau khi backend dừng. Client hiện phát hiện luồng im lặng qua keepalive; kịch bản restart chạy lại đã qua.

## Chạy lại bằng PowerShell

```powershell
Set-Location D:\jarvis
$env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks\ms-21.0.9'
.\scripts\start-db.ps1
.\mvnw.cmd clean verify
npm.cmd ci --prefix jarvis-web
```

Trong các cửa sổ PowerShell riêng, chạy `.\scripts\start-server.ps1` và `.\scripts\start-web.ps1`. Mở [Dashboard](http://127.0.0.1:4200), tạo Owner, đăng nhập, vào Devices và chọn Add Device. Chạy `.\scripts\start-agent.ps1` trong một cửa sổ khác và nhập mã. Dùng Ctrl+C để dừng Agent, Web hoặc Server. Dùng `.\scripts\start-db.ps1 -Stop` để dừng container và giữ volume.

### Chạy bộ test đầy đủ

Trong cửa sổ PowerShell dành riêng cho test, dùng một PostgreSQL 16.14 tạm với user/database `jarvis` ở 127.0.0.1:55433. Đặt `JARVIS_TEST_DB_PASSWORD` và `JARVIS_E2E_DB_PASSWORD` từ mật khẩu của instance tạm. Bộ test tự chọn schema riêng. Nếu thiếu `JARVIS_TEST_DB_URL`, nhóm integration PostgreSQL sẽ được đánh dấu skipped.

```powershell
$env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks\ms-21.0.9'
$env:JARVIS_TEST_DB_URL = 'jdbc:postgresql://127.0.0.1:55433/jarvis'
$env:JARVIS_TEST_DB_USER = 'jarvis'
.\mvnw.cmd -B -ntp clean verify
npm.cmd ci --prefix jarvis-web
npm.cmd run build --prefix jarvis-web
npm.cmd ci --prefix tests/e2e
npm.cmd test --prefix tests/e2e
```

Giữ cổng 8080 và 4200 trống trước khi chạy E2E. Đặt `JARVIS_E2E_SCREENSHOTS=1` để ghi ảnh thử nghiệm vào `.local`.

## Giới hạn và Session 02

MVP chạy trên loopback. Rate limit lưu trong bộ nhớ và bắt đầu lại khi Server khởi động. DPAPI gắn với user Windows; nếu chuyển sang user khác hoặc mất profile, cần ghép nối lại. Session 01 chưa tích hợp AI, đọc dữ liệu cá nhân hay điều khiển Windows.

Session 02 nên xác định danh sách capability được phép, kiểm tra quyền trên từng yêu cầu tool và bổ sung audit vòng đời thao tác trước khi mở các tác vụ Windows.
