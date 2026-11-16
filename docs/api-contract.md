# API contract Session 00

## GET /api/v1/health

HTTP 200, `application/json`.

```json
{
  "status": "UP",
  "application": "JARVIS",
  "version": "0.0.1"
}
```

Endpoint cho biết HTTP server đang phản hồi. Trạng thái Database được lấy riêng.

## GET /api/v1/actuator/health/db

Actuator kiểm tra DataSource. Khi PostgreSQL sẵn sàng, endpoint trả HTTP 200 và `{"status":"UP"}`. Khi kiểm tra kết nối thất bại, Actuator trả HTTP 503 với trạng thái `DOWN`. Dashboard hiển thị `UNAVAILABLE` khi không nhận được trạng thái hợp lệ.

## Lỗi HTTP

Spring MVC dùng `application/problem+json` cho các lỗi MVC được hỗ trợ, ví dụ HTTP 405 khi gọi sai phương thức trên Health API. Phản hồi lỗi mặc định loại bỏ stack trace và nội dung exception.

## Session 01 · Setup và phiên Owner

Các request browser đi qua cùng origin với Angular. `GET /api/v1/auth/csrf` trả `{headerName, token}`. Gửi token trong header tương ứng cho mỗi POST/DELETE của browser. Session cookie `JARVIS_SESSION` dùng HttpOnly và SameSite=Strict. Lấy token mới sau login hoặc logout.

| Method và đường dẫn | Quyền | Kết quả |
| --- | --- | --- |
| GET `/api/v1/setup/status` | Loopback | 200, `{configured}` |
| POST `/api/v1/setup/owner` | Loopback + CSRF | 201, `{id, username}`. 409 sau khi setup xong. |
| POST `/api/v1/auth/login` | Loopback + CSRF | 200, `{id, username}` và cookie mới. 401 nếu sai, 429 nếu vượt giới hạn. |
| GET `/api/v1/auth/me` | Owner | 200, `{id, username}` |
| POST `/api/v1/auth/logout` | Owner + CSRF | 204, hủy session |
| POST `/api/v1/devices/pair/start` | Owner + CSRF | 201, `{code, expiresAt}`. Mã cũ chưa dùng bị hủy. |
| POST `/api/v1/agent/pair` | Agent tại loopback | JSON `{code, name}`. 201, `{deviceId, credential}`. 401 nếu mã sai, hết hạn hoặc đã dùng. |
| GET `/api/v1/devices` | Owner | 200, danh sách Device |
| GET `/api/v1/devices/{id}/status` | Owner | 200, một Device. 404 nếu không tìm thấy. |
| DELETE `/api/v1/devices/{id}` | Owner + CSRF | 204, thu hồi credential và đóng kết nối |
| GET `/api/v1/devices/events` | Owner | `text/event-stream`, event `agent.status` mang snapshot danh sách Device |

Setup/login nhận JSON `{username, password}`. Device gồm `id`, `name`, `status` (`ONLINE`, `OFFLINE`, `REVOKED`), `version`, `platform` và `lastHeartbeatAt`. Trường thời gian là ISO 8601. Phiên bản, nền tảng và heartbeat có thể chưa có trước lần kết nối đầu.

## Session 01 · WebSocket Agent

`ws://127.0.0.1:8080/ws/agent` xác thực bằng header `Authorization: Bearer <credential>`. Credential phải còn hiệu lực. Khung văn bản JSON tối đa 4.096 byte.

```json
{"type":"agent.hello","version":"0.0.1","platform":"Windows","capabilities":[]}
{"type":"agent.heartbeat","sequence":1,"sentAt":"2026-11-11T07:00:00Z"}
{"type":"agent.heartbeat_ack","sequence":1,"receivedAt":"2026-11-11T07:00:00Z"}
```

Agent gửi hello trong 8 giây rồi gửi heartbeat mỗi 4 giây. Server yêu cầu sequence tăng trong từng kết nối và ghi thời điểm nhận của Server. Sau 15 giây thiếu heartbeat, Server đóng kết nối. Mã đóng 4001 báo có socket thay thế, 4003 báo thu hồi và 4008 báo timeout. Dashboard nhận `agent.status` qua SSE riêng; socket Agent không cấp quyền xem danh sách thiết bị.


## Session 02 · Tool execution

REST tools dùng phiên Owner hiện có. POST và PUT cần CSRF. `POST /api/v1/tool-requests` cần header `Idempotency-Key` dạng UUID và JSON `{"deviceId":"uuid","toolCode":"open_application","arguments":{"appKey":"notepad"}}`. Gửi lại cùng key và cùng payload trả yêu cầu hiện có. Key đã dùng cho payload khác trả 409. Policy DENY trả Problem Details với trường `code`, ví dụ `AGENT_OFFLINE` hoặc `UNKNOWN_TOOL`.

| Method và đường dẫn | Kết quả |
| --- | --- |
| GET `/api/v1/tools` | Registry gồm schema, risk, enabled, permissions và timeout |
| POST `/api/v1/tool-requests` | 201, yêu cầu `PENDING_APPROVAL` |
| GET `/api/v1/tool-requests/{id}` | Trạng thái, approval và kết quả của một yêu cầu |
| GET `/api/v1/tools/executions` | Tối đa 50 yêu cầu mới nhất, gồm yêu cầu chưa dispatch |
| POST `/api/v1/approvals/{id}/approve` | Đưa yêu cầu vào `QUEUED` nếu approval còn hiệu lực |
| POST `/api/v1/approvals/{id}/deny` | Kết thúc yêu cầu ở `DENIED` |
| GET `/api/v1/devices/{id}/permissions` | Quyền tool trên thiết bị |
| PUT `/api/v1/devices/{id}/permissions/{toolCode}` | Cập nhật quyền bằng `{"allowed":true}` hoặc `{"allowed":false}` |

SSE hiện có ở `GET /api/v1/devices/events` thêm event `tool.status` chứa snapshot lịch sử. Browser lấy snapshot mới sau reconnect. Các bước nhanh có thể hoàn tất giữa hai snapshot.

### WebSocket tool protocol

```json
{"type":"tool.execute","requestId":"uuid","toolCode":"open_application","arguments":{"appKey":"notepad"},"expiresAt":"2026-11-11T08:00:10Z"}
{"type":"tool.accepted","requestId":"uuid"}
{"type":"tool.result","requestId":"uuid","output":{"appKey":"notepad","started":true,"processId":12345},"errorCode":null}
{"type":"tool.cancel","requestId":"uuid"}
```

Server gửi `tool.execute` và `tool.cancel`. Agent gửi `tool.accepted` và `tool.result`. Kết quả lỗi có `output:null` và một `errorCode` đã định nghĩa. PID là PID trả về từ ProcessBuilder; việc cửa sổ xuất hiện được kiểm chứng độc lập trong E2E. Một kết quả muộn sau khi yêu cầu đã kết thúc không thay đổi lịch sử.


## Session 03 · Conversations và Cloud AI

Tất cả endpoint yêu cầu Owner. POST/DELETE cần CSRF. Lượt chat mới yêu cầu `Idempotency-Key` UUID và trả HTTP 202. Reconnect SSE báo revision để Angular tải lại các lượt theo ID.

| Method | API | Dữ liệu |
| --- | --- | --- |
| POST | `/api/v1/conversations` | `{title}`, trả 201 |
| GET | `/api/v1/conversations` | Danh sách hội thoại Owner |
| GET | `/api/v1/conversations/{id}/messages` | Lịch sử nhóm theo lượt gồm input, reply, tool, toolResult và token usage nếu có |
| POST | `/api/v1/conversations/{id}/messages` | `{content, provider?, model?, deviceId?, cloudConsent?}`, trả lượt |
| DELETE | `/api/v1/conversations/{id}` | Xóa hội thoại và tin nhắn, trả 204 |
| GET | `/api/v1/ai/providers/status` | Provider và model mặc định, trạng thái cấu hình và kết quả gọi gần nhất của từng model |
| POST | `/api/v1/ai/turns/{id}/cancel` | Hủy lượt đang chờ hoặc đang xử lý. Approval tool tiếp tục dùng Allow/Deny của Session 02. |

Với `provider=qwen`, chọn `model=qwen-plus-character` hoặc `model=qwen-flash-character` và gửi `cloudConsent=true`. Nếu bỏ qua `model`, Server chọn model mặc định theo cấu hình. Mock dùng `mock-fixed`. Lượt lưu model đã chọn để lịch sử vẫn đọc được sau khi đổi model. `lastCheck` của Cloud chỉ có sau một lượt gọi, gồm thời điểm, HTTP status nếu nhận được, latency, usage nếu có và mã lỗi đã làm sạch. Trạng thái này thuộc tiến trình Server đang chạy.

`chat.status` trên SSE hiện có chỉ mang `{revision}`. Trạng thái AI gồm `QUEUED`, `RUNNING`, `WAITING_TOOL`, `SUCCEEDED`, `FAILED`, `CANCELLED`. `SUCCEEDED` cho lượt chat xác nhận đã ghi phản hồi cuối; xem riêng trạng thái tool, ví dụ `DENIED` hoặc `UNCERTAIN`.

