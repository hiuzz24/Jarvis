# Session 08.2 · Khởi động, discovery và YouTube

**PARTIAL.** Xem bảng nghiệm thu và log trong `D:\jarvis\.local\session-08-2\evidence`.

## Khởi động và cập nhật

Chạy trong `D:\jarvis`:

```powershell
.\jarvis.cmd
```

Launcher dùng `start-dev.ps1` và các script Server, Agent, Web, Docker hiện có. Execution Policy chỉ áp dụng cho tiến trình PowerShell của launcher. JDK 21 được chọn cho tiến trình chạy JAR. Các cửa sổ component tiếp tục chạy khi đóng terminal launcher. Lệnh `-NoBrowser` dùng khi kiểm thử. Launcher chỉ mở URL qua trình duyệt mặc định sau khi sẵn sàng và lưu dấu theo phiên Angular để tránh mở thêm tab khi chạy lại. Nếu đã tự đóng tab, mở lại `http://127.0.0.1:4200`.

Launcher xác minh tiến trình giữ cổng bằng command line, kiểm tra health Server và DB, đối chiếu socket Agent loopback với heartbeat đã xác thực tiến lên trong database, rồi kiểm tra Angular và proxy. Qwen hiển thị cấu hình dự kiến của lần khởi chạy và Settings cho trạng thái provider thực tế. Voice Response lấy tùy chọn của thiết bị gửi heartbeat gần nhất. Lệnh quản lý database Compose cục bộ đã tồn tại. Dùng hướng dẫn cài đặt và pairing trong README nếu chạy lần đầu. Khi cần dừng, thoát Agent ở khay Windows rồi nhấn Ctrl+C ở cửa sổ Web và Server. Có thể dừng riêng PostgreSQL bằng `scripts\start-db.ps1 -Stop` theo README.

Launcher chọn manifest hợp lệ có số thứ tự cao nhất. `release.json` ràng buộc SHA-256 của hai JAR, phiên bản Flyway tối thiểu và đích, cùng capability của gói. SHA-256 xác minh bản sao và phát hiện tệp thay đổi so với manifest do người bàn giao tạo. Giữ quyền ghi thư mục staged và runtime cho người đáng tin cậy. Các bản cũ thiếu manifest có thể dùng quy trình thủ công trong báo cáo của phiên tương ứng.

Khi chọn cập nhật, launcher tạo `pg_dump -Fc`, kiểm tra bảng Flyway trong mục lục, đọc toàn bộ archive bằng `pg_restore` và so SHA-256 trước/sau khi chép. Bản sao hai JAR và database nằm trong `.local\runtime\backup-*`. Sau khi thay Server, launcher chờ health và kiểm tra Flyway rồi mới cài Agent. Launcher ghi active release sau khi Agent kết nối và Angular hoạt động. Các cửa sổ giữ console đầy đủ. Nhật ký launcher giữ 20 lượt và chỉ ghi mốc kiểm tra cùng thông báo đã chọn lọc.

### Khôi phục khi cập nhật lỗi

Nếu schema giữ nguyên và hai JAR cũ tương thích, launcher thử khôi phục JAR từ bản sao rồi trả lỗi để Owner kiểm tra. Khi migration đổi schema hoặc tình trạng chưa rõ, `update-pending.txt` giữ đường dẫn bản sao và chặn lần chạy tiếp. Xem log, xác minh Flyway, kiểm tra SHA-256 và ưu tiên hoàn tất cập nhật bằng đúng cặp JAR staged. Nếu cần quay về V9 sau khi đã áp V10, phục hồi archive vào database riêng để kiểm tra, đối chiếu dữ liệu mới, rồi quyết định phương án chuyển dữ liệu với Owner. Khi cặp JAR/schema đã được xác minh tương thích, lưu dấu cập nhật dang dở vào hồ sơ khôi phục và chạy lại launcher. Không chạy Flyway repair để bỏ dấu lỗi migration.

## Baseline và discovery

Runtime tại thời điểm audit dùng PostgreSQL 16.14 ở cổng 55432, Flyway V1–V9 thành công, Server 8081 và Angular 4200. Hai JAR thực tế:

| Artifact | SHA-256 |
| --- | --- |
| `D:\jarvis\jarvis-server\target\jarvis-server-0.0.1.jar` | `AF1B914BF02A7E8284F0AB8FA1AC2EC3B80EA8388B431E859CADAC167E610649` |
| `D:\jarvis\jarvis-agent\target\jarvis-agent-0.0.1.jar` | `AEA10D308B11332FFCE645C15445E174CEDE107C0E5FED3C6977D8CA3FB7339A` |

Trước đây AgentTasks chờ ApplicationCatalog quét toàn bộ. Windows kiểm tra Authenticode, metadata và manifest của các executable. Java xác minh đường dẫn, tính SHA-256, loại trùng và lấy icon. Snapshot Server nằm trong bộ nhớ theo kết nối. Catalog không có bước persist DB. Baseline Maven PASS và Windows E2E Session 08.1 đo lại full scan 31,076 giây. Session 08.1 từng ghi 64,643 giây khi chạy đồng thời nhiều bài kiểm thử.

08.2 thêm capability `browser_catalog_v1` và nhánh đọc App Paths cùng Installed Registrations, chỉ xác minh executable của Edge, Brave, Chrome và Firefox. Bỏ icon cho nhánh trình duyệt. Snapshot trình duyệt độc lập, hết hạn sau 60 giây. Manual refresh toàn bộ vẫn hoạt động. Nếu nhánh nhanh không chọn được ứng viên xác minh duy nhất, Server quay lại catalog đầy đủ. Agent cũ dùng luồng đầy đủ. Nhánh nhanh giữ Authenticode, publisher, SHA-256, Owner, Policy và kiểm tra lại fingerprint khi giữ khóa đọc lúc launch. Khởi động và Chat không đợi full scan. Cache bền vững và phát hiện cài đặt theo sự kiện được để lại. Đề xuất ngân sách cold Edge dưới 8 giây, warm median dưới 3 giây trên máy này. Số mẫu hiện tại chưa đủ cho P95.

| Phép đo | Session 08.1 đo lại | Session 08.2 |
| --- | --- | --- |
| Catalog đầy đủ | 31,076 s | 51,978 s trong lượt chạy đồng thời |
| Lệnh Edge cold, các lượt riêng có Approval | 30,160 / 22,474 / 21,733 s, median 22,474 s | 3,151 / 3,687 / 2,800 s, median 3,151 s. Lượt Windows E2E đầy đủ 5,707 s |
| Edge warm, median 3 lượt | 2,011 s | 1,524 s |
| Edge tìm Java, có Approval | 17,258 s | 11,727 s |
| Brave mở thường, có Approval | 1,757 s | 1,425 s |

Khi đo full scan mới, Start Menu lấy 131 ứng viên trong 952 ms. Registry lấy 82 trong 176 ms. AUMID lấy 55 trong 7.756 ms. Kiểm tra 137 executable riêng theo chữ ký mất 27.409 ms trong 28.384 ms của bước kiểm tra PowerShell. Kiểm tra tồn tại chiếm 62 ms. Nhánh browser có sáu ứng viên và ba fingerprint, tổng phía Agent đo 2.631, 2.249 và 1.457 ms. Chữ ký là chi phí lớn nhất trong mẫu full scan.

## YouTube

Giữ Playwright Java 1.60.0, Chromium sandbox và proxy HTTPS CONNECT kiểm tra IP công khai. Proxy ghi host được phép và loại lỗi, không ghi URL truy vấn. Agent thêm ID phiên/tab cùng lifecycle, log request thất bại, media ready/network/paused/ended/error/time và dấu `PLAY_REQUESTED`. Server giữ ID task và bước. Play/Resume đòi thời gian phát tiến ít nhất 250 ms, media có dữ liệu và không đang hiển thị quảng cáo. Các trạng thái tạm dừng, tiếp tục, hết hạn và target đóng được phân biệt. Khi playback lỗi, kết quả tìm kiếm đã xác minh giữ URL để Owner tự mở trong trình duyệt thường. Agent không tự mở video ngoài scope đã duyệt.

Lượt Windows tìm thấy video `c5cC2r_P-hc`, rồi trả `PLAYBACK_TIMEOUT`. Media còn sống, `ready=0`, `network=2`, `paused=false`, `time=0`, có source. Proxy ghi lỗi DNS trên các host media `rr4---sn-q4flrnle.googlevideo.com` và `rr2---sn-t0a7ln7d.googlevideo.com` trong phiên tìm kiếm trước đó. Windows DNS trả tên không tồn tại khi tra lại. Lượt media không tái hiện lỗi đóng target, nên nguyên nhân của `TargetClosedError` cũ vẫn chưa xác định. Play, Pause và Resume video thật chưa PASS.

- [Playwright Java Page lifecycle](https://playwright.dev/java/docs/api/class-page)
- [Playwright Java network events](https://playwright.dev/java/docs/network)

## Nghiệm thu và phạm vi

- **PASS** Startup lạnh trên Windows dùng stack thử riêng. Database 5,9 s, Server 22,8 s, Agent 31,2 s, Web 40,7 s tính từ khi launcher bắt đầu. Lượt cold trước đó mất 53,4 s.
- **PASS** Chạy lại launcher với stack warm giữ nguyên PID, 5,8 s. Hash sai bị từ chối. Cancel và Skip giữ nguyên PID và hai JAR. Bản thử đã cập nhật V9 → V10 sau khi kiểm tra archive và hai JAR ở mốc 5,4 s. Server ONLINE 18,0 s, Agent ONLINE 27,5 s, Web ONLINE 28,7 s. SHA-256 hai JAR và DPAPI được đối chiếu trong bài thử.
- **PASS** Maven clean verify. 51 bài Server, 14 bài Agent chạy thành công, hai bài Wake Word tùy chọn bỏ qua.
- **PASS** Angular production build. Source Angular Agora nằm ngoài phạm vi chỉnh sửa.
- **PASS** Qwen Chat HTTP 200, 1.052 ms. TTS hoàn tất một lần, Replay dùng cache, Stop chuyển STOPPED. Không thay đổi Qwen, DPAPI hay schema migration của phiên trước.
- **PASS** Edge/Brave mở thường, tìm video thật bằng Edge, Trusted Scope ở ba lượt warm. Kết quả cụ thể nằm trong `windows.log`.
- **PASS** Edge Permissions 30 giây idle, 7 heartbeat, 0 GET permissions, 1 SSE và 0 layout shift. Giữ nguyên focus, giá trị nhập và cuộn.
- **NOT VERIFIED** Các kịch bản Docker Engine tắt, browser mở bằng trình duyệt mặc định trong phiên Owner, và toàn bộ ma trận lỗi deployment. Các bài kiểm thử dùng cổng riêng và `-NoBrowser` khi thử launcher.

Hai artifact staged và SHA-256:

| Artifact | SHA-256 |
| --- | --- |
| `D:\jarvis\.local\session-08-2\jarvis-server-0.0.1.jar` | `21F217970674526F4D152DB997905724B775C5CF84695661D186F2F254577504` |
| `D:\jarvis\.local\session-08-2\jarvis-agent-0.0.1.jar` | `39F3D885B9D20B19C15B5C6331FC12DD2B680E0E16D00CF1C924ED10156CC398` |

Danh sách chính xác các tệp thay đổi nằm ở `changed-files.txt`. Source trước khi sửa nằm ở `source-before`. Gói staged gồm hai JAR và `release.json`. Phiên Owner chỉ được nâng cấp khi chọn cập nhật trong launcher.

