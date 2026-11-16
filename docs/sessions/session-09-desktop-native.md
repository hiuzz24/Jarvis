# Session 09 · JARVIS Desktop Windows x64

**PARTIAL.** JARVIS Desktop dùng Tauri 2.12.5, Tauri CLI 2.12.4, Single Instance 2.5.5 và Rust 1.100.0 x64 MSVC. Dependency Rust được khóa trong Cargo.lock. WebView2 157.0.4341.46 có sẵn trên máy kiểm thử.

## Chạy và cấu hình

Bản Desktop là ứng dụng Win32 với tray và một WebView2. Bản production đóng gói nguyên kết quả Angular 21, giữ nguyên nguồn Agora. WebView tải assets từ gateway nội bộ trên 127.0.0.1:8080. Gateway chuyển tiếp API đến Server ở 8081, giữ status, CSRF header, cookie và stream SSE. Gateway kiểm tra Host, Origin và Fetch Metadata, có CSP và giới hạn IPC. Server tiếp tục kiểm tra Owner, CSRF và nguồn truy cập. Agent giữ kết nối xác thực riêng. Các action OS vẫn đi qua Server và Agent.

Desktop gọi launcher ở chế độ ẩn với `-Desktop -NoBrowser`. Launcher kiểm tra DB, tiến trình Server và heartbeat Agent trước khi gateway cho qua API. Desktop không cần Angular dev server hoặc npm. Launcher dùng Java 21 đi kèm bộ cài để chạy JAR khi cần, đồng thời tiếp tục nhận diện hai JAR đã chạy của workspace. Giữ PostgreSQL Compose, Owner account, cấu hình Qwen và credential Agent hiện có. Cài đặt lần đầu trên máy khác cần chuẩn bị workspace runtime, database và pairing. Đường dẫn mặc định là `D:\jarvis`. Có thể đặt biến User `JARVIS_DESKTOP_ROOT` sang đường dẫn tuyệt đối của workspace runtime tin cậy.

Đóng cửa sổ sẽ ẩn xuống tray. Menu tray có Mở, Ẩn, kết quả kiểm tra khởi động, Cửa sổ nhỏ, Cửa sổ đầy đủ và Thoát. Compact dùng cùng WebView và hội thoại. Thoát Desktop giữ Server/Agent dùng chung cho phiên khác. Tùy chọn autostart, phím tắt toàn cục và tự phục hồi Desktop sau sự cố nằm ngoài bản nghiệm thu này. Dùng `jarvis.cmd` để khởi động hoặc phục hồi stack và áp dụng bản staged khi đã duyệt. Desktop không áp dụng update hay migration trong lúc mở.

## Build và phân phối

Từ `D:\jarvis`, chạy `powershell -ExecutionPolicy Bypass -File .\jarvis-desktop\build.ps1 -Installer` trên máy build có Rust, C++ Build Tools, Node 24 và JDK 21. Script build Angular production, tạo Java runtime với jlink rồi gọi Tauri CLI. Bộ cài NSIS dùng WebView2 bootstrapper khi cần, hỗ trợ Start Menu và được phát hành unsigned. SHA-256 xem trong thư mục release. Khi gỡ Desktop, giữ workspace, database và DPAPI. Khi rollback Java runtime, dùng các JAR đã sao lưu bởi `jarvis.cmd` cùng Flyway V10.

## Nghiệm thu

- **PASS** Tauri release build Windows x64, Angular production build, NSIS build và cài im lặng ở thư mục thử. Executable, Java runtime và Agora assets xuất hiện đúng vị trí sau cài đặt.
- **PASS** Bản release portable tạo tiến trình WebView2, phục vụ Agora assets và CSP trên gateway, kiểm tra Server/DB/Agent bằng launcher, và thoát tiến trình thứ hai với mã 0 khi instance đầu vẫn chạy. Log: `desktop-windows.log`.
- **PASS** Maven clean verify, 51 Server và 14 Agent thành công, hai test tùy chọn bỏ qua. Runtime Owner tiếp tục dùng Flyway V10 và cặp 08.2 trong quá trình nghiệm thu.
- **NOT VERIFIED** Screenshot/visual layout qua công cụ Computer Use do kernel Windows báo OS error 3 khi khởi tạo. DPI, Voice/Tools trực tiếp trong WebView2, tray quit, recovery khi mất DB và vòng đời uninstall toàn diện cần lượt kiểm thử riêng. Không có luồng OAuth Desktop trong bản này.

Bản portable nằm trong `D:\jarvis\.local\session-09`. Khi chạy portable, giữ `angular` và `java` cạnh executable. Bộ cài `JARVIS_0.9.0_x64-setup.exe` nằm cùng thư mục.

- [Tauri Windows prerequisites](https://v2.tauri.app/start/prerequisites/)
- [Tauri Single Instance](https://v2.tauri.app/plugin/single-instance/)
- [Tauri Windows installer](https://v2.tauri.app/distribute/windows-installer/)

