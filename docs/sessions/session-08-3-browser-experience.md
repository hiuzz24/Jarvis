# Session 08.3 · Browser Experience

**PARTIAL.** Session 08.2 đang hoạt động với Flyway V10 tại thời điểm audit. Nguồn trước sửa được chụp riêng. Bản 08.3 dùng nguyên Flyway V10 và được đặt staged để Owner duyệt qua `jarvis.cmd`.

## Điều hướng và quyền

Luồng 08.2 lập hai bước cho “Mở YouTube ở Brave và tìm Trực Tiếp Game”. Bước đầu mở phiên managed vì có bước tìm tiếp theo. 08.3 phân loại mẫu tìm kiếm đơn giản trước khi tách các bước. Spring URI builder mã hóa query UTF-8 và giữ cụm “Java và Kotlin”. Agent và Server kiểm tra URL điều hướng theo danh sách đích cố định. Brave hoặc Edge nhận URL như đối số của executable đã xác minh. Lệnh không truyền profile, cookie, cờ debug hay Playwright.

Một lần tìm đơn giản tạo một yêu cầu điều hướng. Trusted Scope YouTube home hiện có vẫn khớp đúng URL cũ. URL tìm kiếm mới yêu cầu Approval. Kết quả normal chỉ xác minh Agent đã gửi địa chỉ tới trình duyệt. Việc Brave đưa URL vào cửa sổ hoặc tab nào do trình duyệt quyết định. Lệnh không đọc thông tin đăng nhập để xác định profile.

Agent 08.3 công bố capability `browser_navigation_v11` để Server chỉ gửi URL mở rộng khi Agent hỗ trợ. Nhánh DOM và media vẫn dùng công cụ riêng và isolation hiện có. Mẫu yêu cầu kênh trả yêu cầu cung cấp URL chính xác khi chưa xác minh được. Tra cứu danh tính kênh và video mới nhất chưa triển khai. Play, Pause và Resume video thật vẫn cần nghiệm thu.

## Kiểm thử và rollback

**PASS** Maven clean verify, Angular production build và Windows E2E routing. Edge tìm Java trong 1.170 ms. Brave nhận URL UTF-8 của “Trực Tiếp Game” trong 1.333 ms với một Approval và không có tab managed trong kết quả. Idempotency, Trusted Scope sau Server restart và Deny sau revoke được xác minh. Browser tự chọn profile, window và tab. **NOT VERIFIED** so sánh profile/window/tab trong các cấu hình nhiều profile. **PARTIAL** managed playback tìm được video thật nhưng trả PLAYBACK_TIMEOUT. Log nằm trong evidence của bản staged. Sau khi chọn cập nhật, có thể trở về cặp JAR cũ cùng Flyway V10 bằng bản sao do launcher tạo. Dừng Agent và Server trước khi đổi cặp JAR, đối chiếu SHA-256, rồi khởi động Server trước Agent. Dữ liệu và các quyền đang lưu vẫn nằm trong database hiện tại.

