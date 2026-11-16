# Session 05 · Windows Tools và Browser Automation

Ngày 12/11/2026. **PARTIAL.** Tool Windows, file và browser đã chạy qua Agent thật. Chrome không có trong các vị trí cài đặt được hỗ trợ trên máy thử. Tóm tắt bằng Qwen đã được kiểm tra với provider giả lập. Phiên này chưa gọi Qwen thật.

## Kiến trúc và quyền

Tool Catalog dùng chung kiểm tra schema giữa Server và Agent. Flyway V5 đăng ký tool mới và mở rộng tham số của `open_application`, giữ nguyên ID Notepad. Các migration V1–V4 đã được đối chiếu SHA-256. Thư mục dự án không có Git metadata hay AGENTS.md. Các thay đổi được đối chiếu với bản chụp source trước khi sửa.

Giữ REST, Owner/CSRF, Device Permissions, Approval, WebSocket, SSE và Execution History hiện có. Mọi tool cần quyền đã bật trên thiết bị và Allow cho đúng request. Dialog hiển thị thiết bị, mức rủi ro và tham số. Deny kết thúc yêu cầu mà không dispatch. Agent kiểm tra lại tool, tham số, deadline và socket. Hàng đợi một worker giữ thứ tự và giới hạn concurrency. Khung WebSocket tối đa 4.096 byte. Agent cũ vẫn dùng được Notepad khi kết nối Server mới. Cập nhật Server trước Agent để Server hiểu capability list mới.

## Tool, tham số và kết quả thực tế

| Tool | Tham số | Kết quả Windows |
| --- | --- | --- |
| `open_application` | `appKey` là notepad, calculator, chrome, vscode hoặc intellij | **PASS** cho Notepad, Calculator, VS Code và IntelliJ. Deny không tạo execution. Chrome **NOT AVAILABLE**, Agent trả EXECUTABLE_UNAVAILABLE. |
| `get_system_volume` | Object rỗng | **PASS**. Đọc volume và mute thật. |
| `set_system_volume` | `percent` là số nguyên 0–100 | **PASS**. Đặt 30%, đọc lại 30%, khôi phục 12%. |
| `adjust_system_volume` | `delta` là số nguyên từ −100 đến 100 | **PASS**. Tăng 30→35%, giảm 35→30%. Unit test clamp hai biên. |
| `set_system_mute` | `mode` là mute, unmute hoặc toggle | **PASS** cho mute/unmute. Trạng thái ban đầu đã được khôi phục. Toggle chưa được chạy với thiết bị thật trong phiên này. |
| `get_system_metrics` | Object rỗng | **PASS**. CPU lấy hai mẫu cách 250 ms. Agent trả RAM tổng, còn và dùng, số luồng, model CPU và OS. |
| `get_disk_information` | `drive` là một chữ cái ổ đĩa cố định | **PASS** trên ổ C. Used lấy total trừ unallocated. Usable trả riêng. |
| `get_battery_information` | Object rỗng | **PASS** với pin thật. Thời gian còn lại là null khi Windows không cung cấp. Chưa chạy E2E trên máy không có pin. |
| `list_allowed_roots` | Object rỗng | **PASS**. Trả ba root mặc định và alias đã được duyệt. |
| `register_allowed_root` | `root` dạng CUSTOM_NAME và `absolutePath` cục bộ | **PASS**. Owner phê duyệt đường dẫn fixture, Agent lưu và đọc lại alias trong profile thử nghiệm. |
| `list_directory` | `root`, `path?`, `limit?` | **PASS** trên Documents và alias. Junction bị chặn. |
| `find_files` | `root`, `query`, `extension?`, `limit?` | **PASS**. Tìm đúng fixture theo tên và phần mở rộng. |
| `open_file` | `root`, `path` tương đối | **PASS**. Mở fixture TXT bằng Notepad và trả PID thật. Traversal bị từ chối. |
| `create_directory` | `root`, `path?` thư mục cha, `folderName` | **PASS**. Tạo đúng một thư mục fixture đã duyệt. |
| `browser_open_url` | `url` HTTPS | **PASS**. Mở trang công khai HTTP 200. URL loopback bị từ chối. |
| `browser_open_tab` | `url` HTTPS | **PASS**. Trả tab ID mới, tiêu đề và HTTP status. |
| `browser_search_web` | `query`, `searchEngine=google` | **PARTIAL**. Gửi truy vấn đã mã hóa và điều hướng HTTP 200. Kết quả tìm kiếm hiển thị chưa được xác minh. |
| `browser_read_page` | `tabId?`, mặc định tab hiện tại do Agent quản lý | **PASS**. Đọc tiêu đề, URL nguồn và trích đoạn từ trang công khai. |
| `browser_list_tabs` | Object rỗng | **PASS**. Trả hai tab đã mở và danh sách rỗng sau khi đóng. |
| `browser_close_tab` | `tabId` của managed context | **PASS**. Đóng ba tab, tab cuối đóng browser context. |
| Tóm tắt trang qua Chat | Qwen đã chọn, đồng ý gửi excerpt, rồi Allow đọc trang | **NOT VERIFIED** với Qwen thật. Integration test xác nhận consent, Deny không gọi provider, Allow chuyển excerpt dưới dạng dữ liệu và gắn URL nguồn. |

## Windows, file và browser

Application Registry dùng tên executable cố định. Notepad và Calculator đi từ system directory. Chrome, VS Code và IntelliJ dò Windows App Paths và các vị trí cài đặt theo ứng dụng. VS Code cài ngoài Program Files có thể được tìm từ thư mục bin theo quy ước, sau khi đối chiếu canonical path và xác thực Authenticode tại máy. Agent dùng ProcessBuilder với danh sách tham số cố định. PID là tiến trình thực sự được tạo, kể cả khi Windows hoặc ứng dụng sau đó chuyển tiếp sang cửa sổ khác.

Audio dùng Windows Core Audio `IAudioEndpointVolume` qua JNA trên endpoint render mặc định. RAM dùng MXBean JDK. Pin và CPU dùng Win32. [Microsoft Core Audio](https://learn.microsoft.com/en-us/windows/win32/api/endpointvolume/nn-endpointvolume-iaudioendpointvolume) · [GetSystemTimes](https://learn.microsoft.com/en-us/windows/win32/api/processthreadsapi/nf-processthreadsapi-getsystemtimes)

File Manager resolve Documents, Downloads và Desktop qua Windows Known Folders. Owner có thể thêm alias bằng **Tools → File Manager → Approve a local folder**. Quyền thêm root có approval riêng. Agent chặn drive root, UNC, đường dẫn hệ thống và credential, traversal, file ẩn, symlink/junction và reparse points. Search đọc tên file, tối đa 2.048 entries, độ sâu 4 và tối đa 12 kết quả trong khung trả về. Open file dùng Notepad cho TXT, MD và CSV. Agent kiểm tra lại path ngay trước thao tác. [Windows reparse points](https://learn.microsoft.com/en-us/windows/win32/fileio/reparse-point-operations)

Playwright Java 1.60.0, Apache-2.0, dùng Chrome đã cài hoặc Edge đã cài. Trên máy thử Agent dùng Edge. Browser có một context riêng, tối đa bốn tab, không dùng profile cá nhân và không tải browser binaries khi chạy. Context chặn download, service worker và JavaScript của trang. Proxy HTTPS chỉ CONNECT tới IPv4 công khai đã resolve và kết nối trực tiếp bằng địa chỉ đó. Redirect qua HTTP hoặc host riêng không được phép. Giới hạn điều hướng 9 giây. Trích đoạn tối đa 750 ký tự từ DOM hiển thị và bỏ vùng form. URL kết quả bỏ query và fragment. Credential theo mẫu bị chặn hoặc lược bỏ. Trang cần JavaScript có thể không đọc được nội dung chính. [Playwright Java routing](https://playwright.dev/java/docs/network) · [Playwright driver bundle](https://central.sonatype.com/artifact/com.microsoft.playwright/driver-bundle/1.60.0)

Chat nhận intent khớp mẫu và tham số có kiểu. Qwen Character vẫn dùng hội thoại văn bản. Với “Tóm tắt trang này”, Agent đọc tab sau Allow, Server gửi excerpt đã duyệt qua quota và consent hiện có. Dữ liệu web nằm trong một message tóm tắt riêng và không được parse thành tool.

## Kiểm thử và hiệu năng

- Baseline Maven và Angular đã chạy trước thay đổi. Bản cuối Maven clean verify có 43 test pass, một test sherpa tùy chọn được chạy riêng và pass với 1 WAV dương tính và 1 WAV đối chứng. Popup Swing với detector giả lập pass.
- Angular production build pass. Edge E2E kiểm tra Tools tại 1366×768 và 1728×960, quyền, dialog và lịch sử.
- Session 01–03 Windows E2E pass, gồm đăng nhập, pairing, DPAPI, reconnect, Notepad, Mock Chat, SSE, reload và Qwen unavailable. Session 05 E2E xác minh bảy câu lệnh Chat đi tới tool và tham số đúng trước Deny. [Kịch bản Session 05](../../tests/e2e/session-05.cjs)
- Trong một lượt Windows, CPU/RAM mất 374 ms từ dispatch tới kết quả, search tên file 588 ms, mở context và trang đầu 7,45 giây, mở tab tiếp theo 313 ms và đọc excerpt 46 ms. Agent JAR khoảng 221 MiB, gồm Playwright driver bundle.
- Sau E2E, kiểm tra Windows thấy 0 tiến trình browser mang temporary profile Playwright và 0 thư mục fixture Session 05 còn lại.
- Chưa chạy E2E cho timeout/redirect riêng, Qwen thật hoặc Chrome app khi cài sẵn. Không có thay đổi Voice/Wake Word hoặc yêu cầu phát sinh phí Cloud.

## File thay đổi

- Shared gồm `ToolCatalog`, `AgentProtocol`, `ToolProtocol`.
- Server gồm Flyway V5, tool registry/policy/permissions/dispatcher/results/history, `AdvancedIntents`, `AiTurns`, `ChatText` và test tích hợp.
- Agent gồm `AgentConnection`, `ToolRunner`, adapters application/audio/system/files, cấu hình folder đã duyệt, managed browser và HTTPS proxy. Agent POM thêm Playwright.
- Angular gồm model/service tool, Tools, Approval Dialog và Chat. Thêm unit test và `tests/e2e/session-05.cjs`. Cập nhật README.

## Cài bản đã kiểm thử

Bản đóng gói nằm tại `.local/session-05`. Phiên đang chạy và PostgreSQL chính chưa được đổi. Dừng **JARVIS - Server** bằng Ctrl+C và dừng Agent bằng **System Tray → Exit**. Với Agent cũ không có tray, dùng Ctrl+C trong đúng cửa sổ Agent. Giữ PostgreSQL chạy. Với stack đang dừng, khởi động PostgreSQL bằng `scripts/start-db.ps1` trước.

Từ thư mục gốc, cài Server JAR và khởi động Server trước để Flyway áp dụng V5.

```powershell
Copy-Item -LiteralPath .\.local\session-05\jarvis-server-0.0.1.jar -Destination .\jarvis-server\target\jarvis-server-0.0.1.jar -Force
.\scripts\start-server.ps1
```

Mở PowerShell khác ở thư mục gốc rồi cài Agent bằng script hiện có, có kiểm khóa và sao lưu JAR cũ. Kiểm tra **Heartbeat acknowledged** hoặc **ONLINE** trong Devices.

```powershell
.\scripts\start-agent.ps1 -InstallJar .\.local\session-05\jarvis-agent-0.0.1.jar
```

Nếu Web đang dừng, dùng `.\scripts\start-web.ps1`. Nếu cần bật Qwen, dùng `.\scripts\start-server.ps1 -Cloud` ở bước Server. Sau khi đã cập nhật hai JAR, `.\scripts\start-dev.ps1` tiếp tục chạy toàn bộ stack.
