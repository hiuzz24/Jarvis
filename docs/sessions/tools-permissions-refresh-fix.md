# JARVIS · Sửa vòng lặp tải quyền trên Tools

Windows, ngày 12/11/2026. Kết quả đo bằng Microsoft Edge 157.0.4341.46 có cửa sổ, PostgreSQL tạm và Windows Agent thật. Test dùng profile Edge riêng và tài khoản thử nghiệm.

## Nguyên nhân

Điểm gọi GET permissions duy nhất của Tools nằm ở effect trong constructor của `ToolPanel`. Network của Edge ghi nhận chuỗi `runEffect → main.js:1450:46 → Observable.subscribe → HttpClient/XHR`. Dòng trong bundle development tương ứng với `this.api.permissions(id).subscribe(...)` ở `tool-panel.ts:68` trước khi sửa.

Agent gửi heartbeat mỗi 4 giây. Spring ghi `lastHeartbeatAt`, nên snapshot khác lần trước và SSE phát `agent.status`. `DeviceFeed` đưa mảng mới vào signal, từ đó thay đổi computed `devices()`. Effect đọc trực tiếp `this.devices().find(...).status`, nên Angular đăng ký phụ thuộc vào cả mảng. Giá trị `status` của Agent vẫn là ONLINE. Effect gọi `permissions.set(null)` rồi subscribe GET mới. Trong khi chờ HTTP 200, template gỡ các nhóm công cụ và hiện trạng thái tải. Sau phản hồi, template tạo lại các thẻ.

`ngOnInit` chỉ tải catalog. Router giữ cùng instance Tools suốt 30 giây idle và OwnerLayout chỉ mở một EventSource. Bản đo trước sửa ghi nhận 0 lượt gắn/gỡ Tools và 140 lượt gỡ thẻ công cụ, xác định DOM nhấp nháy bên trong component.

## Bản sửa

- Effect theo dõi ID đã chọn và `permissionRevision`, một giá trị ổn định tính từ tập quyền đang bật trong snapshot thiết bị. Agent heartbeat và PUT giữ nguyên quyền đều giữ nguyên revision. Một thay đổi từ cửa sổ khác cập nhật qua SSE hiện có, kể cả khi trình duyệt nhận snapshot mới sau khi kết nối lại.
- Snapshot cũng mang capabilities từ kết nối Agent. Trạng thái online/offline và công cụ khả dụng cập nhật qua SSE, độc lập với GET quyền. Khi thiết bị hiện tại vẫn có trong danh sách, lựa chọn được giữ qua heartbeat và reconnect.
- Một snapshot quyền gắn với ID thiết bị điều khiển giao diện. Khi quyền cùng thiết bị thay đổi, thẻ và input giữ DOM đang có, nhận dữ liệu mới ngay tại chỗ. PUT cập nhật dòng quyền từ phản hồi và có một GET đối chiếu khi SSE xác nhận revision mới. Nút dùng `aria-disabled` trong lúc PUT để giữ focus và handler chặn gửi lặp.
- Effect hủy HTTP đang chờ trước khi đổi mục tiêu. `takeUntilDestroyed()` dọn HTTP khi rời Tools. `OwnerLayout` tiếp tục giữ một SSE dùng chung cho Tools, Chat và Execution History. Đăng xuất đóng stream.

## Kết quả đo 30 giây idle

| Chỉ số | Trước sửa | Sau sửa |
| --- | ---: | ---: |
| GET permissions lúc mở Tools, trước khi bắt đầu đo idle | 1 | 1 |
| GET permissions trong 30 giây idle | 7, tất cả HTTP 200 | 0 |
| Heartbeat nhận trong 30 giây | 7 | 8 |
| Tổng kết nối SSE mở / đóng từ đăng nhập đến hết lượt đo | 1 / 0 | 1 / 0 |
| Mount Tools khi mở trang | 1 | 1 |
| Mount / unmount Tools trong 30 giây idle | 0 / 0 | 0 / 0 |
| Thẻ công cụ bị gỡ trong 30 giây idle | 140 | 0 |
| Layout shift ngoài tương tác, từ PerformanceObserver | 12 | 0 |
| Tổng điểm của các layout shift đã đếm | 7,819 | 0 |
| Trace Performance, số sự kiện Layout / LayoutShift | 15 / 14 | 0 / 0 |

Mốc idle bắt đầu sau khi GET đầu đã xong và các thẻ đã hiển thị. Sau sửa, Edge ghi nhận 0 sự kiện cuộn, vị trí khoảng 3.129 px giữ nguyên và input giữ đúng node, focus và nội dung. Bài kiểm tra cũng xác nhận focus trên nút khi bật quyền và giữ nguyên thẻ, focus, cuộn và giá trị form khi nhận thay đổi quyền từ một lời gọi API riêng.

## Hồi quy

**PASS trên Edge thực tế.**

| Kiểm thử | Kết quả |
| --- | --- |
| Đổi giữa hai Agent Windows | 1 GET tới đúng ID, lựa chọn trên màn hình khớp dữ liệu |
| Agent dừng rồi kết nối lại | OFFLINE → ONLINE, công cụ khả dụng trở lại, 0 GET permissions |
| Bật/tắt quyền và PUT từ lời gọi API riêng | 3 thay đổi, 3 GET đối chiếu. PUT giữ nguyên giá trị tạo 0 GET |
| 10 vòng Chat → Tools | 10 mount, 10 unmount, 10 GET lúc vào Tools, tổng 1 EventSource trong phiên Owner |
| Đăng xuất | Edge đóng EventSource duy nhất |
| Approval và Execution History | Deny hiển thị DENIED, Allow chạy System Metrics trên Agent và lịch sử nhận SUCCEEDED qua SSE |
| Angular production | PASS, bundle `main-5WHX6HEW.js` |
| Maven `clean verify` | PASS, 44 bài qua, 0 lỗi, 0 bỏ qua. Dùng PostgreSQL tạm và JDK 21 |
| Session 01, 02, 03, 05 | Các script E2E Windows PASS. Session 01 gồm restart Server và resync SSE. Session 02–03 gồm Notepad thật và Approval. Session 05 gồm audio, file, metrics, trình duyệt Edge và bảy câu lệnh Chat |
| Hồi quy Wake Word | PASS với native Sherpa, hai WAV tổng hợp và popup Windows dùng fixture |

Bộ hồi quy Qwen dùng kiểm thử tích hợp và provider giả lập. Lượt sửa này không gọi Alibaba Cloud. Chrome không có trên máy thử Session 05, browser automation được xác minh bằng Edge. Wake Word không được thử lại bằng microphone thật.

## File đã sửa

- Backend metadata thiết bị trong `DeviceStore.java`, `DeviceStatus.java` và `AgentConnections.java`.
- Frontend `core/models/device.ts`, `features/tools/tool-panel.ts` và `features/tools/tool-panel.html`.
- Thêm bài đo và hồi quy `tests/e2e/tools-permissions-refresh.cjs` bằng harness Windows hiện có. Đặt `JAVA_HOME` tới JDK 21 và cấu hình `JARVIS_E2E_DB_PORT` cùng `JARVIS_E2E_DB_PASSWORD` cho PostgreSQL thử nghiệm trước khi chạy `node .\tests\e2e\tools-permissions-refresh.cjs` từ thư mục gốc. Dùng `--baseline` với mã và Server trước sửa để thu số đo đối chứng. Bài đo thu Network và Performance qua Chrome DevTools Protocol của Edge.

Thay đổi backend giới hạn ở metadata đọc của API thiết bị. Toàn bộ ghi dữ liệu thử nghiệm diễn ra trên PostgreSQL tạm.

## Áp dụng cho phiên đang chạy

Mã Angular đã được cập nhật. Spring Boot đang phục vụ ở cổng 8080 khi bàn giao. Server JAR đã kiểm thử nằm ở `.local/tools-permissions-refresh/jarvis-server-0.0.1.jar`. Cần nạp JAR này để phiên đang dùng nhận metadata quyền và khả năng công cụ qua SSE.

Nhấn Ctrl+C trong cửa sổ **JARVIS - Server**, rồi chạy từ thư mục gốc dự án.

```powershell
Copy-Item -LiteralPath .\.local\tools-permissions-refresh\jarvis-server-0.0.1.jar -Destination .\jarvis-server\target\jarvis-server-0.0.1.jar -Force
.\scripts\start-server.ps1
```

Nếu phiên trước bật Qwen bằng `-Cloud`, khởi động Server với cùng tham số và nguồn cấu hình key đang dùng. Khi Server báo sẵn sàng, tải lại Tools trong Edge. Với toàn bộ stack đã dừng, sau khi chép JAR có thể dùng `.\scripts\start-dev.ps1` và giữ các tham số cấu hình đã dùng. Bản Server trước sửa có sẵn trong `.local/session-05`.
