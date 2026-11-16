# Kiến trúc Session 00

```text
Browser :4200
  Angular Dashboard ── /api/** qua Angular dev proxy ── Spring Boot :8080
                                                             │
                                                       JPA / Flyway
                                                             │
                                                        PostgreSQL

Desktop Agent ── Maven dependency ── Shared
```

`jarvis-server` là modular monolith. Mã HTTP của Session 00 nằm trong feature `health`. Spring Boot quản lý DataSource, JPA, Flyway và Actuator. Angular gọi HTTP cùng origin qua dev proxy.

`jarvis-agent` là tiến trình Java chạy riêng. Agent nhận diện hệ điều hành từ JVM và dùng `AgentStatus` trong `jarvis-shared` để ghi trạng thái. Agent thoát khi khởi tạo xong. Các package connection, protocol, tools và security định vị phần triển khai ở các session sau.

AI, WebSocket, giao thức trao đổi với Agent và thao tác Windows nằm ngoài phạm vi Session 00.

## Session 01

Angular tải Setup hoặc Login trước khi vào Dashboard và Devices. REST browser dùng Spring Security, session JDBC và CSRF. SSE gửi snapshot đầy đủ lúc kết nối, sau đó gửi khi dữ liệu thay đổi. Khi SSE mất kết nối, Dashboard hiển thị trạng thái chưa xác định cho đến snapshot mới.

Agent gọi API pairing qua loopback và lưu credential bằng Windows DPAPI theo user Windows. Agent kết nối raw WebSocket với credential trong header và duy trì heartbeat. Server lấy định danh từ credential đã xác thực, theo dõi socket hiện hành trong bộ nhớ và ghi heartbeat vào PostgreSQL. Flyway quản lý schema của domain và Spring Session.


## Session 02

Owner chọn tool và thiết bị qua Angular. Tool Policy kiểm tra registry, schema, ownership, kết nối và quyền thiết bị. Approval ghi quyết định một lần trong transaction; dispatcher claim yêu cầu bền vững trước khi gửi và kiểm tra lại policy với khóa thiết bị. Agent kiểm tra allowlist cục bộ trước khi gửi ACK và khởi tạo Notepad. Lịch sử kết hợp request, approval, execution và audit; SSE hiện có gửi trạng thái cho Angular.

Sau dispatch, khi timeout, mất kết nối hoặc Server restart trước khi nhận kết quả, trạng thái kết thúc là `UNCERTAIN`. Dispatcher không đưa request này trở lại hàng đợi. Cancel chỉ có thể ngăn Agent bắt đầu một job chưa chạy.


## Session 03

Chat REST lưu lượt trong PostgreSQL trước khi worker xử lý. Mock dùng phản hồi cố định. Qwen Cloud dùng HTTPS Chat Completions của Alibaba Model Studio khi được cấu hình và Owner xác nhận gửi văn bản. Provider chỉ trả văn bản, usage hoặc đề xuất; backend kiểm tra đề xuất qua Tool Registry, Policy và Approval hiện có. Lượt đã dispatch được đối soát từ Tool History để tạo phản hồi dựa trên kết quả Agent. Angular tải lại lịch sử sau SSE revision.

