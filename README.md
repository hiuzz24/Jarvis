# NEXA Desktop Assistant

NEXA gồm Spring Boot, Java Desktop Agent, Angular Dashboard và PostgreSQL. Session 01 thêm tài khoản Owner, ghép nối Agent và theo dõi trạng thái thiết bị trực tiếp.

## Yêu cầu

- Windows và PowerShell.
- JDK 21, chẳng hạn JDK đi kèm IDE nếu có `javac`.
- Node.js 24 và npm.
- Docker Engine đang chạy và có plugin Docker Compose để dùng PostgreSQL container.
- Maven Wrapper tải Maven 3.9.12 trong lần chạy đầu.

## Chạy cục bộ

Mở PowerShell từ thư mục gốc dự án và chạy một lệnh.

```powershell
.\nexa.cmd
```

Lệnh tái sử dụng PostgreSQL Compose, Server, Agent và Angular đang chạy. Khi cần, lệnh khởi động các thành phần còn thiếu trong cửa sổ riêng. Trình duyệt mặc định mở [NEXA](http://127.0.0.1:4200) sau khi database, Server, heartbeat đã xác thực của Agent và Angular qua proxy đều sẵn sàng. Dùng `-NoBrowser` nếu muốn tự mở trang.

Khi có bản staged kèm `release.json` hợp lệ, chọn cập nhật, bỏ qua hoặc hủy. Cập nhật sao lưu database và hai JAR trước, kiểm tra Server và Flyway, sau đó cài Agent. Nhật ký và bản sao nằm ở `.local/runtime`. Nếu có `update-pending.txt`, xem đường dẫn bản sao trong tệp đó và làm theo [hướng dẫn khôi phục Session 08.2](docs/sessions/session-08-2-performance-startup.md).

Lệnh dùng các JAR đã build, dependencies Angular đã cài, database Compose hiện có và Agent đã ghép nối. Với lần cài đặt đầu tiên, làm theo các bước bên dưới để tạo database, build và ghép nối.

### NEXA Desktop

Cài bản Windows x64 trong `.local\session-09-1` và mở **NEXA** từ Start Menu. Để cập nhật Server và Agent đang dùng, chạy `.\nexa.cmd` và chọn **1** khi thấy bản staged Session 09.1. Launcher cũ `.\jarvis.cmd` vẫn chạy được.

Tên hiển thị và lệnh khởi động dùng NEXA. Đường dẫn workspace, cấu hình PostgreSQL, phiên đăng nhập và thư mục credential Agent tiếp tục dùng định danh tương thích với bản đã cài. Câu đánh thức của model hiện tại là **“Nexa”**.

### Chuẩn bị lần đầu

Tạo `infra\.env` từ file mẫu nếu chưa có, rồi đặt mật khẩu PostgreSQL cục bộ và cổng trống. Mẫu dùng cổng 55432. Các script đọc cấu hình `KEY=value` và ưu tiên biến môi trường của phiên hiện tại.

```powershell
if (-not (Test-Path infra\.env)) { Copy-Item infra\.env.example infra\.env }
```

Nếu chưa có JAR hoặc thư viện Angular, chạy các lệnh sau. Chỉ đặt `JAVA_HOME` trong cửa sổ build. Server và Agent tự tìm JDK 21 hoặc dùng `JARVIS_JAVA_HOME` nếu đã đặt.

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-21'
.\scripts\setup-wake-word.ps1
.\mvnw.cmd clean verify
npm.cmd ci --prefix jarvis-web
```

Trong Edge, tạo Owner nếu chạy lần đầu rồi đăng nhập. Nếu cửa sổ Agent đang chờ mã, vào **Devices → Add Device** và nhập mã vào cửa sổ Agent. Agent đã ghép nối dùng lại credential được Windows DPAPI bảo vệ trong `%LOCALAPPDATA%\JARVIS`.

Nếu khởi động lỗi, đọc thông báo trong cửa sổ launcher. Có thể chạy riêng `start-server.ps1`, `start-web.ps1` hoặc `start-agent.ps1` trong thư mục `scripts` để xem đầu ra của thành phần đó.


Nút **Check Connection** gọi lại Health API của Backend và Database. Trạng thái Desktop Agent đến từ kết nối SSE của Dashboard. Trong **Devices**, chọn **Revoke Device** để đóng kết nối và vô hiệu hóa credential của thiết bị.

## Kiểm tra

```powershell
.\mvnw.cmd test
Invoke-RestMethod http://127.0.0.1:8081/api/v1/health
Invoke-RestMethod http://127.0.0.1:4200/api/v1/health
Invoke-RestMethod http://127.0.0.1:4200/api/v1/actuator/health/db
Push-Location jarvis-web
npm.cmd run build
Pop-Location
```

Nếu dùng PostgreSQL cục bộ dành riêng cho NEXA, tạo database `jarvis` và cung cấp `POSTGRES_HOST`, `POSTGRES_PORT`, `POSTGRES_USER` và `POSTGRES_PASSWORD` tương ứng. Chạy các lệnh kiểm tra API như trên. Xem [cấu hình database](docs/database.md) để kiểm tra lịch sử Flyway.

## Dừng

Nhấn Ctrl+C trong các cửa sổ NEXA - Agent, NEXA - Web và NEXA - Server theo thứ tự đó. Nếu npm hỏi xác nhận dừng, chọn Y. Có thể đóng các cửa sổ sau khi tiến trình dừng. Nếu muốn dừng cả PostgreSQL, chạy lệnh bên dưới từ thư mục gốc, trong PowerShell có Docker CLI trên PATH. Lệnh giữ lại volume để dùng ở lần chạy sau.

```powershell
.\scripts\start-db.ps1 -Stop
```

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

Trong Chat, có thể nhập “Mở Calculator”, “Đặt âm lượng 30%”, “Tôi còn bao nhiêu RAM?” hoặc “Tìm file report trong Documents”. Browser đọc tab do NEXA mở. Để dùng “Tóm tắt trang này”, chọn Qwen, đồng ý gửi trích đoạn và phê duyệt đọc tab.

[Báo cáo Session 05, kết quả Windows và hướng dẫn cập nhật Server/Agent](docs/sessions/session-05.md)

Trong Chat, nhập “Mở YouTube cho tôi” để NEXA tạo yêu cầu mở trang. Trong **Công cụ → Trình duyệt → Mở trang web → Cài đặt công cụ**, chọn **Luôn hỏi**, **Chặn** hoặc cấp quyền tin cậy cho một địa chỉ có sẵn. Chọn **Luôn hỏi** hoặc **Chặn** để thu hồi quyền tin cậy.

[Báo cáo Smart Tool Routing và Hành động tin cậy](docs/sessions/smart-tool-routing-trusted-actions.md)

Trong **Công cụ → Ứng dụng đã cài đặt**, NEXA đọc danh sách ứng dụng từ Windows. Dùng **Làm mới danh sách** sau khi cài hoặc gỡ phần mềm. Trong **Cài đặt → Tự động mở ứng dụng**, chọn **Luôn hỏi**, **Tự mở ứng dụng thông thường** hoặc **Chặn** cho thiết bị đang chọn. Khi bật tự mở, quyền chỉ bao gồm các danh tính ứng dụng đã xác minh tại thời điểm cấp. Ứng dụng mới và executable đổi nội dung cần phê duyệt hoặc cấp lại quyền.

Có thể nhập “Bật Discord”, “Chạy VS Code” hoặc “Mở IntelliJ cho tôi” trong Chat. Nếu có nhiều ứng dụng phù hợp, chọn đúng mục trong danh sách. Để thêm portable, dùng **Đăng ký ứng dụng portable** trong cùng phần cài đặt.

[Báo cáo Dynamic Application Discovery và Auto-Launch](docs/sessions/dynamic-app-discovery-auto-launch.md)

## Session 06 · Tự động thực hiện và Voice Response

Mở **Cài đặt → Tự động thực hiện**, chọn Agent rồi xác nhận cấp phạm vi cho từng công cụ. Có thể cấp quyền đọc CPU, RAM, ổ đĩa, pin và âm lượng, hoặc đặt một khoảng âm lượng tuyệt đối. Quyền mở website gắn với địa chỉ đã chọn. Quyền tự mở ứng dụng gắn với danh tính và fingerprint của ứng dụng trong catalog. Chọn **Luôn hỏi**, **Chặn** hoặc **Tắt tự thực thi** để thu hồi quyền.

Trong Chat, nhấn **Enter** để gửi và **Shift+Enter** để xuống dòng. Lệnh thiết bị được xử lý cục bộ ngay cả khi đang chọn Qwen. Câu hội thoại cần gọi Qwen vẫn yêu cầu đồng ý gửi nội dung. Chat đợi kết quả Agent rồi mới xác nhận thao tác đã thực hiện.

**Cài đặt → NEXA Voice Response** mặc định tắt. Sau khi cấu hình Server và lưu lựa chọn, bấm **Phát thử giọng đã lưu**. Có thể đọc riêng kết quả công cụ hoặc cả hội thoại, đổi giọng, tốc độ và âm lượng, dừng từ Chat hoặc cửa sổ nhỏ trên Windows, và phát lại phản hồi còn trong bộ nhớ đệm.

Đặt `QWEN_TTS_BASE_URL` trong **User variables** của Windows thành API Host Singapore của workspace, ví dụ `https://<WorkspaceId>.ap-southeast-1.maas.aliyuncs.com`. Server đọc `QWEN_TTS_API_KEY` hoặc dùng `QWEN_API_KEY` nếu không đặt key riêng. Khởi động lại Server sau khi đổi cấu hình. TTS có quota riêng.

[Báo cáo Session 06 và hướng dẫn cập nhật Server/Agent](docs/sessions/session-06-auto-execution-voice-output.md)

## Chat và Qwen Cloud

Mở **Chat**, tạo hội thoại và chọn **Mock (Development)** để thử `Xin chào Nexa` hoặc `Mở Notepad`. Để thử Notepad, ghép nối Agent và bật quyền **Mở ứng dụng** trong **Công cụ**, rồi chọn **Xem yêu cầu phê duyệt**. NEXA nhận diện các câu lệnh rõ ràng ngay trên Server và chờ Owner chọn **Cho phép** hoặc **Từ chối**.

**Qwen Plus Character** và **Qwen Flash Character** nhận văn bản khi lượt cần gọi Cloud và Owner đã đồng ý. Chat hiển thị trạng thái cấu hình và kết quả gọi gần nhất theo model. Có thể đổi model trong cùng hội thoại và xem lại từng lượt đã lưu.

Bật Cloud bằng lệnh dưới đây. Nếu cửa sổ PowerShell hiện tại chưa có `QWEN_API_KEY` hoặc `DASHSCOPE_API_KEY`, nhập key của workspace Singapore tại lời nhắc ẩn trong cửa sổ **NEXA - Server**. Key chỉ dùng cho lần chạy đó. Lệnh bật Cloud và chọn Qwen Plus Character mặc định. Khi chạy thông thường, Mock là mặc định. Nếu Server đang chạy với Mock và Chat hiện `PROVIDER_DISABLED`, nhấn Ctrl+C ở riêng cửa sổ **NEXA - Server**, rồi chạy lại launcher với `-Cloud`. PostgreSQL, Web và Agent có thể tiếp tục chạy.

```powershell
.\scripts\start-dev.ps1 -Cloud
```

Nếu key nằm trong file local, truyền đường dẫn bằng `-QwenEnvFile`. Script đọc đúng trường Qwen và cấp key cho tiến trình Java. Mặc định dùng endpoint DashScope Singapore. Nếu dùng API Host riêng của workspace, đặt `QWEN_BASE_URL` theo ví dụ trước khi chạy Server.

```powershell
$env:QWEN_BASE_URL = 'https://workspace-id.ap-southeast-1.maas.aliyuncs.com/compatible-mode/v1'
.\scripts\start-dev.ps1 -Cloud -QwenEnvFile 'D:\private\note.env'
```

- [Báo cáo Session 03](docs/sessions/session-03.md)
- [Kết quả xác minh Session 03B](docs/sessions/session-03-cloud-verification.md)

## Wake Word trên Windows

Wake Word dùng sherpa-onnx trên Windows x64 và chạy trên CPU. Lệnh chuẩn bị một lần tải SDK và model có SHA-256 cố định từ upstream. Model nằm trong thư mục local của dự án. Agent đọc model trên đĩa khi bật tính năng, nên nhận diện hoạt động offline.

```powershell
.\scripts\setup-wake-word.ps1
```

Sau khi Agent ghép nối, mở menu biểu tượng NEXA trong System Tray và chọn **Always Listening**. Tính năng mặc định tắt mỗi lần mở Agent. Biểu tượng microphone màu xanh lá và dòng **Listening for Nexa** cho biết đang nghe. Nói **“Nexa”** để nghe tín hiệu xác nhận và mở popup Windows.

**Cancel** đóng popup. **Mute Microphone** tắt Always Listening. **Open Angular Dashboard** mở giao diện Chat. **System Tray → Exit** dừng Agent. Popup Wake Word chưa có Cloud ASR. TTS Session 06 phát phản hồi từ Chat.

### Cập nhật hoặc khôi phục Agent

Dừng Agent bằng **System Tray → Exit**. Với bản cũ chưa có biểu tượng tray, nhấn **Ctrl+C** trong đúng cửa sổ **NEXA - Agent**. Chờ Agent thoát rồi chạy từ thư mục gốc dự án.

```powershell
.\scripts\start-agent.ps1 -InstallJar .\.local\session-wake-word\sherpa-agent-0.0.1.jar
```

Script kiểm tra Agent cũ đã thoát và JAR có thể ghi, sao lưu bản cũ vào `.local\agent-backups`, cài bản mới rồi khởi động. Xác nhận dòng **Agent online. Heartbeat acknowledged.** hoặc trạng thái **ONLINE** trong Devices. Để khôi phục, dừng Agent và truyền đường dẫn bản sao lưu vào cùng tùy chọn `-InstallJar`. Credential DPAPI và cấu hình hiện có được dùng lại.

[Báo cáo Wake Word và giấy phép model](docs/sessions/session-wake-word.md)

### Ngân sách token AI

NEXA mặc định không giới hạn tổng token Cloud theo ngày (`JARVIS_AI_LIMITS_CLOUD_TOKENS_PER_DAY=0`). Usage vẫn được ghi nhận; giới hạn tốc độ và độ dài phản hồi vẫn có hiệu lực. Có thể đặt biến này thành số dương (tối đa 1000000) rồi khởi động lại Server để áp ngân sách ngày. Quota, Free Quota Only và tính phí của Alibaba được quản lý riêng tại nhà cung cấp.

## Candidate Session 10.2.7: Gemini

Candidate bổ sung Google Gemini bên cạnh Qwen, với model Chat/Planner độc lập và fallback khi provider xác nhận hết quota ngày. Gemini mặc định OFF. Chỉ dùng project Free Tier chưa liên kết Billing và xác nhận rõ trong Settings; ứng dụng không thể kiểm tra Billing chỉ bằng API key. Consent Qwen không thay cho consent Google.

Sau khi candidate được nghiệm thu/cài đặt, chạy `scripts/set-gemini-key.ps1` để nhập key qua SecureString và lưu bằng Windows DPAPI cho cùng Windows user chạy backend. Có thể dùng `GEMINI_API_KEY` phạm vi User; không đưa key vào source, argument dòng lệnh hay frontend. Giữ `GEMINI_PROJECT_REF` ổn định khi xoay key trong cùng project.

Chỉ stage tại `.local/session-10-2-7-gemini-auto-fallback`; bản đang chạy không được tự nâng cấp. Xem `docs/sessions/session-10-2-7-gemini-auto-fallback.md` cho mức nghiệm thu, giới hạn live, migration V13 và rollback V12.
