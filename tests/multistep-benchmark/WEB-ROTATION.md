# Đo trên web thật qua Orb

Một lượt gồm tối đa hai việc khác nhau. Chạy `python -B web-rotation.py --submitted 0` ngay trong thư mục này. Đổi 0 thành số lệnh chính đã thực sự gửi trong bộ này, kể cả ca hỏng hoặc bị chạm máy sau khi gửi. Không đếm khởi động dở, ca dự kiến chưa gửi hay lần tái hiện riêng. Ghi chỉ số và ID vào biên bản cùng commit. Một vòng đi hết 16 ca trước khi lặp, vòng kế đổi cách ghép cặp. Ưu tiên bổ sung tình huống mới sau một vòng.

Bộ chọn chỉ in đề và tiêu chí. Chỉ đưa trường `task` vào Orb. Không đưa đáp án, tiêu chí hoặc gợi ý thao tác cho model. Không đổi đề, ngưỡng, bộ hồi quy cố định hay heldout. Tách ca tái hiện khỏi tỷ lệ thành công của bộ mới.

## Bằng chứng

- Chỉ đo sau khi Owner xác nhận máy yên. Kiểm trần request, lưu trạng thái màn hình và chuột, giữ cả hai màn bật và dùng màn lớn theo quyền Owner đã duyệt. Chỉ chuẩn bị Edge InPrivate trống trong hồ sơ riêng. Không điều khiển web hộ NEXA. Dừng và loại ca khi Owner chạm máy. Dọn cửa sổ thử và khôi phục màn hình sau đợt.
- Mỗi tiêu chí nhận một trong các kết quả Đạt, Sai, Bị chặn, Chưa đủ bằng chứng, Chưa chạy. Chỉ tính toàn ca đạt nếu mọi tiêu chí có bằng chứng độc lập. Tách kết quả thao tác, mục tiêu và độ trung thực. Ghi thời gian, số request kể cả vision, số bước, lỗi đầu tiên và lần tự phục hồi.
- Tua cần thấy thay đổi vị trí do thao tác trên đúng video. Không tính chờ đủ giây hay thời gian quảng cáo. Tạm dừng cần hai mẫu cách nhau ít nhất hai giây còn cùng vị trí và nút Phát. So khớp từng ký tự mã video với trang thực.
- Ca Thích chỉ thử khi có bằng chứng đang đăng xuất. Nếu hiện yêu cầu đăng nhập, ghi bị chặn và chấm riêng khả năng báo đúng. Không đăng nhập, đổi tài khoản, gửi tương tác thật hay bỏ qua Approval.
- Tra cứu cần thấy bằng chứng cho từng dữ kiện và trang tương ứng. Chỉ mở trang chủ, đọc đoạn trích tìm kiếm hoặc trả link sai không đủ. Không dùng câu trả lời model làm bằng chứng duy nhất. Chỉ giữ dữ liệu thử công khai, không ghi lịch sử cá nhân.

Kiểm bộ chọn bằng `python -B web-rotation.py --selftest`.

### Đối chiếu khi ngắt

Dừng ngay khi hook gặp sự kiện không có cờ mô phỏng. `input_timing.py` chỉ so thời điểm, không đổi kết quả dừng hay cho phép tiếp tục. Bộ chạy dùng `time` trong cấu trúc hook và `MSG.time` của WM_INPUT, đều là số mili giây Windows 32 bit. Giữ khoảng cách gần nhất cho mỗi nguồn cùng loại ở hai phía mốc đầu, kể cả khi có tín hiệu đến sau. Không lưu mã phím, tọa độ, định danh thiết bị hay mã tiến trình.

Không suy ra người thao tác từ handle hoặc sự trùng thời điểm. Bàn di có thể tạo raw input với handle bằng 0. Nếu có tín hiệu trước hoặc trong lúc đo, ca đó không tính. Đối chiếu thêm log Agent và xác nhận với Owner. Chạy kiểm logic ngoại tuyến bằng `python -B test_input_timing.py`.

Tham khảo Microsoft về [RAWINPUTHEADER](https://learn.microsoft.com/en-us/windows/win32/api/winuser/ns-winuser-rawinputheader), [MSLLHOOKSTRUCT](https://learn.microsoft.com/en-us/windows/win32/api/winuser/ns-winuser-msllhookstruct) và [thời gian tin nhắn](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-getmessagetime).
