# NEXA · Tab cá nhân 1.5.6

Bản mã nguồn 1.5.6 dành cho gói 1071, phân biệt với bản 1.5.5 trước đó. Quyền trình duyệt giữ nguyên so với 1.5.5. Thử nghiệm quyền sở hữu tab mới mặc định tắt; cần bật riêng để thử. Đây là gói nguồn để kiểm thử, chưa xác nhận sẵn sàng production.

Bản 1.5.5 giữ nguyên quyền trình duyệt của 1.5.4. Khi đã bật tự động cho thiết bị và cấp quyền công cụ, thao tác thông thường chạy ngay. Nếu Server yêu cầu duyệt, bạn vẫn phải duyệt tại NEXA. Tiện ích bỏ lần hỏi trùng cho lệnh đã được phép như chuyển tab, điều khiển video và cuộn trang. Khi chưa xác định được một đích hoặc cần hiển thị dữ liệu riêng, tiện ích vẫn yêu cầu tương tác.

- Để dừng hoặc phát tiếp, cho phép YouTube hoặc chọn tab phim và ghi nhớ trong phiên. Lệnh này xét cả tab nền. Phát tiếp cần bằng chứng video tạm dừng và đã chạy. Khi có nhiều ứng viên, chọn một dòng để duyệt. Tua 30 giây, toàn màn hình và PiP dùng tab đang được chọn.
- Trên trang kết quả YouTube, bật quyền YouTube để chọn một trong tối đa 30 video chuẩn. Nếu có nhiều kết quả phù hợp, chọn theo tiêu đề và kênh. Vị trí tính từ 1 sau khi loại quảng cáo, mục trùng và loại kết quả khác. Khi trang có nhiều danh sách không phân biệt được, chọn lại đúng trang.
- Trong Trang quen thuộc và khôi phục tab, chọn Ghi nhớ trang chủ. Chỉ lưu tên miền HTTPS do bạn xác nhận. Dùng trang không có tham số. Có thể bỏ danh sách đã lưu hoặc quên ghép đôi. Tìm trong tab được phép trước, sau đó trong danh sách này. Mở giao diện lịch sử và dấu trang khác với đọc lịch sử hoặc dấu trang. Khôi phục chỉ áp dụng cho tab phù hợp do tiện ích đóng trong vòng 5 phút khi worker còn giữ trạng thái.

## Chuyển tới tab đang phát âm thanh

Bật **Cho phép tìm tab theo tên** và quyền Điều khiển tab cá nhân. Dùng lệnh chuyển đến tab phát tiếng trong trình duyệt đã ghép. focus_playing tìm cả tab nền HTTPS. focus_playing_youtube lọc YouTube và YouTube Music. Âm thanh có thể đến từ nhạc, cuộc gọi hoặc quảng cáo. Trình duyệt có thể giữ cờ phát tiếng ít giây sau khi âm thanh dừng.

Khi có 2–20 kết quả, chọn một dòng để duyệt tại máy. Nếu có hơn 20, cần thu hẹp. Không có kết quả thì không mở trang thay thế. NEXA kiểm lại tab, cửa sổ và cờ âm thanh khi chuyển.

## Video trong phiên và Vision

Trên tab HTTPS khác, bấm biểu tượng NEXA rồi chọn **Tự chọn video trên tab này trong phiên**. Được ghi nhớ tối đa 8 tab trong phiên. Khi địa chỉ thay đổi cần chọn lại. Có thể bỏ từng tab trong danh sách. Tự chọn video xét tab đang được chọn, trừ dừng và phát tiếp. Không cần tắt tự chọn YouTube. Tab nền cần chuyển lên trước.

Mở Tìm thành phần trên trang để quét tại máy. Chọn ô trên lưới 3×3 tương ứng với vùng Vision khi ảnh chụp trọn vùng trang và chưa cuộn. Tìm liên kết tiếp theo lọc rel=next cùng nguồn trong tối đa 40 mục. Liên kết có thể là trang kế. Bấm dòng để đánh dấu, kiểm tra và tự mở nếu đúng. Vision cần đồng ý riêng trước khi gửi ảnh.

Cần Agent hỗ trợ ghép tự động, Server và Web đồng bộ. Không thay tiện ích đang chạy trên 1063 trước khi nâng Agent. Nếu cập nhật bản unpacked, nạp lại tiện ích từ đúng thư mục sau cập nhật. Trình duyệt có thể yêu cầu xác nhận quyền mới.

## Lần đầu

1. Mở trình duyệt, bấm biểu tượng NEXA và chọn **Ghép đôi với Windows**. Kiểm tra tên trình duyệt cùng mã đối chiếu trên cả hai cửa sổ. Nếu khớp, chọn **Trùng mã, ghép đôi** ở Windows trong 20 giây. Từ chối khi không tự yêu cầu hoặc có khác biệt. Không nhập khóa và không cần chạy pair.ps1.
2. Trong Cài đặt → Quyền, bật **Điều khiển tab cá nhân** cho đúng thiết bị ở chế độ Luôn hỏi. Ghép đôi không tự cấp quyền. Dòng Tiện ích trình duyệt hiển thị kết nối gần đây, có thể trễ khoảng 30 giây.
3. Có thể đóng bảng ghép đôi. Biểu tượng ON báo kết nối, II là tạm ngắt. Muốn kết nối lại, bấm biểu tượng và chọn **Kết nối lại**. Khi Agent hoặc trình duyệt khởi động lại, tiện ích tự thử lại. Nếu trình duyệt tạm dừng worker thì kết nối có thể trễ. Giữ trình duyệt đang chạy.
4. Chọn trang HTTPS bằng biểu tượng NEXA. Tùy chọn YouTube áp dụng cho tab YouTube đang được chọn trong cửa sổ thường. Tắt tùy chọn để trở về chọn thủ công. Tìm theo tên cần quyền tabs riêng. Khi chuyển trang, hãy chọn lại. Khi cần xác nhận tại tiện ích, cửa sổ duyệt hiện trong 8 giây, không trả lời nghĩa là từ chối.
5. **Ngắt kết nối** giữ khóa. **Quên ghép đôi** xóa khóa của hồ sơ tiện ích và bỏ quyền tùy chọn. Windows vẫn giữ bản DPAPI đến lần ghép lại. Ghép lại thay khóa theo họ trình duyệt nên chỉ dùng một hồ sơ cho mỗi họ. Để chặn thao tác trên thiết bị, chặn quyền ở NEXA. Nếu bị mất hồ sơ, ghép lại trên hồ sơ tin cậy để thay khóa.

## Phạm vi

- Các trang HTTPS được cấp quyền hỗ trợ tìm văn bản, cuộn, mở liên kết cùng nguồn, đọc, tóm tắt hoặc dịch cục bộ. Không hỗ trợ trang hệ thống của trình duyệt, cửa sổ ẩn danh, nhập mật khẩu hoặc đọc cookie.
- Tua, dừng, phụ đề, tốc độ và PiP có thể dùng với một video HTML5 hiện rõ, có controls, không mã hóa, ngoài iframe. Phát tiếp và chuyển video chỉ dành cho YouTube tương thích. Chưa hỗ trợ mọi trình phát trên web.
- Tiện ích lưu CryptoKey không cho xuất trực tiếp trong IndexedDB của hồ sơ. Chỉ trạng thái kết nối và kết quả dạng mã đi qua Agent, không gửi nội dung trang cho AI. Không dùng trên trang chứa thông tin nhạy cảm.
- Xem tài liệu [quyền activeTab](https://developer.chrome.com/docs/extensions/develop/concepts/activeTab) và [vòng đời service worker](https://developer.chrome.com/docs/extensions/develop/concepts/service-workers/lifecycle).
