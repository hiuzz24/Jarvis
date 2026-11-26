# Bàn giao Session 11B

Bắt đầu từ candidate nexa-session-11a-functional-foundation, sequence 1029, V14. Source candidate nằm dưới .local/session-11a-work/src, patch và hash nằm trong candidate. Dùng git apply --check trên baseline 1028 trước khi đưa patch vào checkout cách ly. Không chạy EXE trực tiếp cạnh production vì mặc định native launcher tìm D:\jarvis.

Từ D:\jarvis, đặt JAVA_HOME thành JDK 21, NODE_PATH thành D:\jarvis\tests\e2e\node_modules và NEXA_TEST_DB_PASSWORD thành mật khẩu DB QA cổng 55452. Chạy node .local/session-11a-work/src/tests/e2e/session-11a-native.cjs. Harness chạy workspace riêng với stub launcher kiểm health, WebView2 profile riêng, JAR V13 và V14 trên cùng schema QA mới, không gọi cloud. Dùng PowerShell 5.1 chạy tests/release/session-11a-install.ps1 với -Bundle trỏ gói để thử cài filesystem sandbox.

Giữ contract trong session-11b-ui-contracts.md. Dùng approved local reference. Không đổi quyền Cloud, Tool Registry, auth, CSRF, Tauri origin gate hoặc idempotency chỉ để điều chỉnh presentation.

Checklist hardware khi Owner có thể tham gia. Mở Workspace và đăng nhập QA. Xác nhận mic mặc định tắt. Bật chạy nền và Always Listening theo lựa chọn, ẩn Workspace, giữ app khác foreground. Nói Nexa và Hey Nexa riêng 20 lần mỗi nhóm, thêm 20 từ thường. Đo PCM/activation latency, false trigger, CPU/RAM và theo dõi xem có mở cửa sổ trùng. Khi Ambient xuất hiện, nói một câu tiếng Việt và xác minh partial, final, pause, cancel, mic denied và khóa máy. Dùng Gemini/Qwen thật và TTS chỉ trong lượt có consent và hạn mức được Owner cho phép. Kiểm tra nghe được audio, Stop, tự ẩn, restore đúng hội thoại, không phát lại request, deny/allow và kiểm Brave/YouTube search giữ nguyên browser. Lặp khi Agent disconnect, app Exit và chạy lại.

Các điểm ưu tiên trước nghiệm thu đầy đủ. Kiểm tra wake cho hai cụm từ thật, chất lượng ASR giọng Việt, audio playback, scope search thực trên Brave và duplicate approvals ở nhiều cửa sổ. Quay về báo cáo Session 11A để lấy test results và hạn chế.
