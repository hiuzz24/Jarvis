# NEXA Desktop Assistant

NEXA là ứng dụng Windows dùng Tauri/Rust, Java Server/Agent và PostgreSQL. Bản web độc lập đã được ngừng; giao diện Angular trong `jarvis-web` là mã giao diện dùng để đóng gói app, vẫn cần giữ.

## Mở ứng dụng

Chạy `nexa.cmd` hoặc `jarvis.cmd` trong thư mục dự án để mở bản desktop tại `.local/desktop-argon-installed/JARVIS.exe`. Ứng dụng tự khởi động backend qua `scripts/start-dev.ps1 -Desktop -NoBrowser`; launcher không mở trình duyệt hoặc Angular dev server.

Server và gateway HTTP nội bộ vẫn cần cho app, xác thực, Approval và Agent. Ngừng bản web không có nghĩa gỡ backend hoặc nới kiểm quyền.

## Phát triển và đóng gói

Cần Windows, PowerShell, JDK 21, Node.js 24/npm, Rust/MSVC và PostgreSQL theo cấu hình hiện có. Giữ database, credential Agent được DPAPI bảo vệ và cấu hình riêng tư.

```powershell
npm.cmd ci --prefix jarvis-web
npm.cmd run build --prefix jarvis-web
```

Build frontend tạo tài nguyên để desktop đóng gói. Không còn `npm start`, Angular `serve` hoặc `scripts/start-web.ps1`. Fixture orb native vẫn có thể chạy bằng `jarvis-web/preview-orb.ps1`.

Build, kiểm hồi quy và cài đặt theo [AGENTS.md](AGENTS.md), [kiến trúc hiện hành](docs/architecture/nexa-event-driven-desktop-agent.md) và manifest phát hành đã rà soát. Không tự cài staged release lúc mở app.

## Kiểm tra và khôi phục

Kiểm health backend theo cổng cấu hình trong `scripts/common.ps1`. Không còn bước kiểm qua cổng web dev 4210. Cập nhật/khôi phục cần giữ hash guard, backup database, source và credential theo quy trình hiện hành; không sửa manifest để bỏ kiểm.

Dùng Exit trong tray để thoát app. Chỉ dừng Server/Agent/database theo quy trình vận hành khi cần; không xóa database volume để giải phóng dung lượng.

Lưu ý bảo trì: JAR lịch sử có thể dùng chung dữ liệu qua hardlink; đọc [quy tắc backup bất biến](.local/cleanup-desktop-only-20261221/ARCHIVE-STORAGE.md) trước khi sửa artifact cũ.

Các mục bên dưới giữ làm tài liệu chức năng/lịch sử; đường chạy web độc lập trong tài liệu session cũ không còn là hướng dẫn khởi động hiện hành.

- [Kiến trúc](docs/architecture.md)
- [Database](docs/database.md)
- [API contract](docs/api-contract.md)
- [Báo cáo Session 00](docs/sessions/session-00.md)
- [Báo cáo Session 01](docs/sessions/session-01.md)

## Mở Notepad qua NEXA

Sau khi Agent trực tuyến, mở **Công cụ**, chọn thiết bị và bấm **Bật quyền** ở **Mở ứng dụng**. Chọn **Mở Notepad**, rồi **Cho phép** hoặc **Từ chối** trong hộp thoại xác nhận. Dashboard cũng nhận chính xác `Mở Notepad` hoặc `Open Notepad` ở ô **Lệnh nhanh**. Xem **Lịch sử thực thi** để đối chiếu quyết định, kết quả và mã tiến trình do Windows cấp. Với kết quả chưa xác định, kiểm tra Notepad trước khi tạo yêu cầu mới.

- [Báo cáo Session 02](docs/sessions/session-02.md)


## Session 05 · Tools Windows và Browser

Trong **Công cụ**, chọn Agent trực tuyến rồi cấp quyền cho công cụ cần dùng. Các nhóm **Ứng dụng**, **Hệ thống và âm thanh**, **Tệp và thư mục** và **Trình duyệt** dùng chung luồng phê duyệt. Để thêm thư mục cục bộ, dùng **Tệp và thư mục → Cấp quyền truy cập thư mục**, nhập alias dạng CUSTOM_PROJECTS, kiểm tra đường dẫn trong hộp thoại và chọn **Cho phép**.

Trong Chat, có thể nhập “Mở Calculator”, “Đặt âm lượng 30%”, “Tôi còn bao nhiêu RAM?” hoặc “Tìm file report trong Documents”. Browser đọc tab do NEXA mở. Để dùng “Tóm tắt trang này”, chọn DeepSeek, đồng ý gửi trích đoạn và phê duyệt đọc tab.

[Báo cáo Session 05, kết quả Windows và hướng dẫn cập nhật Server/Agent](docs/sessions/session-05.md)

Trong Chat, nhập “Mở YouTube cho tôi” để NEXA tạo yêu cầu mở trang. Trong **Công cụ → Trình duyệt → Mở trang web → Cài đặt công cụ**, chọn **Luôn hỏi**, **Chặn** hoặc cấp quyền tin cậy cho một địa chỉ có sẵn. Chọn **Luôn hỏi** hoặc **Chặn** để thu hồi quyền tin cậy.

[Báo cáo Smart Tool Routing và Hành động tin cậy](docs/sessions/smart-tool-routing-trusted-actions.md)

Trong **Công cụ → Ứng dụng đã cài đặt**, NEXA đọc danh sách ứng dụng từ Windows. Dùng **Làm mới danh sách** sau khi cài hoặc gỡ phần mềm. Trong **Cài đặt → Tự động mở ứng dụng**, chọn **Luôn hỏi**, **Tự mở ứng dụng thông thường** hoặc **Chặn** cho thiết bị đang chọn. Khi bật tự mở, quyền chỉ bao gồm các danh tính ứng dụng đã xác minh tại thời điểm cấp. Ứng dụng mới và executable đổi nội dung cần phê duyệt hoặc cấp lại quyền.

Có thể nhập “Bật Discord”, “Chạy VS Code” hoặc “Mở IntelliJ cho tôi” trong Chat. Nếu có nhiều ứng dụng phù hợp, chọn đúng mục trong danh sách. Để thêm portable, dùng **Đăng ký ứng dụng portable** trong cùng phần cài đặt.

[Báo cáo Dynamic Application Discovery và Auto-Launch](docs/sessions/dynamic-app-discovery-auto-launch.md)

## Session 06 · Tự động thực hiện và Voice Response

Mở **Cài đặt → Tự động thực hiện**, chọn Agent rồi xác nhận cấp phạm vi cho từng công cụ. Có thể cấp quyền đọc CPU, RAM, ổ đĩa, pin và âm lượng, hoặc đặt một khoảng âm lượng tuyệt đối. Quyền mở website gắn với địa chỉ đã chọn. Quyền tự mở ứng dụng gắn với danh tính và fingerprint của ứng dụng trong catalog. Chọn **Luôn hỏi**, **Chặn** hoặc **Tắt tự thực thi** để thu hồi quyền.

Trong Chat, nhấn **Enter** để gửi và **Shift+Enter** để xuống dòng. DeepSeek đề xuất kế hoạch; Java kiểm tra kế hoạch, quyền và Approval trước thực thi. Mọi lượt Cloud cần consent. Chat đợi kết quả Agent rồi mới xác nhận thao tác đã thực hiện.

## Chat/planner: DeepSeek V4.1 Flash (source mới)

Source hiện chỉ cho chọn DeepSeek, model API `deepseek-flash`. Provider dùng JSON mode; Java validator, Policy và Approval quyết định kế hoạch có được thực thi hay không. Không có fallback sang provider khác. DeepSeek là dịch vụ tính phí theo usage/số dư, không phải model miễn phí.

Sau khi Owner duyệt và cài một release chứa thay đổi này, chạy `scripts/set-deepseek-key.ps1` để nhập key ẩn và lưu Windows DPAPI cho user chạy Server, hoặc đặt `DEEPSEEK_API_KEY` ở User variables. Script khởi động chỉ tải DeepSeek và Groq STT. Không đưa key vào frontend, source hoặc tham số dòng lệnh.

Cloud Consent DeepSeek mặc định Hỏi mỗi lần; quyền cũ của provider khác không được chuyển sang. Lịch sử và credential cũ được giữ trên đĩa, không được dùng làm lựa chọn model mới.

## Speech-to-text: Groq Whisper

NEXA dùng `whisper-large-v3` với `language=vi` và gợi ý cố định về cách viết tên ứng dụng. Gợi ý không chứa lịch sử hay dữ liệu thiết bị. Cấu hình bằng `scripts/set-groq-key.ps1` hoặc `GROQ_API_KEY`. Trong **Cài đặt → Giọng nói**, Owner cấp quyền gửi âm thanh riêng theo thiết bị. Sherpa phát hiện từ khóa tại máy và mặc định tắt. Khi bấm mic hoặc gọi Nexa, Server chỉ yêu cầu Agent thu câu lệnh nếu đã cấp quyền Groq, có cấu hình khóa và Agent hỗ trợ `voice.cloud_asr_v2`. Cần nâng cấp Agent và Server cùng nhau. Chỉ Groq Whisper chuyển âm thanh thành chữ. Khi mất mạng hoặc gặp giới hạn, NEXA báo lỗi và bạn có thể nhập bằng bàn phím. Quyền gửi chữ tới AI vẫn tách riêng. Qwen ASR/TTS đã ngừng ở runtime; không có TTS Cloud thay thế. Không sửa các lựa chọn đã lưu trong DB.

Bản đang cài 1055/V22 chưa nhận thay đổi này. V24 chỉ là migration source, chưa chạy. Xem [báo cáo DeepSeek](docs/sessions/session-13-deepseek-only.md).

## Wake Word trên Windows

Wake Word dùng sherpa-onnx trên Windows x64 và chạy trên CPU. Lệnh chuẩn bị một lần tải SDK và model có SHA-256 cố định từ upstream. Model nằm trong thư mục local của dự án. Agent đọc model trên đĩa khi bật tính năng, nên nhận diện hoạt động offline.

```powershell
.\scripts\setup-wake-word.ps1
```

Sau khi Agent ghép nối, mở menu biểu tượng NEXA trong System Tray và chọn **Always Listening**. Tính năng mặc định tắt mỗi lần mở Agent. Biểu tượng microphone màu xanh lá và dòng **Listening for Nexa** cho biết đang nghe. Nói **“Nexa”** để nghe tín hiệu xác nhận và mở popup Windows.

**Cancel** đóng popup. **Mute Microphone** tắt Always Listening. **Open Angular Dashboard** mở giao diện Chat. **System Tray → Exit** dừng Agent. STT Cloud chỉ gửi âm thanh sau kích hoạt và có quyền Groq riêng; TTS Cloud đã ngừng trong source mới.

### Cập nhật hoặc khôi phục Agent

Dừng Agent bằng **System Tray → Exit**. Với bản cũ chưa có biểu tượng tray, nhấn **Ctrl+C** trong đúng cửa sổ **NEXA - Agent**. Chờ Agent thoát rồi chạy từ thư mục gốc dự án.

```powershell
.\scripts\start-agent.ps1 -InstallJar .\.local\session-wake-word\sherpa-agent-0.0.1.jar
```

Script kiểm tra Agent cũ đã thoát và JAR có thể ghi, sao lưu bản cũ vào `.local\agent-backups`, cài bản mới rồi khởi động. Xác nhận dòng **Agent online. Heartbeat acknowledged.** hoặc trạng thái **ONLINE** trong Devices. Để khôi phục, dừng Agent và truyền đường dẫn bản sao lưu vào cùng tùy chọn `-InstallJar`. Credential DPAPI và cấu hình hiện có được dùng lại.

[Báo cáo Wake Word và giấy phép model](docs/sessions/session-wake-word.md)

### Ngân sách token AI

NEXA mặc định không giới hạn tổng token Cloud theo ngày (`JARVIS_AI_LIMITS_CLOUD_TOKENS_PER_DAY=0`). Usage vẫn được ghi nhận; giới hạn tốc độ và độ dài phản hồi vẫn có hiệu lực. Có thể đặt biến này thành số dương (tối đa 1000000) rồi khởi động lại Server để áp ngân sách ngày. Hạn mức và số dư tính phí do DeepSeek quản lý riêng.
