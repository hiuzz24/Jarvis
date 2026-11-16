# JARVIS · Phát hiện ứng dụng và tự mở

Ngày 13/11/2026 trên Windows. **PASS.**

## Kiến trúc

Agent đọc User Start Menu, Common Start Menu, Registry App Paths ở HKCU/HKLM và WOW6432Node, DisplayIcon trong installed application registrations, cùng Get-StartApps cho AUMID. Các thao tác discovery chạy bằng script cố định trong gói Agent, sử dụng Windows PowerShell hệ thống và module hệ thống. Executable được mở bằng ProcessBuilder với một đường dẫn đã xác minh và danh sách tham số rỗng. Ứng dụng packaged dùng IApplicationActivationManager với AUMID và không có arguments. [Microsoft · App Paths](https://learn.microsoft.com/en-us/windows/win32/shell/app-registration) · [Microsoft · ActivateApplication](https://learn.microsoft.com/en-us/windows/win32/api/shobjidl_core/nf-shobjidl_core-iapplicationactivationmanager-activateapplication)

Catalog có ID SHA-256 của mechanism và canonical target, display name, publisher khi chữ ký Authenticode hợp lệ, đường dẫn hoặc AUMID, fingerprint executable, nguồn, trạng thái, lý do loại khỏi tự mở và biểu tượng khi Windows cung cấp. Gộp các entry trùng canonical target. Cùng tên nhưng target khác giữ ID riêng. Catalog giới hạn 700 entry, không quét toàn ổ đĩa.

Snapshot dùng frame giới hạn kích thước qua socket Agent đã xác thực, gửi từng ứng dụng rồi kết thúc nguyên tử. Server kiểm tra đúng connection và revision của yêu cầu discovery. Cache gắn với connection, hết hạn sau 5 phút và cập nhật khi Owner bấm Làm mới. Agent mới kết nối lại phải gửi snapshot mới. Trong lúc trang đang cập nhật, Angular đọc tiến độ có giới hạn, sau đó dừng HTTP. Các snapshot heartbeat vẫn dùng cơ chế SSE hiện có.

Portable phải được Owner nhập đường dẫn executable cục bộ trong Settings. Agent chỉ lưu đường dẫn đăng ký trong profile hiện có và áp dụng cùng quy tắc chữ ký, đường dẫn và fingerprint. Shortcut có arguments bị loại khỏi khởi chạy. Shell, script host, installer hoặc tên hệ thống nguy hiểm bị chặn. AUMID và executable không đủ điều kiện tự mở cần phê duyệt. Ứng dụng có manifest yêu cầu nâng quyền bị loại khỏi tự mở.

## Định tuyến và quyền

Chat xử lý câu Việt, Anh và pha trộn qua parser cục bộ trước provider. Tên được chuẩn hóa Unicode, dấu tiếng Việt và alias. Khớp tên đầy đủ trước, sau đó prefix theo từ và khoảng cách sửa tối đa 1 hoặc 2 ký tự theo độ dài. Nhiều kết quả nhận câu hỏi chọn lại và tên/ID trong Công cụ. Câu “phần mềm tôi vừa cài” yêu cầu chọn trong catalog. Câu hỏi, hướng dẫn và phủ định không được parser coi là lệnh mở ứng dụng.

Dùng nguyên Tool ID `open_application`, bổ sung cặp `applicationId` và `fingerprint`. Tham số tên app cũ vẫn dùng được với Agent cũ. Chỉ ID có trong snapshot của đúng thiết bị và connection mới được Policy chấp nhận.

Owner chọn **Luôn hỏi**, **Tự mở ứng dụng thông thường** hoặc **Chặn** tại **Công cụ → Ứng dụng đã cài đặt → Cài đặt**. Quyền mới mặc định Luôn hỏi. Các quyền đã lưu bị chặn tiếp tục bị chặn. Bật tự mở ghi snapshot các ID và fingerprint đủ điều kiện hiện tại trong Flyway V7. Ứng dụng cài sau hoặc executable thay đổi cần Allow hoặc cấp lại quyền từ catalog mới.

Dispatcher giữ luồng hàng đợi, audit và Execution History hiện có. Quyền tin cậy được kiểm tra lại lúc claim và trước khi gửi, cùng khóa thiết bị và mã lần cấp để thu hồi có hiệu lực với yêu cầu chưa gửi. Agent kiểm tra ID/fingerprint và khóa executable chống ghi/xóa trong lúc kiểm tra và tạo process. Kết quả chỉ đến sau ProcessBuilder hoặc COM Activation thành công.

## Kiểm thử

| Kiểm thử | Kết quả |
| --- | --- |
| Baseline | Maven test và Angular production trên bản trước sửa PASS |
| Catalog hệ thống thật | 205 mục sau khi loại fixture. 54 mục đủ điều kiện xem xét tự mở, 55 đăng ký packaged, 58 mục có biểu tượng Windows |
| E2E có fixture | 209 mục, bao gồm executable có chữ ký được sao chép, hai ứng dụng trùng tên, shortcut trùng target, shortcut hỏng và shortcut PowerShell có arguments |
| Edge · Luôn hỏi | Deny tạo DENIED và execution rỗng. Allow tạo process PID 19544, lưu tên và đích trong snapshot phê duyệt |
| Edge · Tự mở qua Chat | “Bật trình duyệt Edge.” chạy PID 28016. “Open Microsoft Edg.” chạy PID 32240. Cả hai dùng applicationId trong catalog, không có approval riêng và History ghi SUCCEEDED |
| Calculator · packaged | AUMID Microsoft.WindowsCalculator_8wekyb3d8bbwe!App chạy thật qua COM, PID 12332. Bản ghi yêu cầu có mức rủi ro HIGH và phải Allow |
| Notepad · Chat | Session 03 chạy ứng dụng thật qua catalog. Agent trả PID 18280 và Windows có cửa sổ Notepad. Kiểm tra Deny và lịch sử qua lại hội thoại PASS |
| Trùng tên, alias và fuzzy | PASS. Hai fixture cùng tên giữ ID khác nhau và câu Chat nhận câu hỏi chọn. Alias Edge và tên sai một ký tự khớp đúng |
| Refresh | PASS với portable mới đăng ký, xóa executable fixture rồi làm mới, shortcut bị hỏng. Portable mới vẫn cần Approval khi chế độ tự mở đã bật từ trước |
| Chống thay executable và injection | PASS. Thêm command vào arguments bị API từ chối HTTP 400. Executable fixture bị đổi byte sau khi đã có trong catalog bị Agent từ chối ACCESS_DENIED |
| Thu hồi | PASS. Chuyển về Luôn hỏi khiến yêu cầu tiếp theo quay lại PENDING_APPROVAL |
| Offline và reconnect | PASS. Agent dừng khiến API catalog trả HTTP 409. Agent dùng lại DPAPI sau restart. Server restart giữ Owner session, Agent reconnect, catalog và History hoạt động |
| Permissions idle | PASS. 0 GET permissions, 0 layout shift, 0 lần gỡ thẻ và 0 mount/unmount Tools trong 30 giây có 7 heartbeat. Một SSE xuyên 10 vòng Chat ↔ Công cụ, giữ focus, cuộn và giá trị nhập |
| Hồi quy | Windows Session 01, 02, 03, 05 và Smart Tool Routing/Trusted Website PASS. VS Code và IntelliJ có PID thật qua launcher tương thích Session 05. Website scope ngoài URL được cấp vẫn cần phê duyệt |
| Maven clean verify | PASS. 36 bài Server và 13 bài Agent qua, hai bài Wake Word tùy chọn được bỏ qua |
| Angular production | PASS. Bundle main-SIGVJZRK.js, desktop 1366×768 và 1728×960 qua E2E |

Chat ứng dụng chạy trong Server bật Cloud Mode và chọn qwen-plus-character. Tên ứng dụng được router cục bộ xử lý nên các lượt này tạo **0 lần gọi Qwen**. Đợt này xác minh đường điều phối công cụ trong Cloud Mode. Tính khả dụng endpoint Cloud tiếp tục theo cấu hình đang dùng của Owner.

## Thay đổi

- Agent thêm `InstalledApplications.java`, resource `applications-discovery.ps1`, tích hợp vào `AgentConnection.java` và `WindowsTools.java`.
- Shared thêm `ApplicationProtocol.java` và mở rộng `AgentProtocol.java`, `ToolCatalog.java`. Các frame ứng dụng dùng cùng socket đã xác thực, giới hạn 4.096 byte mỗi frame.
- Server thêm `ApplicationSnapshots.java`, `ApplicationCatalog.java`, `ApplicationsController.java` và Flyway `V7__application_auto_launch.sql`. Cập nhật AgentConnections, ToolPermissions, ToolPolicy, ToolRequests, ToolRequestStore, ToolHistory, ToolResults cùng AdvancedIntents, AiTurns và ChatText.
- Angular thêm `installed-applications.ts`, cập nhật model, ToolPanel, bản dịch và Approval Dialog. Form kỹ thuật cũ giữ các lựa chọn tương thích. Danh sách động gửi ID và fingerprint.
- Thêm `tests/e2e/dynamic-applications.cjs`, mở rộng ToolPolicyTest, cập nhật migration kỳ vọng và fixture quyền trong integration tests, cập nhật E2E Session 02, 03, 05 và phép đo permissions. README có hướng dẫn Settings.
- Dự án không có Git metadata và AGENTS.md. Tệp thay đổi được đối chiếu SHA-256 với snapshot trước sửa. V1–V6 giữ nguyên nội dung.

## Giới hạn

- 205 mục là catalog tìm được từ Windows, bao gồm các mục không khả dụng hoặc bị loại bởi policy. Chỉ Edge, Calculator và Notepad nêu trong bảng trên được nghiệm thu thực thi bằng catalog động trong lượt này.
- Installed registrations cần có target nhận diện được từ DisplayIcon hoặc nguồn Start Menu/App Paths. Các entry thiếu executable/AUMID hợp lệ được bỏ qua. Portable cần Owner đăng ký đường dẫn cụ thể.
- Shortcut có arguments và các host thực thi mã bị chặn. Một số ứng dụng cần tham số khởi động riêng sẽ chưa mở được bằng discovery này.
- Packaged applications dùng AUMID, còn chế độ tự mở chỉ áp dụng cho executable có danh tính và chữ ký đã xác minh. Packaged và các executable chưa đủ điều kiện cần phê duyệt. Fingerprint của AUMID định danh đăng ký, vì vậy từng lần mở packaged vẫn cần Approval.
- Nhiều entry cùng target được gộp. Đăng ký native và packaged có thể được gộp khi tên khớp và xác định được cùng ứng dụng Microsoft. Các phiên bản ở target khác nhau giữ riêng.
- Lần discovery đầu mất hàng chục giây trên máy thử. Windows script đọc PE manifest có giới hạn và SHA-256 được tính tuần tự. Cache và refresh chỉ chạy khi cần. Nút tự mở cấp quyền cho snapshot hiện tại, kể cả khi Owner đã dùng cùng chế độ trước đó.
- Các trường hợp cài/gỡ và đổi executable trong E2E dùng fixture riêng, giúp kiểm tra logic cập nhật mà không gỡ phần mềm người dùng. Wake Word có các bài unit hồi quy qua Maven, hai bài native/UI tùy chọn được bỏ qua trong đợt này.
- PID là giá trị do ProcessBuilder hoặc COM Activation cấp. Ứng dụng Windows có thể chuyển yêu cầu sang instance đang chạy. JARVIS giữ idempotency và vòng đời request hiện có để ngăn dispatch lại cùng yêu cầu.

## Áp dụng

Mã nguồn đã có trong `D:\jarvis`. Hai JAR đã kiểm thử nằm trong `.local/dynamic-applications`. Dừng Server bằng Ctrl+C và dừng Agent bằng **System Tray → Exit**. Cập nhật Server trước để Flyway V7 và protocol mới sẵn sàng.

```powershell
Copy-Item -LiteralPath .\.local\dynamic-applications\jarvis-server-0.0.1.jar -Destination .\jarvis-server\target\jarvis-server-0.0.1.jar -Force
.\scripts\start-server.ps1 -Cloud
```

Giữ nguồn cấu hình Qwen của phiên hiện tại. Mở PowerShell khác tại thư mục dự án, sau khi Health API cổng 8081 báo UP.

```powershell
.\scripts\start-agent.ps1 -InstallJar .\.local\dynamic-applications\jarvis-agent-0.0.1.jar
```

Tải lại Edge tại `http://127.0.0.1:4200`, mở **Công cụ**, chờ **Ứng dụng đã cài đặt** hoàn tất và kiểm tra danh sách bị loại khỏi tự mở. Chọn chế độ tự mở nếu muốn. Chọn **Luôn hỏi** hoặc **Chặn** để thu hồi.
