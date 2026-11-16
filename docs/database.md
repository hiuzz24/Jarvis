# PostgreSQL

Compose sử dụng PostgreSQL 16.14. Container tạo database `jarvis`, lưu dữ liệu trong volume `jarvis-postgres` và kiểm tra sẵn sàng bằng `pg_isready`. Cổng host chỉ bind trên `127.0.0.1`. Mẫu cấu hình dùng cổng 55432, cấu hình mặc định khi bỏ trống là 5432.

Cấu hình ứng dụng lấy `POSTGRES_HOST` mặc định `127.0.0.1`, `POSTGRES_PORT` mặc định `5432`, `POSTGRES_USER` mặc định `jarvis` và `POSTGRES_PASSWORD` bắt buộc. Đặt giá trị cục bộ trong `infra/.env` hoặc biến môi trường của tiến trình.

Flyway chạy khi Server khởi động. Migration `V1__create_app_metadata.sql` tạo bảng `app_metadata` và ghi `schema_baseline = 1`. Hibernate dùng chế độ `validate`. Flyway quản lý thay đổi schema.

```sql
SELECT installed_rank, version, description, success
FROM flyway_schema_history
ORDER BY installed_rank;

SELECT metadata_key, metadata_value FROM app_metadata;
```

PostgreSQL chỉ dùng thông tin khởi tạo Compose khi volume còn trống. Khi đổi mật khẩu trên một volume đã có dữ liệu, cập nhật mật khẩu role trong PostgreSQL và cấu hình ứng dụng cùng lúc.

Server dùng UTC cho JVM và phiên JDBC. PostgreSQL trong container cần mã múi giờ hợp lệ khi mở kết nối.

## Session 01 · Flyway V2

`V2__auth_devices_and_sessions.sql` thêm các bảng sau vào schema hiện tại. Lịch sử Flyway và `app_metadata` của V1 tiếp tục được sử dụng.

| Bảng | Quan hệ và ràng buộc |
| --- | --- |
| `users` | UUID PK, username unique, cờ singleton unique và CHECK bảo đảm đúng một vị trí Owner |
| `devices` | UUID PK, FK Owner, hash credential unique, thời điểm heartbeat và thu hồi |
| `device_pairing_codes` | UUID PK, FK Owner, SHA-256 unique, thời hạn và thời điểm dùng/hủy |
| `audit_events` | UUID PK, FK Owner và Device tùy sự kiện, loại sự kiện và thời điểm |
| `spring_session`, `spring_session_attributes` | Schema chuẩn Spring Session JDBC, lưu phiên Owner phía server và duy trì qua khởi động lại |

Mã ghép nối chỉ được dùng khi thao tác `UPDATE ... RETURNING` claim thành công. Claim, tạo thiết bị và audit cùng transaction. Khi thu hồi, bản ghi thiết bị được giữ cho lịch sử và hash credential bị xóa.


## Session 02 · Flyway V3

V3 thêm `tools`, `tool_permissions`, `tool_requests`, `approvals` và `tool_executions`. Permission unique theo device/tool. Request unique theo Owner/idempotency key. Approval và execution mỗi bảng tối đa một hàng trên request. Trigger PostgreSQL khóa định danh và tham số request, đồng thời kiểm tra transition. `audit_events.tool_request_id` liên kết quyết định và kết quả với request, người dùng và thiết bị. Dữ liệu V1/V2 được giữ trên volume hiện có.


## Session 03 · Flyway V4

V4 thêm `conversations`, `ai_requests`, `messages`, `ai_usage` và `users.chat_revision`. Mỗi yêu cầu có UUID, idempotency key unique theo hội thoại và tối đa một tool request liên kết. FK kép của message kiểm tra message và request cùng hội thoại. Khi Owner xóa hội thoại, PostgreSQL xóa nội dung và liên kết chat. Tool History vẫn dùng các bảng Session 02. Usage lưu số token, model và thời điểm để giữ quota khi xóa chat; request ID được xóa khỏi bản ghi usage.

