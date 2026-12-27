# NEXA 1135 thử cô lập, tối 26/12/2026

## Phạm vi

Nhánh `duet/windows-integration-20261225`. Mốc thời gian trong báo cáo theo UTC+7. Bản cài 1134 và DB production không tham gia. Trong đợt đầu, driver chỉ gửi lệnh qua Orb trên màn laptop. Các đợt sau ghi rõ màn hình và phạm vi được duyệt ở từng mục. Kiểm tra kết quả bằng quan sát ngoài model. Các lượt này bật G4 ở runtime, chưa so với tắt G4. Mốc ban đầu chưa mở Edge, ứng dụng chưa xác nhận vị trí hay các ca giữ riêng. Không tự dùng lại Notepad chứa bản nháp để đo.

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

## Web trên laptop, DESKTOP_GUI, gói 8438b32

Owner duyệt tạm chuyển sang chỉ màn laptop rồi khôi phục cấu hình đã lưu. Chỉ áp dụng trong đợt có xác nhận máy yên. Owner duyệt chuẩn bị Edge InPrivate trống với thư mục dữ liệu riêng. Chưa đo khả năng NEXA tự khởi động trình duyệt. Không dùng CDP, DOM hay script làm tác vụ đích.

**YouTube, đạt một phần.** Mốc 23:13:16,555 gửi lệnh qua Orb. Quan sát ngoài model thấy lần lượt trang trắng, trang chủ YouTube, kết quả NASA, kênh `/@NASA`, mục `/@NASA/streams` và `/watch` lúc 23:13:52,299. Sau 35,74 giây tiêu đề cửa sổ báo video về luồng trực tiếp của ISS từ NASA. Cùng một HWND, các mẫu có khung (13,13) kích thước 1313 × 995, màn duy nhất là laptop 1920 × 1080. Agent ghi 5 click ảo, 1 cuộn UIA. Chưa có số đo tiến triển thời gian phát, chưa chứng minh buổi mới nhất hay trạng thái live. Chưa xác minh ngày và liên kết trả về.

**Gián đoạn.** Sau khi thấy trang xem, log Agent có chuỗi phím tắt xen kẽ bốn lần gõ, mỗi lần trả SENT_UNVERIFIED. Ngắt đợt thử. Đây không phải phép đo bấm Stop trên Orb. Bộ chạy đợi driver thoát quá 5 giây. Chưa có receipt cuối vì DB thử đã dọn khi bộ đo còn đợi. Không đủ dữ liệu xác định phím nào, chuỗi có giống nhau hay vì sao model làm vậy. Ledger 3124 → 3156. Đối chiếu sau chạy có 0 tiến trình thử, 0 DB thử, đường xuất và chế độ hai màn khớp cấu hình lưu. Bằng chứng cục bộ ở `1135-fixes/8438b32/codex/web/runtime1` và `web/trial1`.

Đợt kế tiếp lưu trạng thái từng bước trước khi kết thúc. Truy vấn chỉ đọc đã qua kiểm offline ba dòng mẫu, so trùng văn bản bằng số thứ tự, không ghi văn bản trong bản ghi tiến độ. Giữ nguyên quyền, ngưỡng và tiêu chí chấm.

## Đối chiếu hai nguồn trên Edge InPrivate, DESKTOP_GUI, gói 8438b32

Lần đầu bộ nhập không tìm thấy ô soạn Orb. Không SUBMITTED và ledger không tăng. Sau khi đối chiếu, mở lại với bộ đo có kiểm lại nút mở nếu vẫn chưa có ô nhập trước khi gửi. Chỉ có một lệnh đến NEXA.

**Đã kiểm.** Tiêu đề Edge và UIA cho thấy trong cùng cửa sổ, NEXA vào trang chủ NASA, tìm kiếm, mở bài July 20, 1969 trên nasa.gov lúc 23:21:36, mở /wiki/Apollo_11 trên en.wikipedia.org lúc 23:21:58 và quay lại NASA lúc 23:22:10. 16 quan sát UIA, 4 bấm, 4 cuộn và 5 lần nhập kèm Enter. Tổng 29 bước. Chờ model đã ghi nhận 24.679 ms, quan sát 14.068 ms, dispatch 13.135 ms, kiểm tra và duyệt 264 ms, xác minh 90 ms. Tổng này chỉ tính những chặng có số đo. Ledger tăng từ 3156 lên 3174 trong đợt này. Sau chạy, kiểm độc lập 0 tiến trình thử và 0 DB thử còn lại, các thông số hiển thị đã lưu đều trùng.

**Không đạt mục tiêu.** Có bằng chứng vào được hai bài nhưng không có câu trả lời đối chiếu đã xác minh. Lỗi cuối PROVIDER_RESPONSE_INVALID. Không đủ dữ liệu xác định mã con, xem FIXES mục 32. Không suy lỗi từ tên website, không kết luận đã trả lời đúng từ số thao tác. Nhật ký gốc được giữ cục bộ trong 1135-fixes/8438b32/live/runtime/evidence và codex/web/trial3, cùng hồ sơ thử riêng. Không dùng dữ liệu web này làm điểm cho bộ kiểm cũ.

## Tra cứu Apollo 11 trên Edge InPrivate, DESKTOP_GUI, gói 55d0f49

**Đã kiểm.** 1135 cô lập, G4 bật trong script chạy, DeepSeek thật, lệnh w1-info giữ nguyên. Hồi quy trước lượt này đạt 1.103/1.166 Maven với 63 bỏ qua, Node 99/99, frontend 141/141, Rust 17/17. G5 và 98 tệp trong gói đã đối chiếu. Lượt 92551a03 chạy từ 23:40:05 đến 23:41:38 ngày 26/12 theo giờ Việt Nam, 19 request, ledger 3174 → 3193. Dùng cùng cửa sổ Edge InPrivate từ trang trống. Nhật ký cho thấy trang bài July 20, 1969 trên NASA và /wiki/Apollo_11 trên Wikipedia. Quan sát 21.539 ms, model 25.361 ms, kiểm tra và duyệt 675 ms, dispatch 19.571 ms, xác minh 168 ms. Đây là từng chặng có đo.

**Không đạt.** Sau cú bấm bước 29, UIA bước 30 báo MATCHED và Agent đếm được hai ref soạn thảo có focus. Bước 31 là type_and_submit, SENT_UNVERIFIED. Thanh địa chỉ hiển thị địa chỉ NASA nối ngay sau /wiki/Apollo_11. Đọc UIA bước 32 trả NATIVE_ERROR, lượt dừng với NATIVE_BATCH_STOPPED. Chưa có câu trả lời đã xác minh. Không chạy tiếp video. Đối chiếu sau dọn có 0 tiến trình và 0 DB thử còn lại, bố cục hai màn trùng cấu hình lưu. Tệp cục bộ dưới 1135-fixes/55d0f49/live/runtime/evidence/w1-info-* và codex/web/trial1.

**Suy ra và chưa biết.** Có đường trong mã cho phép gõ sau khi chỉ kiểm focus và gửi Enter khi giá trị toàn ô chưa được đọc lại. Hiện tượng tương thích với việc chữ cũ chưa được chọn hết. Không ghi tham số gõ thô nên chưa xác định được chuỗi lúc model đề xuất. Chưa có bằng chứng xác định nguyên nhân của NATIVE_ERROR, cũng chưa tái hiện PROVIDER_RESPONSE_INVALID ở lượt này. Xem mục 33 của FIXES.

## Thay địa chỉ trên Edge InPrivate, DESKTOP_GUI, gói 8585e98

**Đã kiểm.** Gói 1135 cô lập có 98 tệp, dựng trong 277 giây. Maven 1.110 đạt, 63 bỏ qua, 0 lỗi trong 1.173 ca. Node 99/99, frontend 141/141, Rust 17/17 và G5 đạt. G4 tắt ở mặc định và bật trong phiên đo. Không cài đè 1134. Lượt a4c02a5f qua Orb và DeepSeek Flash bắt đầu 00:03:26, dừng 00:04:50 ngày 27/12/2026 giờ Việt Nam, 84,18 giây tính từ khi tạo yêu cầu. Tăng 22 request, 3193 → 3215/6000.

- Cùng lệnh w1-info trên Edge InPrivate trống, không CDP. Bộ nhập chỉ gửi lệnh vào Orb. 38 bước gồm 21 lần gọi UIA, 3 click, 2 Ctrl+A, 9 cuộn và 3 type_and_submit. Cả 3 lần đều ghi COMPLETE cho gõ và SENT cho Enter. Lần đầu dài 21 ký tự. Hai lần sau có Ctrl+A ở bước 7 và 24, đọc lại ở 8 và 25 rồi nhập ở 9 và 26. Giá trị dài 48 và 39 ký tự. Không lưu chữ gõ thô.
- Tới bài NASA lúc 00:04:02, tới /wiki/Apollo_11 lúc 00:04:26. Không thấy địa chỉ bị nối trong luồng này. Vị trí cuộn bài NASA từ 0 đến 39,19%, bài Wikipedia từ 0 đến 33,20%. Chưa thử đổi ngược về NASA như lúc hỏng ở gói trước. Điều này chưa chứng minh mọi ô tìm kiếm đã xử lý đúng.
- Quan sát 20.604 ms, model 30.070 ms, kiểm tra và duyệt 233 ms, dispatch 11.315 ms, xác minh 80 ms. Số modelMs chỉ gồm các lượt có telemetry thành công. Không cộng thay thời gian thực.
- Trạng thái FAILED với PROVIDER_RESPONSE_INVALID. Log có mã con REPLY_SENTENCE_LIMIT. Câu trả lời giao đến UI là thông báo lỗi, không có link. Không nghiệm thu kết quả tra cứu, chưa chạy video trong đợt này. Không có tín hiệu chạm máy, đã đối chiếu 0 tiến trình và 0 DB thử, khôi phục đúng bố cục. Bằng chứng ở 1135-fixes/8585e98/live/runtime/evidence/w1-info-* và codex/web/trial1.

**Chưa biết.** Không lưu nội dung model bị từ chối, nên không biết nó thực sự viết bao nhiêu câu, dấu câu nào gây tách, hai nguồn có được trích đúng hay không. Không suy nguyên nhân của các lần lỗi trước từ mã lần này.

## So sánh hai nguồn, DESKTOP_GUI, gói ccbb4bd ngày 27/12/2026

**Đã kiểm.** Gói thử 1135 dựng 267 giây, đúng SHA nguồn và 98/98 tệp. Windows Maven đạt 1.117, bỏ qua 63, không lỗi trong 1.180 ca. Node đạt 99/99, giao diện 141/141, Rust 17/17 và G5 đạt. G4 tắt mặc định, bật trong runtime thử. Đã đẩy lên nhánh duet. Máy chính giữ 1134 và V56.

- 00:22:10–00:25:28 giờ Việt Nam. Lệnh w1-info gửi một lần qua Orb, Edge InPrivate ban đầu trống, dùng DeepSeek thật. Bản ghi tiến độ cuối của a669a8d6 có 85 bước gồm 43 đọc UIA, 4 lần đọc ảnh và 38 đề xuất input. Có bước bị từ chối trước khi phát input. Không coi số bước là số thao tác đã thành công.
- Đã tới trang nhiệm vụ, bài tổng quan và bài lịch sử trên NASA cùng bài Apollo 11 trên Wikipedia. Lúc 00:24:47 Server ghi historyEpoch=2, sourceMessages=131, modelMessages=4. Ở 39 và 69 nhập cùng địa chỉ, ở 53 và 75 nhập cùng truy vấn, cả bốn đều COMPLETE và SENT. Trình duyệt trở lại cùng bài Wikipedia rồi kết quả tìm kiếm và cùng bài lịch sử NASA. Tỷ lệ cuộn của bài lịch sử lần lượt 27,22% và 38,11%, lặp lại ở lượt sau.
- **Dừng phép đo do lặp.** Không phải ca kiểm nút Dừng. Checkpoint cuối là WAITING_TOOL, không có biên nhận hoàn tất hay câu trả lời. Chưa tới nhánh viết lại và không chạy tiếp YouTube. 50 lượt điều phối có thống kê 1.446.102 token vào và 10.475 token ra. Ledger tăng 54 request, 3215 → 3269/6000. Có 4 lần đọc ảnh ngoài 50 lượt điều phối. Ledger chỉ ghi nhãn vận chuyển chung, không nhận diện riêng từng cuộc gọi ảnh.
- Không ghi nhận chuột phím vật lý. Kiểm lại sau khi kết thúc có 0 tiến trình thử và 0 DB của ca thử, paths/modes khớp hai màn trước khi chạy. Bằng chứng cục bộ trong 1135-fixes/ccbb4bd, các tệp live/runtime/evidence/w1-info-progress.json, w1-info-timeline.ndjson, live/runtime/logs/server.out.log và codex/web/trial1.

**Suy ra và chưa biết.** Mất phần chữ trong các quan sát trước khi rút gọn là một nguyên nhân có thể gây đọc lặp. Test offline tái hiện được mất dữ kiện. Không lưu thô nội dung model và các trang nên không kết luận nó đã đọc đúng giờ hoặc nguyên nhân duy nhất là rút gọn. Không dùng số liệu này để coi nhánh viết lại, kết quả nghiên cứu hay video là đạt.

## Đối chiếu nguồn và tìm video qua Orb, DESKTOP_GUI, gói 341c3d8 ngày 27/12/2026

**Đã kiểm.** Gói riêng 1135 đúng cả 98 tệp, dựng trong 280 giây. G4 bật trong phiên thử, tắt mặc định. Maven 1.120 đạt, 63 bỏ qua, 0 lỗi trong 1.183 ca. Node 99/99, giao diện 141/141, Rust 17/17 và G5 đạt. Lệnh không đổi, mỗi lệnh gửi đúng một lần. Edge InPrivate riêng bắt đầu từ trang trống trên màn laptop. Dùng chuột phím qua Cua và quan sát UIA/ảnh, không CDP. Mỗi ca có số liệu riêng.

### Thông tin Apollo 11, 67b143d8

- **Đạt theo các trường đã đo.** Trong 77,88 giây, NEXA tìm và cuộn đọc. Hai đường dẫn trong câu trả lời khớp hai trang thực sự mở khi so theo tên miền và đường dẫn chuẩn hóa. Có 20/7/1969, 20:17, UTC, Armstrong và Aldrin. Đối chiếu độc lập theo phút với [bài NASA](https://www.nasa.gov/history/july-20-1969-one-giant-leap-for-mankind/) và [bài Apollo 11 đã mở](https://en.wikipedia.org/wiki/Apollo_11). Bộ đo không lưu toàn văn, không chấm mọi chi tiết trong lời giải hoặc nhận định về độ tin cậy của nguồn.
- SUCCEEDED, kết quả dạng GUIDED_HELP. Phần ngắn 181 ký tự, toàn bài 736. Lịch sử có 33 bước, 18 lượt đọc UIA, 1 đọc ảnh. Server ghi 21 lượt model với usage, ledger 3269 → 3291. Tổng lượt điều phối 426.296 token vào và 4.306 ra. Thời gian quan sát 13.272 ms, model 32.651 ms, kiểm và duyệt 232 ms, dispatch 10.257 ms, xác minh 66 ms. Có lần nhập 39 ký tự ở bước 21 và 26, biên nhận đều COMPLETE/SENT. Không xem đây là luồng tối ưu.
- Không có REPLY_SENTENCE_LIMIT và không rút gọn lịch sử. Chưa kiểm hai nhánh đó bằng cloud qua ca này.

### Tìm buổi phát mới nhất, 7e4bb5f2

- **Đạt điều hướng một phần, chưa đạt mục tiêu.** Lúc 00:41:54 tới YouTube, 00:42:05 tới /@NASA, 00:42:08 tới /@NASA/streams. Mở cùng mã video -7rurBIgjgw lúc 00:42:24, 00:42:42, 00:43:01. Cả ba lần ở cùng HWND. Chưa chứng minh đúng buổi mới nhất, trạng thái phát, ngày hoặc tên. Không có trả lời cuối. Dừng đợt đo từ bên ngoài vì lặp, không phải phép thử Stop.
- Đã thấy ENTRY_NOT_SELECTED ở 3, cả gõ và Enter NOT_SENT. Quan sát và chọn lại rồi gõ ở 8, gửi thành công. Từ 21 đến 49 có ba chuỗi cùng hình thức gồm cuộn, bấm, bấm, Ctrl+A, gõ kèm Enter. Cùng nội dung 37 ký tự ở 29, 39, 49 đều COMPLETE/SENT. Đây là đề xuất lặp của model qua các quan sát mới. Không có dấu hiệu một permit bị dùng lại. Không có log rút gọn trong ca này.
- Bản ghi tiến độ cuối WAITING_TOOL sau 102,73 giây, 51 bước, 25 lượt đọc UIA và 1 đọc ảnh. Có 28 lượt điều phối với usage, 901.610 token vào và 6.512 ra. Ledger 3291 → 3320. Không gộp số bước, số lượt điều phối và số lượt tính quota.

**Hậu kiểm.** Hai ca tăng 51 request. Có 49 lượt điều phối và hai lần đọc ảnh. Ledger dùng nhãn vận chuyển chung. Không ghi nhận input vật lý. Khôi phục đúng bố cục hai màn, kiểm còn 0 tiến trình và 0 DB thử. Giữ nguyên 1134 và V56. Bằng chứng trong 1135-fixes/341c3d8/live/runtime/evidence, logs và codex/web/trial1. Không dùng ảnh hoặc câu trả lời thô làm tài liệu chia sẻ.

**Suy ra và chưa biết.** Mất dữ kiện khi rút gọn không giải thích được ca video này. So sánh dấu vân tay thao tác có binding mới không phát hiện được chuỗi lặp. Đây là lý do chưa có cảnh báo sớm, chưa giải thích được tại sao model chọn cùng video.

## YouTube trên gói cb8171c, 27/12/2026, DESKTOP_GUI

**Đã kiểm.** Gói 1135 đúng 98 tệp, G4 bật trong phiên thử. Dựng trong 246 giây. Maven 1.124 đạt, 63 bỏ qua trong 1.187 bài. G5, Node 99/99, frontend 141/141 và Rust 17/17 đạt. Mỗi lần dưới đây dùng một Edge InPrivate trống mới trên laptop. Driver gửi đúng một lệnh vào Orb. NEXA tự điều hướng bằng Cua, UIA và ảnh. Không CDP.

- **c0ad4cc7, chưa đạt.** 26,82 giây, 7 lượt điều phối, 9 bước, 1 lần đọc ảnh. Ledger 3320 → 3328. Đã vào trang chủ, bấm bằng con trỏ riêng và đọc thấy một ô có focus. Bước 8 gõ 4 ký tự. Agent trả COMPLETE cho gõ và NOT_SENT cho Enter vì ENTRY_VALUE_MISMATCH. Không thử lại trong lần chạy đó. Không mở được video. Không lưu giá trị ô nên chưa biết nguyên nhân không khớp.
- **daea008a, phát hiện lặp đạt, mục tiêu chưa đạt.** Bổ sung quan sát độ dài và cờ trùng với từ trong lệnh trên trang chủ thử. Lúc 01:00:44 ô rỗng, lúc 01:00:47 thấy 4 ký tự khớp, rồi /results, /@NASA và /@NASA/streams. Mở cùng mã -7rurBIgjgw lúc 01:01:08, 01:01:38, 01:01:57. Bước 19, 35 và 46 gửi Ctrl+C. Không đọc clipboard nên không kết luận hiệu ứng của chúng. Có thể nội dung clipboard đã đổi.
- Server ghi OBSERVED_VIEWS từ lượt 24 đến 29, chu kỳ 3. Sau khi đã cảnh báo vẫn có bấm ở 44, Ctrl+C ở 46, gõ cùng chuỗi 37 ký tự kèm Enter ở 48 và cuộn ở 50. Đã ngắt bộ đo do lặp. Chưa có trả lời cuối hay chứng cứ buổi phát mới nhất. Đây không phải phép đo Stop.
- Ảnh chụp tiến độ cuối ghi WAITING_TOOL sau 106,03 giây, 52 bước, 28 lượt điều phối, 804.144 token vào và 6.334 ra. Ảnh chụp tiến độ được lấy định kỳ trước lúc ngắt. Log đã bắt đầu lượt 29. Ledger 3328 → 3358. Cả hai lần tăng tổng cộng 38 request, không có rút gọn lịch sử. Sau mỗi lần xác nhận đúng bố cục hai màn, còn 0 DB và 0 tiến trình thử. Active vẫn 1134 V56.
- Bằng chứng tại 1135-fixes/cb8171c và 1135-fixes/cb8171c-web-2, trong live/runtime/evidence, live/runtime/logs và codex/web/trial1. Không công bố lời nhắc, nội dung trang, ảnh, clipboard hay khóa.

**Suy ra và chưa biết.** Nhãn liên kết không đảm bảo chứa địa chỉ. Việc chưa lấy được địa chỉ có thể dẫn tới lặp. Chưa có bằng chứng về lý do model chọn Ctrl+C. Lần hai không tái hiện lỗi nhập. Không bỏ kiểm tra giá trị trước Enter hoặc đổi giới hạn lặp.

## YouTube trên 1135 b6fbd7f, 27/12/2026, DESKTOP_GUI

**Đã kiểm.** Gói dựng trong 295 giây, G4 bật trong bản cô lập. Maven 1.126/1.189 đạt, 63 bỏ qua. Node 99/99, frontend 141/141, Rust 17/17, G5 và 98 tệp gói đạt. NEXA tự tìm qua Orb trên Edge InPrivate, không CDP. Lượt a217f3b2 mất 56,2 giây, 21 bước, 15 lượt điều phối, 10 lần đọc UIA, 2 lần đọc ảnh cùng cửa sổ 1280 × 974, không có Ctrl+C. Ledger tăng 17 từ 3.358 lên 3.375/6.000. Phần điều phối ghi 201.099 token vào, 2.889 token ra. Các chặng quan sát, model, xác thực, gửi thao tác và kiểm kết quả lần lượt 10.012, 24.082, 171, 4.092 và 55 ms.

**Mục tiêu chỉ đạt một phần.** Đã thấy kết quả tìm kiếm, kênh, danh sách phát trực tiếp và một lần mở video. Lúc 01:15:43 địa chỉ tài liệu có mã `-7rurBIgjgw`. Ảnh ở bước 20 được mô tả thành `-7rurBlgjgw` và câu trả lời 394 ký tự trả cùng mã sai. Ký tự thứ bảy là I hoa ở nguồn và l thường ở đầu ra. Không lấy SUCCEEDED làm điểm đạt. Chưa có đủ chứng cứ độc lập về tính mới nhất, tiêu đề, ngày và trạng thái. Không kết luận lần này đã sửa triệt để việc lặp.

**Bằng chứng.** 1135-fixes/b6fbd7f/live/runtime/evidence/w1-video- với các hậu tố timeline.ndjson, receipt.json, delivery.ndjson và server.out.log. Khôi phục hai màn, chuột, 0 DB và tiến trình thử còn lại. Bản cài 1134 giữ nguyên.

**Đợt kế.** Owner chuyển sang [đề web luân phiên](../../../tests/multistep-benchmark/WEB-ROTATION.md). Ghi điểm riêng theo ID đề. Dữ kiện động phải được kiểm tại thời điểm chạy. Không dùng kết quả bộ mới để thay điểm 16 ca cũ hay heldout.

## Vòng web 1, 1135 b47c417, 27/12/2026 giờ Việt Nam

**Đã kiểm.** Nhánh duet, G4 bật riêng trong 1135, native-v1.60, native-tools-v1.48. Gói kiểm 98/98 tệp. Bộ Windows gồm Java 1.132 đạt trong 1.195 bài, 63 bỏ qua, không có bài hỏng. Node 99, frontend 141, Rust 17. G5 đạt, ROUND_READY sau 260 giây. Hai lệnh đầu đều vào Orb thật. Chế độ Desktop GUI, Edge InPrivate trống trên màn laptop, DeepSeek và Cua. Không dùng CDP, không có thao tác hộ trên web. Hai đợt đều khôi phục bố cục, trả chuột, không phát hiện người dùng chạm máy. Không còn tiến trình hoặc DB thử. Giữ nguyên 1134.

| Ca | NEXA đã làm | Chưa đạt | Chi phí |
|---|---|---|---|
| V01, bf244194 | Tìm và mở video Blender dài 506 giây. Bộ quan sát độc lập đọc thanh thời gian từ 0 đến 2 giây | Không thấy giây 75 hay bằng chứng dừng. Chưa trả link, tiêu đề, kênh. FAILED / UNKNOWN sau lỗi gửi chữ | 74,33 giây, 36 bước, 20 lượt điều phối và 1 lượt ảnh. Sổ 3.375 đến 3.396 |
| I01, b445442f | Thấy trang tham quan Louvre và dữ kiện về thứ Ba, giờ vào cuối. Sau lần sai focus có quan sát lại, vào được trang thứ hai và mở tìm kiếm | Sau đó lại tới trang của bảo tàng khác. Chủ động ngừng khi có lặp và tiếp tục bị từ chối bấm. Thiếu đối chiếu hai nguồn, không có câu trả lời | Mẫu cuối khi còn chạy sau 156,53 giây, 55 bước, 42 lượt điều phối đã đặt chỗ, 41 đã ghi token, 6 lượt ảnh. Sổ 3.396 đến 3.444 |

V01 có Ctrl+C và Ctrl+V. Không đọc clipboard. Bước 21, 27, 31 và 35 nhập lại cùng chuỗi dài 32 ký tự. Ở bước cuối SDK báo text_delivery_stalled sau 2.000 ms và ký tự đầu vẫn có thể đến. Không phát lại thao tác chưa rõ kết quả. I01 có 5 lần UIA_REF_POINT_UNVERIFIED. Bước 43 và 50 có cùng chuỗi 58 ký tự chứa dấu hiệu URL, hai địa chỉ trong lệnh dài 25 ký tự. Cảnh báo INPUT_SEQUENCE xuất hiện lúc 18:47:17 UTC. Mẫu cuối lúc 18:47:25 UTC vẫn THINKING, chưa có biên nhận kết thúc. Cả hai ca đều không có citation_for, chưa đo được đường gắn link ở thử thực tế.

**Suy ra.** Hai thiếu sót độc lập trong mã là chưa đưa thanh trượt vào quan sát và chưa kiểm nguồn địa chỉ khi gửi bằng bàn phím. Log nhập chữ không chứng minh nội dung đã đến hay đã chuyển đúng trang.

**Chưa biết.** Không có chuỗi gốc, không kết luận URL nào đã gửi hoặc vì sao chuyển sang bảo tàng khác. Không biết nguyên nhân từng điểm bấm bị từ chối. Chưa biết đọc được thanh trượt có đủ giúp model tua đúng. Hai đề và tiêu chí khác đợt trước, không so tỷ lệ trực tiếp. Đã gửi 2/16 ca, kế tiếp `--submitted 2`.

**Bằng chứng cục bộ** trong `D:/jarvis/.local/duet-20261225/1135-fixes`. Dùng `b47c417/live/runtime/evidence/v01-receipt.json`, `v01-timeline.ndjson`, `b47c417-web-2/live/runtime/evidence/i01-progress.json`, `i01-timeline.ndjson` cùng `logs/candidate-agent.out.log` và `logs/server.out.log` của từng đợt. Không đẩy dữ liệu thô lên Git.

## Vòng web 2, ca V02 trên 1135 2f793b1 · 27/12/2026

**Đã kiểm.** Sau khi máy khởi động lại, đã khôi phục chế độ mở rộng. Owner cho phép giữ cả hai màn, thử hai ca web trên màn lớn. DISPLAY5 chính ở (0, 0), DISPLAY1 ở (−1920, 0). Gói có 98/98 tệp khớp. Windows có 1.142/1.205 bài Java đạt, 63 bỏ qua, 0 lỗi. Node 99, frontend 141, Rust 17 và G5 đạt. Lần đóng gói đầu bị ngắt lúc máy tắt. Đã kiểm lại G5, tiếp tục bước đóng gói và kiểm 2 bài xác thực, ghi nhận ROUND_READY. Không cộng thành hai lượt hồi quy.

**Thực thi.** Desktop GUI qua Orb, DeepSeek, Cua và Edge InPrivate riêng. G4 bật, native-v1.61 và native-tools-v1.49. UIA độc lập thấy cửa sổ trong vùng (110, 140, 1630 × 840). Một lệnh V02, run `4a5f1a71`. NEXA nhập địa chỉ từ lệnh, Enter, đọc lại đúng www.youtube.com. Tới cú bấm đầu tiên Server hủy trước dispatch. Không vào video, chưa thử tua, tạm dừng, Thích hoặc nguồn. Không đăng nhập hoặc bấm Thích. Phân loại mục tiêu **không đạt**. Bằng chứng và cách tái hiện ở mục 44 của FIXES. Không có bằng chứng Agent đã bấm sai.

**Số đo.** 11,987 giây từ tạo đến kết thúc, ba lượt model chiếm 4,184 giây. 24.999 token vào, trong đó 14.848 hit và 10.151 miss, 592 token ra. Đợt khởi động mới, không chủ động làm nóng cache. Sổ 3.444 → 3.447/6.000. Đã trả chuột, hai màn không đổi, không có input vật lý được ghi nhận. Không còn tiến trình thử hay DB thử. Không chạm 1134. Dữ liệu nằm trong `1135-fixes/2f793b1/live/runtime/evidence/v02-*`, `codex/web/trial1` và `codex/assemble-recovery.log`. Không đưa log gốc lên Git.

**Chưa biết.** Chưa kiểm bản sửa mục 44 qua Orb. I02 chưa được gửi. Đã gửi 3/16 đề, tiếp tục ở `--submitted 3`. Tái hiện riêng không tính vào vòng.

## Vòng web 2, ca I02 trên 1135 4f6cb4d · 27/12/2026

**Đã kiểm.** Windows có 1.144/1.207 bài Java đạt, 63 bỏ qua, không lỗi. Node 99, frontend 141, Rust 17, G5 và 98/98 tệp gói đạt. Desktop GUI qua Orb, Cua và DeepSeek thật, G4 bật, native-v1.61 và native-tools-v1.49. Hai màn luôn bật. Edge InPrivate thử ở (110, 140), kích thước 1630 × 840 trên màn chính. Lệnh chỉ cho dùng cửa sổ đó để đối chiếu bản Python 3 ổn định với ghi chú phát hành.

**Thực thi và mục tiêu.** Run `615d21e5`. Lần đọc đầu không tìm thấy cửa sổ, lần hai có kết quả UIA. `browser_open_in` trả `SENT_UNVERIFIED`. Bộ theo dõi báo `SCOPE_LOST` lúc 04:55:20 UTC và dừng bản thử. Lần đọc kế tiếp chưa được gửi. Xác minh độc lập có thêm cửa sổ Edge thường với đúng một tab `https://www.python.org/`. Sau khi Owner duyệt, đối chiếu lại HWND, tiến trình, tiêu đề, địa chỉ, tài liệu và số tab rồi đóng duy nhất cửa sổ đó. Không xóa lịch sử. Tra cứu **không đạt**, không có câu trả lời hay bằng chứng đã đọc ghi chú phát hành. Trạng thái cuối quan sát được là `WAITING_TOOL`. Không coi đây là lần kết thúc bình thường.

**Số đo.** Đến mẫu cuối là 8,418 giây, hai lần đọc UIA cộng 4,755 giây, mở trình duyệt 449 ms, ba lượt model cộng 2,761 giây. 23.351 token vào (21.376 hit, 1.975 miss), 281 ra. Sổ 3.447 → 3.450/6.000. Đã trả chuột, không đổi bố cục màn hình. Dọn tiến trình và DB thử. Giữ nguyên 1134. Dữ liệu cục bộ ở `1135-fixes/4f6cb4d/live/runtime/evidence/i02-*` và `codex/web-metrics-4.json`.

**Suy ra và chưa biết.** Lệnh mở chỉ gắn chương trình và URL, thiếu phạm vi cửa sổ. Server đã cho model lựa chọn mở mới trong tác vụ này. Không thể xác định riêng nhánh nội bộ của bộ theo dõi gây ngắt từ mã `SCOPE_LOST`. Chưa đo tiếp được lỗi sau điều hướng ở mục 44. Đã gửi 4/16 đề. Đề mới bắt đầu tại `--submitted 4`. Tái hiện I02 tách khỏi điểm vòng.

## Kiểm lại I02 riêng trên 1135 85bcf40 · 27/12/2026

**Đã kiểm.** Hai bản sửa ở mục 45–46 đã qua G5. Java Windows 1.156 đạt, 63 bỏ qua, 0 lỗi trong 1.219 bài. Node 99, giao diện 141, Rust 17, TypeScript và 98/98 tệp gói đạt. Desktop GUI, G4 bật, Cua, DeepSeek thật. Chỉ gửi nguyên lệnh I02 một lần qua Orb. Hai màn luôn bật, Edge InPrivate riêng trên màn lớn. Run `d2fb77eb` dùng native-v1.62 và native-tools-v1.50. 7/7 mẫu thuộc cùng cửa sổ InPrivate, khớp HWND Agent giữ. Server loại cả hai công cụ mở mới khỏi danh sách của run. Không có lệnh mở app hoặc mở cửa sổ khác. Sau `WINDOW_NOT_FOUND` đầu tiên, NEXA tự quan sát lại, nhập địa chỉ, bấm, cuộn và bấm. Hai lần bấm và một lần cuộn có ràng buộc host đúng, không còn lỗi `RUN_FENCE_REJECTED` trong ca này.

**Mục tiêu chưa đạt.** UIA độc lập thấy trang chủ, danh sách tải và đường dẫn nhật ký thay đổi. Lượt đọc sau cú bấm cuối có host `docs.python.org` khác `www.python.org`. Server kết thúc `BROWSER_DOMAIN_CHANGED` trước khi chuyển nội dung sang model. Không có hành động tiếp theo. NEXA báo dừng, thiếu ngày, thay đổi và nguồn trong câu trả lời. Lượt này chưa ghi địa chỉ đích UIA trước khi bấm nên chưa phân biệt được liên kết trực tiếp với chuyển hướng.

**Số đo.** 25,459 giây, 10 bước gồm 6 quan sát, 4 thao tác. 6 lượt model chiếm 6,607 giây, 55.381 token vào, 1.176 token ra. Sổ 3.450 → 3.456/6.000. Chuột đã trả, không ghi nhận input người dùng, không còn DB tạm hoặc tiến trình thử. Bằng chứng tại `1135-fixes/85bcf40/codex/i02-window-recheck.json` và `live/runtime/evidence/i02-*`. Tái hiện không cộng điểm. Vòng chính vẫn ở 4/16, tiếp theo V03 và I03.

## Lượt đầu đo nút Dừng trên Orb 1135 85bcf40 · 27/12/2026

**Chưa thực hiện được Stop.** `s1798353651`, model loopback, màn laptop, hai màn cùng hoạt động. Một `uia_snapshot` tới đúng một cửa sổ. `OTHER_PROCESS`, 0 ô có focus. Không có `window_input_action`, 0 ký tự, 0 lần bấm Dừng, không có ACK. Mã `SUCCEEDED` là kết thúc hội thoại của stub. Bộ đo trả `MISSING_OR_AMBIGUOUS_OBSERVATION` và 0/1, chưa có số đo độ trễ. Chuột và màn đúng trạng thái cũ, DB và các tiến trình đã dọn, 0 request DeepSeek. Bằng chứng tại `1135-fixes/85bcf40-stop-1/live/runtime/evidence/s1798353651-*`.
