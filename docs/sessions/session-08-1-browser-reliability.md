# Session 08.1 · Browser và Agent reliability

Ngày 13/11/2026. **PARTIAL.** Edge resolver, định tuyến “tra Java”, mở đúng trình duyệt và Trusted Scope đã qua kiểm thử Windows. Chưa xác minh phát YouTube và chưa chứng minh giảm thời gian nạp catalog đầu.

## Runtime ban đầu

Server và Agent hiện hành là 0.0.1, khớp gói Session 08. Flyway V1–V9 đã áp dụng, Agent có heartbeat trong 15 giây và chín browser/media tools được bật trong Registry. Workspace không có Git. Các tệp trước sửa được giữ trong snapshot để đối chiếu và phục hồi.

| JAR hiện hành | SHA-256 |
| --- | --- |
| Server | `AF1B914BF02A7E8284F0AB8FA1AC2EC3B80EA8388B431E859CADAC167E610649` |
| Agent | `AEA10D308B11332FFCE645C15445E174CEDE107C0E5FED3C6977D8CA3FB7339A` |

## Nguyên nhân và bản sửa

- Catalog cũ có Edge Stable ở `Microsoft\Edge\Application\msedge.exe` từ App Paths và `Application\157.0.4341.46\msedge.exe` từ installed registration. Cả hai hợp lệ, được ký bởi Microsoft Corporation và có fingerprint `3e2c8557b5ca4d78868d3089346146ceab94f198ce3d58526ce8f6c8d4b4167c`. WebView2 là bản ghi thứ ba và không phải ứng viên. Resolver cũ đếm hai mục Stable thành hai bản cài.
- Resolver mới gộp alias phiên bản khi cùng cây cài đặt, publisher và SHA-256. Edge Stable được ưu tiên hơn channel thử nghiệm. Hai bản Stable khác cây hoặc khác hash vẫn bị coi là mơ hồ. Lỗi phân biệt thiếu cài đặt, sai danh tính, mơ hồ, offline và timeout. Agent rehash dưới khóa chống ghi/xóa lúc mở. Discovery tái sử dụng kết quả kiểm chữ ký và digest trong một lần quét. Snapshot vẫn có TTL 5 phút và hỗ trợ refresh chủ động.
- “Tra Java” không phải action token trong parser cũ, khiến cả cụm sau YouTube đi vào lỗi kế hoạch chung. Parser mới nhận tra, tìm và tìm kiếm khi có ngữ cảnh YouTube. Câu “Tìm Java và Kotlin trên YouTube” giữ nguyên truy vấn. Lỗi chưa rõ ý định, schema, tham số, dependency và số bước được phân loại riêng.
- Session 08 mở trang YouTube ban đầu trong context tắt JavaScript, nên HTTP 200 có thể chỉ chứa skeleton. Browser thường được dùng khi mở trang chủ YouTube bằng một browser chỉ định. Tool xác minh gửi URL cố định qua process đã xác thực, với PID riêng trong kết quả. Mức xác minh này không bao gồm nội dung trang của profile cá nhân. Tác vụ nhiều bước dùng context managed với JavaScript giới hạn riêng cho YouTube và kiểm tra ô tìm kiếm hoặc liên kết video hiện hữu. Browser managed vẫn qua proxy, sandbox và chặn service worker, download, popup và WebSocket.
- Allow Once giữ nguyên. Owner có thể cấp phạm vi chính xác cho browser family, application ID, fingerprint, URL và chế độ normal. Dùng endpoint quyền hiện có với `mode: TRUSTED_SCOPE` và `scope` bằng arguments của bước mở YouTube normal đã xác minh. Đổi browser, đổi hash, chuyển managed hoặc phát video không dùng lại phạm vi này. `ALWAYS_ASK` thu hồi quyền. Chế độ `BLOCKED` vẫn chặn. Khi chưa có phạm vi, hệ thống giữ Approval của mỗi tool.
- Agent chỉ ghi xác nhận phát khi media time tăng ít nhất 250 ms và trình phát không pause, ended hoặc ở trạng thái quảng cáo. Diagnostics ghi trạng thái media, giai đoạn timeout và lỗi proxy, không ghi URL chứa token hay cookies. 

## Độ trễ và bằng chứng Windows

Đo trên cùng máy với PostgreSQL thử. Số liệu API bao gồm polling của bài E2E và phê duyệt ngay bằng API nếu cần. Các lượt chạy có mức tải khác nhau. Không dùng các mẫu này để ước lượng P95.

| Giai đoạn | Session 08 | Session 08.1 |
| --- | --- | --- |
| Nạp catalog lần đầu | 44.344 ms, 1 mẫu có đo | 64.643 ms, 1 mẫu khi các regression khác đang chạy |
| Edge với catalog đã nạp | 334 và 671 ms, đều BROWSER_NOT_RESOLVED | 1.735, 2.476 và 3.840 ms, median 2.476 ms, cả ba thành công theo Trusted Scope |
| Parse / resolve Edge trên catalog có sẵn | Chưa tách số đo | 1–2 ms / 0–1 ms trên ba lượt Trusted |
| Planning / policy và tạo yêu cầu | Chưa tách số đo | 52–84 ms / 67–170 ms trên ba lượt Trusted |
| Gửi socket Agent | Chưa tách số đo | 9–39 ms trên ba lượt Trusted, chưa gồm thời gian đợi worker |
| Kiểm danh tính và yêu cầu Windows mở Edge | Không mở được | 66–141 ms trên ba lượt Trusted |
| Brave mở YouTube | 4.178 và 5.427 ms, managed với HTTP 200 | 1.177 ms từ Server, mode normal, 28 ms ở Agent và PID 38116. Hai chế độ có mức xác minh khác nhau |
| Edge managed và tìm Java | 288 và 338 ms, đều TASK_PLAN_INVALID | 18.951 ms từ Server, hai bước thành công. Khởi chạy và kiểm identity 7.364 ms, navigation 3.465 ms, kiểm readiness 132 ms. Bước tìm trả video thật `xTtL8E4LzTQ` |
| Edge mặc định và readiness YouTube | HTTP 200 khi JavaScript bị tắt | Navigation 7.630 ms, kiểm readiness 45 ms sau DOM. Ô tìm kiếm hoặc liên kết hiển thị được kiểm tra |

Trong dữ liệu hiện hành, lỗi Edge mất 38.936 ms khi catalog chưa sẵn sàng. Lượt Brave đã lưu mất 9.458 ms từ tạo yêu cầu đến dispatch, và 3.874 ms từ dispatch đến kết quả. Quét catalog lạnh vẫn là chi phí lớn. Số liệu chỉ xác nhận ba lượt Edge dùng catalog có sẵn thành công; chưa chứng minh discovery lạnh nhanh hơn. Trên managed, khởi chạy Chromium và điều hướng là hai chi phí chính trong lượt Edge có đo.

| Hạng mục | Kết quả |
| --- | --- |
| Edge Stable, WebView2, aliases | **PASS.** Chọn đúng App Paths Stable trên máy thật. Unit test bao phủ Beta, alias cùng digest, khác digest, nhiều cây cài đặt và bản ghi stale. Chưa gỡ/cài browser thật để thử. |
| Approval và SSE | **PASS.** Allow Once, gửi lại cùng ID, ba lượt Trusted, scope không chuyển sang Brave hay managed, restart giữ quyền, revoke trở lại Approval và Deny. Nhận task status trên SSE hiện hành. |
| Skeleton và so sánh trình duyệt | **PARTIAL.** Nguyên nhân JavaScript tắt trong code cũ đã xác định. Managed Edge qua kiểm tra readiness và tìm được video. Brave normal có PID, chưa kiểm tra DOM profile cá nhân. Chưa đo đủ bốn chế độ hoặc thu console/shields diagnostics. |
| Playback | **PARTIAL.** YouTube trả video thật `RU-i523fflU`. Bước play không được xác minh, log ghi `PLAY_PROGRESS TargetClosedError` và `DNS_UnknownHostException`. Hai dấu hiệu chưa đủ để kết luận DNS gây đóng trang. Task báo thành công một phần. Pause/Resume thật **NOT VERIFIED**. |
| Baseline và build | **PASS.** Baseline Maven clean verify. Bản mới có 51 bài Server và 14 bài Agent qua, 2 bài Wake Word tùy chọn bỏ qua. Angular production build PASS. |
| Qwen Chat và TTS | **PASS.** Một lượt Chat HTTP 200, 861 ms, 112/37 token. Một lượt TTS trên Agent hoàn tất, 35/130 token. Replay/Stop dùng cache. |
| Permissions idle | **PASS.** Edge 30 giây, 8 heartbeat, 0 GET permissions, 1 SSE, 0 layout shift, giữ focus, nội dung và scroll. |
| Phần chưa chạy đủ | **NOT VERIFIED.** Toàn bộ Session 06/08 E2E cũ, cache expiry trong Windows, hủy giữa navigation và ma trận slow network. Không có bằng chứng người nghe xác nhận âm thanh hoặc browser normal đã render trang. |

## Bàn giao và rollback

Hai JAR ở `D:\jarvis\.local\session-08-1`. Tệp `changed-files.txt`, `source-before` và `evidence` cạnh các JAR liệt kê thay đổi, snapshot và log kiểm thử. Angular Agora không có tệp nguồn nào bị sửa. Flyway V10 chỉ mở rộng schema của tool hiện có. V1–V9 giữ nguyên. Server nhận Agent Session 08 qua capability cũ và chỉ gửi mode mới cho Agent công bố `browser_modes_v10`.

Sao lưu database trước khi nâng cấp. Dừng Server và Agent hiện hành, giữ bản sao hai JAR. Chép Server mới vào đường dẫn JAR mặc định, khởi động với cấu hình hiện có và kiểm tra Flyway V10, sau đó cài Agent.

```powershell
.\scripts\start-agent.ps1 -InstallJar .\.local\session-08-1\jarvis-agent-0.0.1.jar
```

Kiểm tra Agent ONLINE, lệnh Edge và task tìm Java. Để rollback đồng bộ, dừng hai tiến trình rồi khôi phục hai JAR và backup database trước V10. Không dùng Flyway repair để bỏ dấu migration. Nếu database có dữ liệu mới sau nâng cấp, xuất và đối chiếu dữ liệu trước khi phục hồi backup.
