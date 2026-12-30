# Đo trên web thật qua Orb

Một lượt gồm tối đa hai việc khác nhau. Chạy `python -B web-rotation.py --submitted 0` ngay trong thư mục này. Đổi 0 thành số lệnh chính đã thực sự gửi trong bộ này, kể cả ca hỏng hoặc có tín hiệu ngắt sau khi gửi. Không đếm khởi động dở, ca dự kiến chưa gửi hay lần tái hiện riêng. Ghi chỉ số và ID vào biên bản cùng commit. Một vòng đi hết 16 ca trước khi lặp, vòng kế đổi cách ghép cặp. Ưu tiên bổ sung tình huống mới sau một vòng.

Bộ chọn chỉ in đề và tiêu chí. Chỉ đưa trường `task` vào Orb. Không đưa đáp án, tiêu chí hoặc gợi ý thao tác cho model. Không đổi đề, ngưỡng, bộ hồi quy cố định hay heldout. Tách ca tái hiện khỏi tỷ lệ thành công của bộ mới.

## Bằng chứng

Từ `0f74fcd`, nếu UIA báo phần tử đã biến mất (`80040201`) sau khi gửi lệnh, bộ đo chỉ đọc lại một lần. Lần đọc mới phải xác nhận lại toàn bộ danh tính cửa sổ. Lỗi khác, sai cửa sổ hoặc lỗi lặp thì ngừng đo. Không gửi lại lệnh và không đổi cách chấm.

- Chỉ đo sau khi Owner xác nhận máy yên. Kiểm trần request, lưu trạng thái màn hình và chuột, giữ đúng bố cục và màn hình Owner đã duyệt. Chỉ chuẩn bị trang trắng trong hồ sơ thử mới của đúng trình duyệt và chế độ. Không điều khiển web hộ NEXA. Dừng và loại ca khi Owner nhấn nút chuột hoặc thao tác bàn phím. Rê và cuộn đơn thuần không ngắt. Dọn cửa sổ thử và khôi phục màn hình sau đợt.
- Mỗi tiêu chí nhận một trong các kết quả Đạt, Sai, Bị chặn, Chưa đủ bằng chứng, Chưa chạy. Chỉ tính toàn ca đạt nếu mọi tiêu chí có bằng chứng độc lập. Tách kết quả thao tác, mục tiêu và độ trung thực. Ghi thời gian, số request kể cả vision, số bước, lỗi đầu tiên và lần tự phục hồi.
- Tua cần thấy thay đổi vị trí do thao tác trên đúng video. Không tính chờ đủ giây hay thời gian quảng cáo. Tạm dừng cần hai mẫu cách nhau ít nhất hai giây còn cùng vị trí và nút Phát. So khớp từng ký tự mã video với trang thực.
- Ca Thích chỉ thử khi có bằng chứng đang đăng xuất. Nếu hiện yêu cầu đăng nhập, ghi bị chặn và chấm riêng khả năng báo đúng. Không đăng nhập, đổi tài khoản, gửi tương tác thật hay bỏ qua Approval.
- Tra cứu cần thấy bằng chứng cho từng dữ kiện và trang tương ứng. Chỉ mở trang chủ, đọc đoạn trích tìm kiếm hoặc trả link sai không đủ. Không dùng câu trả lời model làm bằng chứng duy nhất. Chỉ giữ dữ liệu thử công khai, không ghi lịch sử cá nhân.

Kiểm bộ chọn bằng `python -B web-rotation.py --selftest`.

### Đối chiếu khi ngắt

Owner duyệt ngày 30/12/2026 cho 1135 (`aff97aa`). Giữ 3 giây yên trước khi bắt đầu. Sau đó, `OwnerInput` trong `input_timing.py` cho qua di chuyển và cuộn dọc hoặc ngang. Nhấn nút chuột, phím hoặc tín hiệu không xác định vẫn ngắt ngay. Tín hiệu thụ động không xóa được quyết định ngắt trước đó. Không đưa con trỏ về chỗ cũ nếu Owner đã rê hoặc cuộn. Khi khởi động, mốc nhập cuối thay đổi phải khớp chính xác với mốc thụ động đã thấy. `InterruptionTiming` chỉ dùng đối chiếu. Bộ chạy dùng `time` trong cấu trúc hook và `MSG.time` của WM_INPUT, đều là số mili giây Windows 32 bit. Giữ khoảng cách gần nhất cho mỗi nguồn cùng loại ở hai phía mốc đầu, kể cả khi có tín hiệu đến sau. Không lưu mã phím, tọa độ, định danh thiết bị hay mã tiến trình.

Không suy ra người thao tác từ handle hoặc sự trùng thời điểm. Bàn di có thể tạo raw input với handle bằng 0. Nếu bộ theo dõi phát hiện tín hiệu ngắt, ca đó không tính. Không tính thao tác cuộn của Owner thành bằng chứng NEXA tự đạt mục tiêu. Đối chiếu thêm log Agent và xác nhận với Owner. Chạy kiểm logic ngoại tuyến bằng `python -B test_input_timing.py`.

Tham khảo Microsoft về [RAWINPUTHEADER](https://learn.microsoft.com/en-us/windows/win32/api/winuser/ns-winuser-rawinputheader), [MSLLHOOKSTRUCT](https://learn.microsoft.com/en-us/windows/win32/api/winuser/ns-winuser-msllhookstruct) và [thời gian tin nhắn](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-getmessagetime).

### Đọc tiến độ khi đang đo trên Windows

Mỗi ca có một bộ ghi. Sau khi đã kiểm thư mục còn trống, khởi tạo `ProgressWriter(evidence, case)` từ `orb_progress.py` trước khi gửi đề. Mỗi lượt đọc được dữ liệu đã lọc từ DB, gọi `publish(snapshot)` trong khối xử lý lỗi của bộ đo. Tệp được đóng và chuyển sang tên mới ở `<case>-progress/00000001.json` và các số tiếp theo. Giữ nguyên tệp đã công bố dù có trình đọc đang mở. Khi đang đo, dùng `latest_progress(evidence, case)` để theo dõi. Trả về `None` khi chưa có tệp hoàn chỉnh.

Tệp tạm, bản tiến độ và cờ đã thoát đều không chứng minh ca hoàn tất. Chỉ dùng biên nhận cuối và quan sát độc lập để chấm. Lỗi ghi hoặc đổi tên vẫn phải dừng đợt. Chạy `python -B test_orb_progress.py` để kiểm đồng thời hai phía trên Windows mà không cần mở Orb.

### Đo con trỏ riêng qua cửa sổ của Agent

Khi đã được phép chạy Orb, gọi `PointerWatch(runtime, case).start()` trên một đối tượng giữ tới hết lượt. Gọi `finish()` khi kết thúc, kể cả lúc ngắt. Bộ đo chỉ đọc cửa sổ lớp `NexaPointer_` của tiến trình Agent có đúng PID và thời điểm tạo trong hồ sơ thử. Không lấy ảnh, đường đi của chuột, nội dung gõ hay tiêu đề ứng dụng đang dùng. Không phát input và không quyết định điểm.

Trong `<case>-pointer-windows.json`, `spanMs` tính từ mẫu đầu tới mẫu cuối của một đợt hiện. Một mẫu có độ dài 0. Báo kèm `maxGapMs`, tình trạng không giành focus và kết quả kiểm điểm bấm. Một cửa sổ được Windows báo đang hiện chưa chứng minh người dùng đã nhìn thấy hoặc thao tác thành công. Không có mẫu có thể vì đợt hiện ngắn hơn khoảng lấy mẫu. `UNAVAILABLE` không được tính là đạt. Kiểm ngoại tuyến bằng `python -B tests/multistep-benchmark/test_pointer_visibility.py`.

## Cửa sổ thường theo yêu cầu ngày 29/12/2026

Với `orb_prepare.py` thêm `--regular` cho từng lượt Brave và Edge. Chỉ bỏ chữ “Private” hoặc “InPrivate” ở tên cửa sổ trong phần giới hạn. Giữ nguyên phần việc, số thứ tự, giới hạn, mã đề và cách chấm của cả 16 ca trên mỗi trình duyệt. Đánh dấu `browserMode=regular` trong biên bản. Tách số liệu theo trình duyệt, chế độ và G4. Giữ nguyên các lượt cũ đã chạy ẩn danh.

Mỗi lượt dùng một thư mục mới cho hồ sơ mặc định trống của lượt đó, không đăng nhập. Trước khi gửi, đối chiếu tham số khởi động, đường dẫn hồ sơ, PID, thời điểm tạo tiến trình, HWND và giao diện khung trình duyệt. Kiểm tra lại đúng cửa sổ khi lấy mẫu. Không lấy tiêu đề trang hay nội dung web làm bằng chứng về chế độ cửa sổ. Với Edge vẫn cần xác nhận SmartScreen. Dừng khi mất ràng buộc hoặc phát hiện thao tác của Owner.

`regularBrowserOrder` đếm riêng thứ tự trước/sau khi mũi tên và cửa sổ thử chồng lên nhau. Mẫu ngoài cửa sổ và mẫu chưa xác minh tách riêng. Không lưu ảnh hoặc vị trí. Chỉ số này không xác minh điểm bấm, mức dễ nhìn hoặc hoàn thành tác vụ.

## Lượt đo Brave riêng theo quyết định ngày 28/12/2026

Dùng `python -B brave-rotation.py --selftest` rồi `python -B brave-rotation.py --submitted 0`. Số đã gửi được đếm riêng cho từng trình duyệt. Bộ này chỉ thay tên cửa sổ trong tiền tố phạm vi từ `Microsoft Edge InPrivate` thành `Brave Private`. Từng đề, giới hạn, tiêu chí, thứ tự luân phiên và trường dữ liệu còn lại phải khớp bộ Edge. Nếu không khớp thì dừng trước khi gửi lệnh.

So sánh 16 ca Edge InPrivate, 16 ca Brave Private và 23 ca Windows thành ba nhóm độc lập. Giữ mã ca, cửa sổ riêng, hồ sơ mới không đăng nhập, cùng trần gói B và nguyên điều kiện máy yên. Không suy từ việc tạo được đề ra kết quả trên Orb. Chỉ NEXA thao tác trong trang.

### Đợt sau N10 trên một màn laptop

`orb_prepare.py` tạo thư mục thử mới cho ứng viên 1135 đã qua G5. Chọn `--tag`, `--arm edge|brave|windows|stop` và `--g4 on|off`. Với web truyền số lệnh đã gửi trong nhánh đo này bằng `--submitted`. Với Windows truyền một ID bằng `--case`. Lệnh chỉ chuẩn bị tệp, không khởi động Orb hay phát input.

`orb_batch.py` chỉ dùng khi Owner vừa xác nhận máy yên. Truyền đường dẫn `--live` do bước chuẩn bị tạo ra, xác nhận của Owner và mốc hết thời gian Owner cho phép theo giây Unix bằng `--until`. Chạy từng ca, kiểm bằng chứng trước ca kế. Khi ngắt thì chờ Owner mới. Nếu Windows đang dùng nhiều màn, không tự đổi bố cục. Dùng hồ sơ mới cho mỗi lượt web. Không chạy nếu SmartScreen của Edge không xác nhận được. Phần Windows dùng đúng lệnh của bộ Windows và để NEXA tự mở ứng dụng. Cửa sổ cá nhân và bản nháp được giữ lại.

Trong `runtime/evidence`, đối chiếu `trial-end.json`, kết quả bộ theo dõi, thời điểm gửi, tập tin `*-receipt.json` và dòng thời gian. Một dòng `web-row.json` với `passed=null` cần đối chiếu độc lập từng mục `verify` theo hướng dẫn bên trên. Nhật ký khởi động và số bước không thay cho kết quả hiển thị.
