# NEXA 1135 thử cô lập, tối 26/12/2026

## Phạm vi

Nhánh `duet/windows-integration-20261225`. Mốc thời gian trong báo cáo theo UTC+7. Bản cài 1134 và DB production không tham gia. Với các lượt DeepSeek, driver chỉ gửi lệnh qua Orb trên màn laptop. Kiểm tra kết quả bằng quan sát ngoài model. Các lượt này bật G4 ở runtime, chưa so với tắt G4. Không mở Edge, ứng dụng chưa xác nhận vị trí hay các ca giữ riêng. Không tự dùng lại Notepad chứa bản nháp để đo.

## Đã kiểm

| Gói | Đã quan sát | Phần không tính | Ledger |
| --- | --- | --- | --- |
| 81c00f2 | 10/10 lượt đầu, 5/5 ca đã chấm ở lượt hai. Tổng 74 request cho 15 ca | 3 lần chưa gửi tới Orb, mỗi lần 0 request. Dừng ca gõ thứ hai sau 46 request do thao tác lịch sử bất thường | 2944 → 3064 |
| 8438b32, đợt đầu | Mở Máy tính 6,8 s và Paint 3,9 s, đều 2 lượt | Có input bên ngoài khi đang cộng, Owner xác nhận có chạm. Tách cả đợt khỏi mốc đo lại | 3064 → 3076 |
| 8438b32, đo lại | Mở Máy tính 9,1 s và Paint 3,9 s, đều 2 lượt | Tín hiệu không có cờ mô phỏng khi bộ đo đang chấm phép cộng. Chưa biết nguồn, Owner xác nhận không chạm | 3076 → 3090 |

Ca cộng đợt hai có 10 request, 1 lần mở, 8 lần đọc UIA và 6 lần bấm qua con trỏ ảo. Kết quả **122** đã xuất hiện lúc 22:47:04,889 và còn trên cửa sổ khi lấy mẫu cuối lúc 22:47:11,482. Bộ đo bị ngắt sau mẫu cuối 953 ms. Không cộng ca này vào tỷ lệ đạt. Log Server ghi 13,882 s ở model, 4,556 s quan sát, 4,474 s dispatch, 0,101 s kiểm tra và duyệt, 0,016 s xác minh. Đây là tổng thời gian các chặng được ghi, không phải toàn bộ thời gian qua Orb.

Đã tách DB và dọn tiến trình từng đợt. Đóng đúng hai cửa sổ Máy tính còn lại sau khi ngắt. Với Notepad, đã bỏ đúng một tab được Owner chỉ định, giữ 14 tab khác. Không có bằng chứng để kết luận nội dung các tab trước lúc Notepad khôi phục.

## Điều chưa biết và cách đo tiếp

- Bộ theo dõi ban đầu chỉ biết có ít nhất một tín hiệu không mang cờ mô phỏng. Không quy tín hiệu đó cho Owner. Ba lần đọc UIA trong 35 giây thụ động không tái hiện. Khi đo tiếp, đối chiếu loại sự kiện với header Raw Input, không lưu phím hay tọa độ. Vẫn dừng ngay khi có tín hiệu chưa xác định.
- Các ca có thể bị loại kể cả khi app báo hoàn tất. Tách kiểm việc gửi lệnh, kết quả hiển thị và điểm được ghi trọn vẹn.
- Các sửa lịch sử chỉnh sửa và bộ đo Stop ở [FIXES, mục 29–31](FIXES-20261225.md) có test offline. Chưa đủ dữ liệu nghiệm thu Stop, nhường chuột hay 30 ca × 3. Xem điều kiện chạy ở [bàn giao](HANDOFF-CODEX-20261226.md).

Bằng chứng cục bộ trong `1135-fixes/81c00f2` và `1135-fixes/8438b32/codex`, gồm `incident-notepad.json` trong thư mục codex của bản đầu, `interrupt-review.json`, `passive-check.log` và hai thư mục `nonweb-interrupted*`. Không đẩy nhật ký thô lên GitHub.

## Đổi phạm vi theo yêu cầu Owner lúc 23:05

Dừng toàn bộ ca Máy tính, gồm cả câu phủ định về ứng dụng này. Giữ số liệu đã đo trong lịch sử. Không đổi câu lệnh, không thay mẫu số để công bố hoàn tất bộ cũ. Ưu tiên tìm video thật, tìm thông tin và đối chiếu nguồn.

- Đợt sau khi kiểm yên trước khi mở Orb có 6 kết quả chấm trọn vẹn. Hai lần 37 + 85 đạt trong 27,2 và 25,8 giây, 9 lượt mỗi lần. Một lần 125 × 48 đạt trong 29,2 giây, 10 lượt. Ba câu phủ định hoặc kể việc cũ không phát hành động. Đã xác minh tổng cộng 8/21 lượt ở loạt đo lại, không có báo hoàn tất sai trong 8 lượt. Hai lỗi tìm ô nhập Orb tiêu tốn 0 request và không tính điểm.
- Đã dừng ở lần nhân tiếp theo khi có tín hiệu di chuyển. Owner xác nhận có chạm lúc 23:04:40. Không tính lần bị ngắt. Ledger từ 3090 tới 3124, gồm 31 request của 6 lượt chấm được và 3 request trong ca ngắt. Không có bằng chứng cho phép quy lần ngắt 22:47:12 cho Owner.
- Đã kiểm riêng màn hình theo pixel vật lý. Khi cả hai đang bật, laptop có x từ −1920 tới trước 0, màn rời có x từ 0 tới trước 1920. Bản 3264cb6 có log b-web-history-1-candidate-agent.out.log ghi khung Chrome_WidgetWin_1 tại (−8,−8), kích thước 1936 × 1048 và điểm bấm (330,322). Có tương tác trên màn rời. Hai cờ từ web-open không đủ để kết luận vị trí từng cửa sổ do giá trị x = −1 còn đại diện cho khung rỗng. Không mở trình duyệt để dò.
