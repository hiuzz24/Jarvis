# Plan để NEXA có đủ chức năng của Skydive

Ngày viết: 27/12/2026. Mã đã đọc: nhánh `duet/windows-integration-20261225`, commit `85bcf40` (27/12/2026 13:24 giờ Việt Nam).
Sửa ngày 28/12/2026 trên bản ở commit `799addd`: Owner duyệt nới các luật chặt hơn Skydive. Xem mục 0.6 trước.
Bổ sung chiều 28/12/2026 trên bản ở commit `fe679f0`: nhận xét của Skydive đã lọc, xem mục 0.7.
Người thực hiện: Codex, trên máy Windows của Owner. Owner là hiu.
Người viết plan chỉ đọc mã và tài liệu. Không sửa mã, không chạy test, không đo trên máy của Owner.

---

## 0. Bắt đầu ở đây

**Mục tiêu:** Skydive có chức năng nào thì NEXA có chức năng đó, với tên, Orb và giao diện của NEXA. Chỗ nào model DeepSeek không cho phép giống hệt thì làm cách gần nhất ghi trong plan và nói thật là khác ở đâu.

**Bản này thay thế** tin nhắn bốn gói A, B, C, D gửi trưa 27/12/2026. Nếu đã làm một phần theo tin đó thì giữ kết quả, đánh dấu vào đúng mục dưới đây, không làm lại.

### 0.1 Mười phút đầu

1. Đặt file này vào `docs/architecture/nexa-skydive-parity-plan.md`. Thêm một dòng trỏ tới nó ở đầu `nexa-plan-8-phases.md` và ở đầu mục 5 của `HANDOFF-CODEX-20261226.md`. Commit riêng, chỉ có tài liệu.
2. Đọc theo thứ tự: mục 0 và 1 của file này, `AGENTS.md`, mục 3, 4, 6, 7 của `HANDOFF-CODEX-20261226.md`. Mục 3 chỉ đọc thẻ của chức năng đang làm.
3. Chạy `git log -1`. Nếu nhánh đã đi quá `85bcf40` thì với mỗi việc, đọc lại đúng những file ghi trong thẻ trước khi sửa. Số dòng trong plan là số dòng ở `85bcf40`.
4. Q1 theo quyết định ngày 28/12 ở mục 5.1. Giữ nguyên kết quả cũ của Python và Raspberry Pi. Đo lại theo luật mới ở đợt riêng.
5. Bắt đầu từ **A1**. Báo Owner và chờ câu "máy yên" trước khi dùng chuột thật. Trong lúc chờ, làm mã và test của các phần độc lập theo thứ tự ở mục 0.2.

### 0.2 Thứ tự làm

| Thứ tự | Gói | Nội dung | Chức năng | Giai đoạn trong kế hoạch 8 giai đoạn |
| --- | --- | --- | --- | --- |
| 1 | A | Dừng, nhường chuột, tạm dừng, đổi lệnh giữa chừng | 9, 17, 18 | 2 |
| 2 | B | Làm đúng, tự sửa, thoát vòng lặp, video, việc qua nhiều app, app lạ | 5, 8, 10 | 0 và 1 |
| 3 | C | Vẽ, hướng dẫn, danh sách việc, nhãn ngắn, chữ trả lời | 11, 12, 14, 15, 16 | 4 |
| 4 | D | Agent tự theo dõi màn hình, nhanh hơn, lệnh nhỏ, bám vật thể, thời gian | 1, 6, 7, 13, 21 | 3 và 4 |
| 5 | E | Giọng nói, lọc chuyện bên lề, vừa nghe vừa chuẩn bị | 2, 3, 4 | 5 |
| 6 | F | Duyệt việc hệ trọng, cài đặt, phím tắt, chỉ dẫn riêng, mức dùng, lần đầu dùng, riêng tư | 19, 20, 22 đến 29 | 6 |
| 7 | G | Nghiệm thu toàn bộ và đóng gói | tất cả | 7 |

Làm hết các việc của một gói rồi mới sang gói sau. Hai ngoại lệ: việc đang chờ Owner thì làm việc kế tiếp **trong cùng gói** không phụ thuộc nó; cả gói đều chờ thì làm phần mã và test của gói sau. Ngày 27/12/2026 Owner hoãn kiểm sâu A1 và đo A2 để ưu tiên web và video thật ở B3. Giữ Dừng và nhường chuột trong mọi ca. Quay lại hai phép đo sau khi các chức năng chính dùng tốt, không tính chúng là đạt.

**Thứ tự gói A** là A1 → A2 → A4 bước 1 đến 6 → A3 → C1 → phần còn lại của A4. A3 dùng bản tóm việc của A4. Phải hoàn tất C1 trước khi bật tự làm tiếp để giữ phần Owner sửa tay. C1 được thực hiện sớm, không làm lại ở gói C.

**Lịch đo trên Orb thật.** Ngoại trừ A1 và A2, gom các ca vào một đợt ở cuối mỗi gói. Báo trước và chờ Owner xác nhận "máy yên" cho từng đợt. Việc đã có mã nhưng chưa tới đợt đo ghi `CHỈ CÓ MÃ`, chưa tính là xong. Giữ kết quả đã đo, kể cả lượt chưa đạt.

### 0.3 Một việc được coi là xong khi đủ năm điều

1. Mã đã commit trên nhánh, kèm test hồi quy cho đúng hành vi mới và cho lỗi vừa sửa.
2. `round.py` in dòng cuối `ROUND_READY <commit>`.
3. Đã đo trên **Orb thật** theo tiêu chí đạt trong thẻ. Test offline xanh không thay cho đo trên Orb.
4. Có mục mới trong `FIXES-20261225.md` (mục cuối ở `85bcf40` là 46), ghi: hỏng gì, vì sao, sửa gì, số đo, cái gì chưa kiểm.
5. Bảng ở mục 2 của file này được cập nhật cột "Trạng thái" và ghi commit.

Nếu chỉ đạt điều 1 và 2, ghi `CHỈ CÓ MÃ`. Nếu đo chưa đạt, ghi số thật. Không ghi "xong" vì model báo xong.

### 0.4 Khi nào phải dừng và hỏi Owner

- Cần dùng chuột thật, mở cửa sổ lên màn hình hoặc cần Owner nói vào mic: báo trước, chờ "máy yên".
- Đổi hoặc thêm model, dịch vụ cloud, thư viện có chi phí; gửi âm thanh hoặc video ra ngoài máy.
- Nới một luật trong `AGENTS.md` hoặc mục 1 của file này.
  Các thay đổi ở mục 0.6 đã được duyệt, không cần hỏi lại.
  Ngày 30/12/2026, Owner duyệt thay đổi cho 1135 và bộ đo Orb. Rê chuột, di bàn chạm, cuộn dọc hoặc ngang không làm ngắt lượt đang chạy. Nhấn nút chuột vật lý thì nhường ngay từ lúc nhấn xuống. Giữ ngắt bằng bàn phím, Dừng, Esc hai lần trong dưới 600 ms và chặn tín hiệu không xác định. Không lấy lại con trỏ sau khi Owner đã di chuyển hoặc cuộn. Cuộn làm tọa độ ảnh cũ hết hiệu lực, cần quan sát mới trước khi dùng tọa độ đó. Không thay quyền, điều kiện kiểm đích hay cách chấm.
- Các câu ở mục 5 chưa có trả lời.
- Chạm production 1134, DB `jarvis`, nhánh `main`, hay cài bản mới lên máy.

Mọi lỗi kỹ thuật khác: tự tìm nguyên nhân, sửa, đo lại. Cùng một ca hỏng hai lần liên tiếp thì ngừng sửa bằng câu nhắc cho model, tìm chỗ sửa bằng mã.

### 0.5 Từ dùng trong plan

- **ĐÃ KIỂM**: tài liệu trong repo có số đo trên Orb thật. **CHỈ CÓ MÃ**: có mã, có thể có test offline, chưa có số đo trên Orb. **CHƯA CÓ**: đã tìm trong mã và không thấy. **CHƯA BIẾT**: chưa kiểm được.
- **(đề xuất)** sau một con số: ngưỡng do người viết plan đặt, chưa đo và Owner chưa duyệt. Đo trước, thấy vô lý thì báo số thật và đề nghị số mới, không tự hạ.
- **(suy luận)**: kết luận từ việc đọc mã, chưa chạy để xác nhận. Viết test tái hiện trước khi sửa.
- **Bộ công cụ ngoài repo**: `round.py`, `live.sh`, `unit.ps1`, `dbtest.ps1` nằm trên máy Owner, đường dẫn và cách chạy ở mục 6 của bản bàn giao.
- **Run**: một lượt làm việc của Coordinator (`loop_runs`). **Agent**: `jarvis-agent`. **Server** hay **Coordinator**: `jarvis-server`. **Orb**: thanh nổi trong `jarvis-web/src/app/features/skydive/skydive-dock.ts`.

### 0.6 Thay đổi ngày 28/12/2026, làm trước các việc còn lại

Các luật dưới đây thay phần trái với chúng trong `AGENTS.md`, khung phát triển, bản bàn giao và các bản trước của plan. Nút Dừng, nhường chuột, permit, phạm vi cửa sổ, quyền riêng tư, nút duyệt việc hệ trọng và cách chấm **không** nới.

**Việc thường** là thao tác xếp loại `ROUTINE`. Gửi, đăng, chia sẻ, xóa, thanh toán, cài đặt và nộp biểu mẫu không thuộc nhóm này và không bao giờ được tự làm lại.

| Thứ tự | Mã | Thay đổi | Chi tiết ở |
| --- | --- | --- | --- |
| 1 | N1 | Đồng bộ câu dặn model, schema và mã khóa với luật mới | Mục 4, gói N |
| 2 | N2 | Liên kết công khai, chuyển hướng, máy tìm kiếm | Mục 5.1 |
| 3 | N3 | Được thử lại việc thường khi đã quan sát mới | B1 |
| 4 | N4 | Vòng lặp chỉ bị chặn đúng chuỗi đang lặp | B2 |
| 5 | N5 | Địa chỉ và tên trang của Owner dùng được trong cả việc | A4 bước 7, mục 5.1 |
| 6 | N6 | Bấm vào ô rồi gõ trong một thao tác | Gói N |
| 7 | N7 | Chuỗi ngắn G4 bật trong bản thử 1135 | D2, Q6 |
| 8 | N8 | Hỏi bằng nút khi vướng giới hạn "chỉ dùng cửa sổ này" | A4 bước 5 |
| 9 | N9 | Chỉnh giá trị tới 6 lần khi đang tới gần đích | B3 |
| 10 | N10 | Con trỏ ảo hiện suốt lượt làm việc | C4 |
| 11 | N11 | Tự làm tiếp sau nhường quyền kể cả khi Owner đã bấm hoặc cuộn trong lúc tạm dừng | A3, sau khi C1 đạt |
| 12 | N12 | Công tắc cho xem toàn màn hình | D6, Q8 |

N1 làm cùng commit với từng luật N2 đến N12, không để model và mã khóa nói hai điều khác nhau. Mỗi mã một commit riêng, có test cho trường hợp được phép và trường hợp vẫn bị chặn.

Xong N1 đến N10 thì **ngừng nới luật** ngoài A, B, C, điểm bấm, kiểm ô trước Enter và quay lại miền đã xác minh do Owner duyệt ngày 29/12/2026. Đo riêng bộ web 16 ca trên từng trình duyệt và bộ Windows 23 ca. Báo số đạt, số sai đích, số báo xong sai, thời gian, số lượt model. Kết quả ghi riêng, không gộp với điểm trước ngày 28/12. Có ca sai đích hoặc báo xong sai thì báo Owner ngay, kèm mã N gây ra nếu xác định được. Dùng trần request của gói B.

Bộ chạy sau N10 ngày 28/12/2026 ở FIXES-20261225.md mục 83–87. Tách 16 ca Brave Private, 16 ca Edge InPrivate và 23 ca Windows. Lượt đầu trên `12a0d2c` có 4/4 mục tiêu Windows đạt, trong đó Paint báo chưa xác minh, Edge 0/1, Brave chưa gửi được lệnh. G4 tắt ở các lượt sau theo D2. Không gộp với kết quả trước ngày 28/12. V01 G4 tắt trên `c62e784` với bộ đo `3976216` có 0/1 Brave và 0/1 Edge. Brave đạt 4/75 giây, Server SUCCEEDED sai so với mục tiêu. Edge chỉ đến trang chủ. I01 và V02 trên `cace8c8` có 0/2 ở mỗi trình duyệt. Xem mục 86 và 87 của FIXES. I02 trên `3e3e335` đạt 0/1 mỗi trình duyệt. Cả hai dừng khi chưa đọc được tên miền, dùng 6 request. Xem FIXES mục 90. V03 Brave `68aff30` chưa qua bước xác minh trang sau Enter, 2 request. Lượt Edge gián đoạn trước lệnh. Xem FIXES mục 91. Lượt Edge V03 trên `f31f1d5` ngắt khi đang gõ, loại khỏi điểm, 3 request. Xem FIXES mục 92. Trên `247a2b1`, Brave I03 đạt 0/1, đã dùng 26 request. Edge V03 ngắt trước khi gửi, không tính. Xem FIXES mục 94–96. Edge V03 trên `81cd2b0` không nhận diện được cửa sổ, 3 request. I03 Edge bị ngắt trước lệnh nên không tính. Xem FIXES mục 97–98. Trên `a0a6e1c`, V04 và I04 cả hai trình duyệt cùng I03 Edge đạt 0/5, dùng 55 request. G4 tắt, Brave 0/8 và Edge 0/8 qua nhiều bản. B còn 774 request tại mốc 3.888. Còn 8 ca Brave, 8 ca Edge và 19 ca Windows. S1 và Windows chỉ đo khi dùng riêng laptop. V05 Brave trên `019bfd6` có lượt ngắt trước khi gửi, lượt lỗi bộ nhớ trước lệnh và lượt tới giây 5 trước khi ngắt. Không tính điểm. Mốc 3.905, B còn 757. Xem FIXES mục 99–103. Lượt mới V05 Brave trên `019bfd6` mở trang video, mất quan sát vì lỗi Windows 1455, tính 0/1. G4 tắt, Brave 0/9, Edge 0/8. Còn 7 Brave, 8 Edge, 19 Windows. Mốc 3.909, B còn 753. Xem FIXES mục 105.

Theo quyết định ngày 29/12/2026, dùng cửa sổ thường của Brave và Edge cho các lượt kế tiếp. Hồ sơ thử mới riêng từng lượt. Chỉ đổi tên cửa sổ trong phần phạm vi, giữ nguyên các đề, giới hạn và cách chấm. Tách kết quả theo trình duyệt, chế độ cửa sổ và G4. Tại mốc 3.992/8.000, B dùng 530/1.200. Riêng các lượt ẩn danh G4 tắt qua nhiều bản có Brave 0/9, Edge 0/10. Edge bật G4 tính riêng 0/1. Còn 7 đề Brave, 6 đề Edge, 19 ca Windows chưa có điểm hợp lệ và 10 lần ngắt S1 chưa đo. Xem FIXES mục 106–108.

Ngày 29/12/2026, đợt cửa sổ thường trên Orb 1135 `fdae6cc` dùng DESKTOP_GUI, G4 tắt. Brave 0/2, Edge chưa gửi được lệnh. Hai ca Brave dùng 22 lượt model, 23 request. Chưa xác nhận sai đích hay báo xong sai, riêng V06 thiếu bằng chứng kết thúc. Con trỏ đứng trên Brave trong 670/670 mẫu chồng lấp. Chưa chứng minh hiện liên tục. B còn 647/1.200 tại mốc 4.015/8.000. Còn 5 đề Brave, 6 Edge, 19 Windows chưa có lượt hợp lệ và 10 lần ngắt S1. Không gộp với điểm ẩn danh. Xem FIXES mục 109–111.

Qua Orb thật `41adfd9` với bộ đo `4089433`, Brave thường V07 và I07 chưa đạt. NEXA vào được đúng kênh và trang sản phẩm nhưng kẹt sau khi từ chối nhập hoặc bấm. Edge thường dừng trước khi gửi, do hộp thoại con. Cộng riêng Brave thường qua hai bản là 0/4, 83 lượt model, 90 request. B còn 580 tại mốc 4.082/8.000. Còn 3 đề Brave, 6 Edge, 19 Windows chưa có lượt hợp lệ và 10 lần ngắt S1. Xem FIXES mục 112–113.

Ngày 29/12/2026, Edge thường trên Orb `6f6ad0e` và bộ đo `938ac76` đã đóng đúng hộp giới thiệu tài khoản và nhận lệnh. V07 tới trang video, sau cuộn bị lặp đọc rồi Owner chạm chuột. Không tính điểm, trừ đủ 31 request. Mốc 4.113/8.000, B còn 549. Còn 3 đề Brave, 6 Edge, 19 Windows chưa có lượt hợp lệ và 10 lần ngắt S1. B1 và N3 có các sửa `6f685ce`, `4def561` và `6645927`, CHỈ CÓ MÃ cho tới khi có bằng chứng chạy đúng từng nhánh. Xem FIXES mục 114–118.

Ngày 29/12/2026, Orb thật `6645927`, DESKTOP_GUI, G4 tắt. Brave thường V08 dừng ở giây 5 thay vì 130. Sau cú bấm có 4 cây UIA chưa xác minh phản ứng, 6 kết quả ảnh hợp lệ, 12 đề xuất đọc bị chặn. Edge thường V07 chưa gửi lệnh vì hộp giới thiệu có thêm nhãn nhập dữ liệu. Điểm riêng Brave thường qua nhiều bản là 0/5, Edge thường chưa có lượt hợp lệ. Còn 2 đề Brave, 6 Edge, 19 Windows và 10 phép ngắt S1. Mốc 4.148/8.000, B còn 514. Xem FIXES mục 119–120.

Ngày 29/12/2026, A/B/C trên Orb 1135 `041d39c`, DESKTOP_GUI, Brave thường G4 tắt. Đo riêng lại V08, V06, V04, đạt 0/3. V06 và V04 đã chuyển từ bấm chưa rõ kết quả sang cuộn và xác minh cuộn. V08 kẹt kiểm đối số, V06 kết thúc với phản hồi sai cấu trúc, V04 dừng do HTTP 402. Owner thấy một lần bấm nhầm thanh đầu trang ở V06, chưa xác định được phần tử nhận bấm từ log. Không có lượt Server báo xong. Chưa đo đủ bốn đề xuất lặp liên tiếp, nhánh bị từ chối trước khi phát, hay thử lại địa chỉ trên Orb. I04 chờ số dư. Dùng 99 request, mốc 4.247/8.000, B còn 415. Giữ riêng với kết quả trước. Xem FIXES mục 121.

Ngày 29/12/2026, B1 chọn điểm bấm theo phần tử `182f00a`, G5 đạt. Orb thật V06 riêng với A/B/C, Brave thường, G4 tắt, đạt 0/1. Agent chọn phần lộ khi lấy focus và gửi được truy vấn. Đến liên kết, Agent báo bị che và chưa bấm. Server trả `RESULT_UNVERIFIED` và dừng trước bước cuộn. 5 request, 4.252/8.000, B còn 410. Xem FIXES mục 122.

Ngày 29/12/2026, B1 `a94d68b`, trước khi kiểm Orb. Đã tái hiện `RESULT_UNVERIFIED` khi trường tọa độ tùy chọn mang giá trị JSON `null`. Sau sửa, 7/7 ca tích hợp đạt, G5 đạt. Server nhận đúng kết quả chưa gửi, yêu cầu đọc lại và cấp permit mới cho thao tác kế tiếp. Chưa biết các trường cũ của lượt V06 mục 122 có bằng `null` hay không. Không gộp với điểm A/B/C. Xem FIXES mục 123.

Ngày 29/12/2026, V06 qua Orb `a94d68b`, DESKTOP_GUI trên Brave thường, G4 tắt. Lượt 1 nhận đúng biên nhận bị che có tọa độ trống và đi tiếp qua ảnh, tới 0:11/0:40. Bộ đo mất cửa sổ UIA, không tính điểm. Lượt 2 đạt 0/1, dừng ở `BROWSER_DOMAIN_UNVERIFIED` sau bốn lần đọc dù 1.073 mẫu Win32 đều thấy cửa sổ. Lần đọc thứ tư ở giây 10,439. Mẫu đầu tiên ghi nhận miền ở giây 15,360. Hai lượt dùng 32 request, tổng 4.284/8.000, B còn 378. BROWSER_CDP chưa đo. Xem FIXES mục 124.

Ngày 29/12/2026, C `700bcb3`, trước khi kiểm Orb. Đọc lại miền chưa rõ cùng cửa sổ sau tối thiểu 2, 4 và 8 giây từ biên nhận trước, trừ thời gian đã qua. PostgreSQL thử đo 2.087, 4.080 và 8.072 ms. Không lặp điều hướng hay thêm lượt. G5 đạt, 0 request. DESKTOP_GUI và BROWSER_CDP chưa đo trên bản này. Xem FIXES mục 125.

Ngày 29/12/2026, đo riêng `700bcb3` qua Orb 1135, DESKTOP_GUI, Brave thường, G4 tắt, 0/2. V06 chọn phần lộ của ô rồi dừng trước Enter do `ENTRY_VALUE_MISMATCH`. I04 đọc lại IANA sau 2,055 giây, không lặp Enter. Đã đến RFC Editor rồi dừng khi bấm nút không có bằng chứng liên kết và quay lại IANA. Mốc 4 và 8 giây CHỈ CÓ MÃ. Chưa ghi nhận sai đích hay báo xong sai. 25 lượt model, 26 request, tổng 4.310/8.000, gói B còn 352. BROWSER_CDP chưa đo. Xem FIXES mục 126.

Ngày 30/12/2026, 1135 `91382cd` và `db668d0` qua 14/14 ca tích hợp PostgreSQL với model giả lập. G5 đạt, 98/98 tệp khớp. Orb thật trên Brave thường, G4 tắt, DESKTOP_GUI. I04 tới hai trang nhưng dừng trước khi model đọc được nguồn thứ hai, 0/1. V06 nhập đủ truy vấn và mở được một video. Bộ đo mất dấu cửa sổ, loại khỏi điểm. Nhánh sửa chữ lệch và nhánh quay lại bằng nút hay Alt+Left vẫn CHỈ CÓ MÃ. Dùng 27 request, tổng 4.337/8.000, B 875/1.200. Xem FIXES mục 127–129.

Ngày 30/12/2026, Owner duyệt chờ đọc lại sau một cú bấm liên kết công khai. `bca2bdd` giữ hạn 2,5 giây cho tài liệu cũ của cùng cửa sổ. `47f9170` kiểm lại đúng một lần khi bộ đo web nhận danh sách rỗng sau khi gửi lệnh. Tách số cũ ở mục 129 khỏi lần đo sau sửa. G5 đạt. CHỈ CÓ MÃ đối với Orb. Xem FIXES mục 130–131.

Ngày 30/12/2026, Orb 1135 `47f9170`, DESKTOP_GUI trên Brave thường, G4 tắt. I04 và V06 đều chưa đạt. I04 vào được hai nguồn rồi mất bằng chứng về tài liệu khi liên kết đang tải. V06 mở hai video, chỉ một có thời lượng hợp lệ. Server từ chối 4 lệnh phím, sau đó Agent gọi tên thao tác rê chuột mà SDK không có. Nhánh kiểm tài liệu cũ và nhánh kiểm lại danh sách cửa sổ rỗng chưa được kích hoạt. Tổng 4.390/8.000, B 928/1.200. Tách số đo ở FIXES mục 132.

Ngày 30/12/2026, Owner duyệt sửa V06 và I04. Bản 1135 `47199c5`, CHỈ CÓ MÃ. `5f2cf6d` báo đúng trường và kiểu khi từ chối phím, không tự gửi lại. `0a03b1e` ưu tiên rê trong cửa sổ bằng con trỏ riêng. Lần hai mới có thể dùng chuột Windows sau một lần đọc mới còn thiếu điều khiển. `47199c5` chỉ đọc lại liên kết công khai được xác nhận còn tải sau tối thiểu 2, 4 và 8 giây. Không bấm lại hoặc đưa nội dung chưa kiểm cho model. Xem FIXES mục 133–135. Giữ nguyên đề, điểm, chế độ G4 tắt và thinking tắt.

Ngày 30/12/2026, DESKTOP_GUI qua Orb 1135 `47199c5` trên Brave thường. V06 có hai lệnh phím được Agent nhận. Bộ đo dừng lúc đọc các nút sau 86 mẫu, chưa xác minh chọn đúng video và dừng ở 00:30. I04 bị ngắt khi Owner rê chuột trước lệnh. Cả hai không tính điểm. Tổng 4.419/8.000, B 957/1.200. Xem FIXES mục 136.

Ngày 30/12/2026, `aff97aa` thay cách nhận tín hiệu chuột trên 1135 và bộ đo. `0f74fcd` bổ sung mã lỗi đã lọc và chỉ đọc lại một lần khi Windows báo phần tử UIA vừa mất trong lúc lấy danh sách nút. Chưa xác định mã lỗi cũ. CHỈ CÓ MÃ, xem FIXES mục 137–138.

Ngày 30/12/2026, đo lại riêng hai ca trên Orb `0f74fcd`, 1135 cô lập, DESKTOP_GUI, Brave thường, G4 và thinking tắt. Đạt 0/2. I04 chạy 150,287 giây rồi dừng khi kiểm miền sau cú bấm, dùng 32 request. V06 tìm được một video dài 219 giây, vị trí cuối 14 giây. Lượt này dừng sau 136,845 giây với `NATIVE_CALLS_SHAPE`, 31 lượt điều phối và 7 lượt Vision. Cả hai trạng thái đều FAILED. Không xác nhận sai cửa sổ hay báo thành công sai. Chưa xác định nút nào gây đi lệch. Không có tín hiệu chuột hoặc phím vật lý của Owner khi chạy. Hành vi nhường mới vẫn CHỈ CÓ MÃ, hoãn đo A2. Tổng 4.489/8.000, B 1.027/1.200, còn 173. Xem FIXES mục 139.

Ngày 30/12/2026, 1135 `2b65dc9` đạt G5 và khớp 98/98 tệp. CHỈ CÓ MÃ ở mức Orb. F0 trên trang giả lập bằng Agent thật chỉ đạt biến thể trả phần đầu ngay, sau 9 giây mới trả nội dung chính. Biến thể chờ 9 giây trước phản hồi chưa xác minh miền. Cú bấm thanh ngang bị từ chối trước khi phát. Chưa mở K1–K4, V06 hay I04 đợt mới. 0 DeepSeek, còn 173 ở gói B. Xem FIXES mục 144.

### 0.7 Bổ sung sau khi Skydive đọc plan (28/12/2026)

Skydive đọc bản plan và so với phiên Windows của chính nó. Nó không đọc mã và không chạy NEXA, nên nhận xét của nó là gợi ý, không phải số đo. Phần nhận được viết thẳng vào thẻ tương ứng, mang mã S. Không đổi thứ tự ở mục 0.6: làm xong N9, N10 và đợt đo rồi mới làm S, trừ S1.

| Mã | Bổ sung | Chi tiết ở | Lúc làm |
| --- | --- | --- | --- |
| S1 | Thao tác bị ngắt khi mới xong một phần | B1 bước 5 | Ngay sau N10, trước đợt đo |
| S2 | Dừng một việc không tắt nghe và không đóng phiên | E2 bước 6 | Cùng E2 |
| S3 | Nhiều việc độc lập trong một phiên | C5 bước 6 | Cùng C5, sau A4 |
| S4 | Ảnh chi tiết và nét vẽ theo từng màn hình | C2 bước 8 | Cùng C2 |
| S5 | Đo thay đổi ngắn bị bỏ lỡ | D1 bước 8 | Cùng D1 |
| S6 | Chạy cùng bộ ca trên NEXA và Skydive, thêm sáu ca công việc | Gói G bước 6 và 7 | Cùng gói G |

**Không nhận hai điểm:**

- Làm trước khi Owner nói hết câu. Giữ luật 0 thao tác trước khi câu kết thúc.
- Chụp ảnh mới và hỏi lại model sau mỗi lần đổi focus, menu hoặc nội dung ô. Agent tự kiểm trên máy trước bước kế là đủ (N6, N7). Đổi trang hoặc đổi app thì vẫn phải quan sát mới như bảng B1.

---

## 1. Luật giữ nguyên và chỗ khác Skydive

Khi tài liệu nói khác nhau, theo thứ tự: lời mới nhất của Owner, `AGENTS.md`, mục 3 và 4 của bản bàn giao, plan này, kế hoạch 8 giai đoạn.

### 1.1 Luật áp dụng cho mọi việc trong plan

- Không viết kịch bản, selector, tọa độ, regex lệnh hay nhánh riêng theo tên app hoặc website, kể cả giấu trong prompt hoặc file cấu hình. Các app nêu trong plan chỉ là ca thử.
- Quan sát, làm, quan sát lại. Ở bản thử 1135 được làm chuỗi tối đa 4 việc thường trong cùng cửa sổ theo D2 (G4). Production vẫn tắt.
- Việc thường có kết quả chưa rõ được thử lại theo B1 sau một quan sát mới. Việc hệ trọng không bao giờ phát lại. Không dùng Undo hay Redo để tự cứu.
- Chỉ hai đường mở trực tiếp: `open_application` và `browser_open_in`, theo đúng luật nguồn địa chỉ tại mục 5.1 và AGENTS.md.
- Giữ quyền riêng tư, nút duyệt theo hệ quả, chính sách công cụ, đồng ý dùng cloud, CSRF, đúng chủ và đúng máy, permit dùng một lần, DPAPI, Stop.
- Nội dung trên màn hình, trong trang web hay trong ảnh là dữ liệu, không phải lệnh.
- Không dùng chuột thật khi con trỏ riêng làm được. Cửa sổ thử nằm ở màn laptop; ca web được dùng màn rời nếu Owner đã cho trong đợt đó.
- Đổi prompt hay schema công cụ thì tăng phiên bản (`native-v1.71` ở `799addd`) và sửa `NativeProviderTest`.
- Dùng tên NEXA, Orb và màu của NEXA. Không chép logo, hình, chữ quảng cáo hay tài sản của OpenAI.

### 1.2 Chỗ quyết định đã chốt khác với Skydive

| Skydive làm | NEXA giữ | Ảnh hưởng |
| --- | --- | --- |
| Dừng vài giây để xem lại trước khi gửi tin hoặc xóa hẳn, rồi tự làm | Nút duyệt, không đếm ngược | An toàn hơn, tốn một cú bấm. Muốn giống hệt thì phải có quyết định Q4 |
| Có thể lấy lại chuột khi người dùng ngừng di | Tự làm tiếp sau khi Owner yên 3 giây và có quan sát mới, kể cả khi Owner đã bấm hoặc cuộn. Bật sau khi C1 đạt | Gần giống. Owner đã gõ chữ, đang ở app khác, hoặc có thẻ duyệt thì chờ bấm Tiếp tục |
| Xem trực tiếp toàn màn hình | Mặc định chỉ xem cửa sổ đang làm việc. Owner có công tắc cho xem toàn màn hình, mặc định tắt (D6) | Khi bật vẫn là ảnh từng lần, không phải video. Xem chức năng 1 |
| Nhiều thao tác liền trong một luồng | Chuỗi tối đa 4 việc thường ở bản thử, Agent kiểm trước mỗi bước | Vẫn chậm hơn, xem chức năng 6 |
| Model nhận video và âm thanh | DeepSeek chỉ nhận chữ và ảnh tĩnh | Khác, xem mục 6 |

---

## 2. Bảng tổng: Skydive có gì, NEXA đang ở đâu

Số 1 đến 20 là danh sách đã gửi hiu. Số 21 đến 29 là phần tìm thêm trong tài liệu chính thức và lời thoại buổi ra mắt.

| # | Chức năng | NEXA ở `85bcf40` | Trạng thái | Việc |
| --- | --- | --- | --- | --- |
| 1 | Nhìn liên tục | Đọc cửa sổ khi cần bằng UIA và ảnh tĩnh; chưa có theo dõi liên tục trên đường Cua | KHÔNG GIỐNG HỆT ĐƯỢC với DeepSeek | D1 |
| 2 | Nghe trực tiếp, làm khi chưa nói hết câu | Thu cả câu rồi mới nhận dạng | KHÔNG GIỐNG HỆT ĐƯỢC với DeepSeek | E1, E4 |
| 3 | Nói hoặc gõ, đổi giữa chừng, dùng hoàn toàn bằng giọng | Có cả hai; đang làm việc bằng giọng thì không nghe thêm | MỘT PHẦN | E1, E2 |
| 4 | Bỏ qua chuyện bên lề | Có luật trong prompt và 18 ca chữ; chưa thử bằng giọng thật | MỘT PHẦN | E3 |
| 5 | Điều khiển mọi app, kể cả app lạ | Đã làm được nhiều app Windows; app lạ chưa đo | MỘT PHẦN · B1 điều kiện đích `b559040`, nhận diện phản hồi `74b19c5` và lịch sử khi chỉ đọc `c5ddaec`. Phân biệt ID trùng với thiếu quan sát `168ae4e`. Nhận kết quả mới sau Enter trong cùng trang `202aefe`. Sau khi không tìm thấy vùng bấm, đọc lại và tiếp tục được trên Orb `560861f` ở cả V06 và I06. Nhận thay đổi mở/thu gọn `55d12f8` và nhận vùng cuộn giữ focus `b097261` CHỈ CÓ MÃ. Dấu ô nhập trong tài liệu cùng commit đã thấy ở V07 trên Orb `990f245`. Sau lần đọc đầu WINDOW_NOT_FOUND, Agent tìm lại được cửa sổ và nhập ở ô đã xác nhận focus. I07 trên `7248146` vào được trang sản phẩm, thất bại sau truy vấn chuyển sang máy tìm kiếm theo luật Q1 cũ. N6 `2bd5b94` CHỈ CÓ MÃ. Một permit cho bấm ô và gõ. Trước ký tự đầu phải xác minh đúng ô và cửa sổ. Lượt model mô phỏng tới lúc cấp phép gõ giảm từ 4 xuống 2. N6 `29aa242` CHỈ CÓ MÃ. Tọa độ JSON null không còn làm mất đường kiểm focus trên ô có ref mới. Xem FIXES mục 88. S1 `a0e4889` và `3e3e335` CHỈ CÓ MÃ. Ghi phần đã phát khi bị ngắt, bắt buộc quan sát mới trước khi làm tiếp. Trên Edge V03, Agent báo đã phát 5 ký tự khi bị ngắt, chưa xác minh tại đích. Không tính vào 5 lần ngắt gõ và 5 lần ngắt kéo còn phải đo qua Orb. Bộ đo bổ sung `37c8395` CHỈ CÓ MÃ, 63/63 bài ngoại tuyến. Lượt khởi động đầu chưa gửi lệnh, không có ACK để chấm. Xem FIXES mục 89, 92 và 102. B1 `a0a6e1c` nhận diện đúng cửa sổ Edge đầu tiên 3/3, mất tên sau khi đổi trang. B1 `bb89f8b` giữ truy vấn gốc cùng định danh đã gắn, CHỈ CÓ MÃ. Xem mục 98–100. Edge thường V06 chưa gửi lệnh. Kiểm tiến trình con lúc khởi động `adb88e5` CHỈ CÓ MÃ. Xem FIXES mục 111. Edge thường đã nhận diện đúng trên `41adfd9`, gặp hộp thoại trước lệnh. Nhánh PID con chưa chạy lại. Xem mục 112. Đã qua hộp tài khoản trên Edge thường bằng bộ đo `e6e3d36` ở `6f6ad0e`. V07 bị ngắt. Xem mục 117. Edge thường V07 trên `6645927` chưa gửi lệnh do hộp giới thiệu kèm nhập dữ liệu. Xem mục 120. `041d39c` đã nhận bước khác sau khi chưa xác minh được cú bấm trên V06 và V04. Chưa đo nhánh bị từ chối trước khi phát. Xem mục 121. `182f00a` đã chọn phần lộ khi lấy focus trên V06, chưa mở video. Xem mục 122. `a94d68b` đã giữ tâm và chọn phần lộ khi lấy focus trên Orb. Chưa xác nhận dời điểm ở liên kết bị che một phần. Xem mục 124. `700bcb3` V06 dừng khi đọc lại ô không khớp. I04 giữ đúng cửa sổ nhưng thiếu bằng chứng chuyển miền khi bấm nút. 0/2. Xem mục 125–126. I04 `db668d0` tới miền thứ hai sau cú bấm liên kết, bị chặn, 0/1. Quay lại bằng nút và Alt+Left CHỈ CÓ MÃ. Xem mục 128–129. `bca2bdd` kiểm tài liệu cũ trong hạn cú bấm, CHỈ CÓ MÃ. Mục 130. Trên `47f9170` đã tới hai nguồn, dừng ở tài liệu chờ tải, I04 0/1. Mục 132. Phím trả rõ trường sai và kiểu cần có ở `5f2cf6d` CHỈ CÓ MÃ. Mục 133. `0fa7125` và `2b65dc9` kiểm đọc lại trên Agent, CHỈ CÓ MÃ ở mức Orb. F0 xác minh trang trả phần đầu sớm, chưa xác minh trang chậm toàn bộ. Mục 144. | B1, B5 |
| 6 | Phản ứng nhanh | Khoảng 3,2 giây mỗi mục tiêu di động, Skydive công bố 0,28 giây | KHÔNG GIỐNG HỆT ĐƯỢC với DeepSeek. N7 `2b0d16c` CHỈ CÓ MÃ (`ROUND_READY 2b0d16c`, Java 1.337/1.402, 65 bỏ qua, 0 lỗi, Node 99/99, UI 143/143, Rust 18/18, G5 đạt, 98/98 tệp). 1135 có hai cấu hình để đối chiếu (`start-1135.ps1` bật G4, `start-1135-g4off.ps1` tắt G4). Bài mô phỏng 4 bước nhận 4 permit riêng, 3 lần kiểm giữa bước. G4 mặc định tắt ngoài bản thử. Trên `12a0d2c` đo một cặp Dừng với ACK 214 ms khi bật và 203 ms khi tắt. Chọn cấu hình tắt cho các lần thử tiếp theo theo D2. Chưa có so sánh tỷ lệ đạt cùng bộ, chưa kết luận quan hệ nhân quả. | D2 |
| 7 | Lệnh nhỏ liên tiếp | Mỗi lệnh là một lượt model đầy đủ | CHƯA CÓ | D3 |
| 8 | Việc qua nhiều app | Web sang Notepad đã đo; đính kèm tệp chưa | MỘT PHẦN | B4 |
| 9 | Đổi lệnh giữa chừng | Giữ mục tiêu, bước đã xác minh và giới hạn cửa sổ qua lệnh mới | CHỈ CÓ MÃ. `5e87772` đã kiểm Server và Agent, chưa chấm 20 lượt trên Orb. N5 `6b73533` CHỈ CÓ MÃ. Địa chỉ, tên trang và giới hạn do Owner nêu được giữ qua phần sửa cùng việc. Chặn dùng lại địa chỉ đã thay hoặc lấy từ câu trả lời. N8 `fe679f0` (A4 bước 5, V60, `native-v1.78`, `native-tools-v1.63`) CHỈ CÓ MÃ (`ROUND_READY fe679f0`, Java 1.345/1.410, 65 bỏ qua, 0 lỗi, Node 99/99, UI 144/144, Rust 18/18, G5 đạt V60, 98/98 tệp). Hỏi bằng hai nút trên Orb khi cần cửa sổ khác (`ASK_WINDOW_CHANGE` / `WINDOW_SCOPE_CHOICE` / `/window-choice`), giữ hoặc mở neo theo quyết định Owner, xác minh chuỗi chủ/cha sống phía Agent. Chưa đo trên Orb. | A4 |
| 10 | Tự sửa khi sai | `0b66fc6` mở đúng kênh và video ESA. I03 và V04 ngắt, không tính điểm. Chưa xác nhận Dừng video hoặc liên kết. I04 trên `de276b7` chưa đối chiếu được hai nguồn sau 24 request. V05 trên `0bfa2fd` vào được trang chủ, kẹt đọc sau khi từ chối bấm, chưa mở video. I05 `258ee80` vào trang chủ nguồn thứ nhất, dừng khi lặp đọc ảnh sau một cú bấm chưa xác minh. V06 và I06 trên `560861f` đạt 0/2 mục tiêu. Một ca cuộn đúng nhưng không nhận ra, một ca dừng khi đổi miền. V07 trên `990f245` tới trang video của kênh rồi bộ đo lỗi ghi tệp. Chưa chấm V07, chưa gửi I07 | MỘT PHẦN · B2 `da13612` và vòng đọc xen ảnh `58e758e` chưa xử lý được nhánh từ chối. Sau từ chối `6c6dde3` đã tiếp tục được 2/2 tình huống trên Orb. Nhận chuỗi ảnh tĩnh thiếu đọc lại `55d12f8`, nhận tác dụng cuộn theo ảnh `b097261` và đổi cách lưu tiến độ `4821200`. I07 lưu 25 mốc, chưa đủ để nghiệm thu hai thay đổi nhận tác dụng trên Orb. V07 đã ghi nhận giới hạn miền trên đúng ô. B1 `74b19c5` và `c5ddaec` đạt 14/14 tình huống dựng sẵn, CHỈ CÓ MÃ, chưa đủ bằng chứng Orb. B3 `16aa08f` CHỈ CÓ MÃ, đã đo sai số, trạng thái chọn và khoảng cách hai lần đọc trong kiểm thử cục bộ. N1/N2 `849a6a1` CHỈ CÓ MÃ. Đã tách giới hạn nguồn khỏi giới hạn không rời trang và kiểm đích web ở Agent lẫn Server. Các lượt web theo luật 28/12 sẽ ghi riêng cho Edge và Brave, mỗi bộ 16 ca. N3 `a481c6d`, kiểm hồi quy `7cad447` CHỈ CÓ MÃ. Thử lại việc thường sau đọc mới, kiểm phần thiếu trước khi gõ và đếm tối đa hai lần. N4 `19cdbb2`, kiểm hồi quy `7c4316a` CHỈ CÓ MÃ. Chặn đường lặp, đếm ba cách khác nhau và giữ phần đã đọc khi trả lời thiếu. N9 `af804e5` (B3, `native-v1.79`, `native-tools-v1.64`) CHỈ CÓ MÃ (`ROUND_READY af804e5`, Java 1.347/1.412, 65 bỏ qua, 0 lỗi, Node 99/99, UI 144/144, Rust 18/18, G5 đạt V60, 98/98 tệp). Chỉnh giá trị tới 6 lần khi sai số giảm, ép đổi phương thức sau 2 lần liên tiếp không giảm và dừng báo cáo nếu vẫn không giảm; giữ nguyên ngưỡng `≤ 2s` và xác minh tạm dừng 2 lần đọc cách nhau `≥ 2s`. V01 sau N10 trên `c62e784` chưa đạt ở Brave lẫn Edge. Trên `cace8c8`, Edge V02 đã nhận chuyển trang sau UIA xen ảnh (`916d147`). Brave V02 dừng ở 42/45 giây, Server vẫn ghi SUCCEEDED khi chưa đạt. Nhánh sửa khi lần đọc cuối bị chặn chưa được xác nhận trên Orb. Xem FIXES mục 86–87. N4 `6c7ae0f` CHỈ CÓ MÃ. Khi model tự kết thúc, đọc được cửa sổ nhưng chưa xác minh được tác động thì trả phần thông tin còn chắc chắn. Đo thêm tín hiệu ở `e0bed61`. Xem FIXES mục 88. N2 `68aff30` CHỈ CÓ MÃ. Đọc lại tài liệu khi trang chưa sẵn sàng, giữ nguyên kiểm tra tên miền. Xem FIXES mục 90. Trên V03 Brave, lần đọc sau Enter có chạy nhưng không lấy được tài liệu. Phân biệt lý do từ chối `f31f1d5` CHỈ CÓ MÃ. Lượt Edge mới bị ngắt trước khi đọc tài liệu. Xem FIXES mục 91–92. Brave I03 trên `247a2b1` đọc được ảnh nhưng chưa xác minh ô nhập xuất hiện sau bấm, 17 đề xuất bị từ chối vì lặp. B1 `81cd2b0` CHỈ CÓ MÃ, nhận biết ô mới cùng tên với nút kích hoạt. Cần đo trên Orb. Xem FIXES mục 94–95. Edge V03 dừng trước khi thao tác. Cờ mô tả mục tiêu `6c5e174` lấy được ở 11/11 thao tác có mã yêu cầu. Chưa khẳng định hai ca Brave dùng đúng ô. B1 `019bfd6` so ô có focus và giá trị chính xác trong trang trên máy, CHỈ CÓ MÃ. V05 Brave ngắt ở giây 5. Phép đối chiếu nút `594bc29` CHỈ CÓ MÃ. Xem FIXES mục 97–103. V05 Brave lần sau mất quan sát sau bấm. Bộ đọc `b514e78` và chẩn đoán `c11ca2c` CHỈ CÓ MÃ, xem mục 105. Qua 19 lượt trình duyệt ẩn danh G4 tắt, 9 lượt chưa có kết luận sau thao tác cuối. Xem FIXES mục 106. Brave thường V06 và I06 trên `fdae6cc` đạt 0/2. Sửa đọc kết quả truy vấn `99ed89b` CHỈ CÓ MÃ. Xem FIXES mục 109–110. Trên `41adfd9`, Brave thường V07 và I07 kẹt sau khi bị từ chối, 0/2. Xem mục 113. Từ chối bấm hoặc gõ và cuộn thiếu trục dọc, `6f685ce`, `4def561`, `6645927` CHỈ CÓ MÃ. Xem mục 114–118. Brave thường V08 trên `6645927` chưa đạt. Bấm rồi chỉ đọc, dừng tại 00:05. Xem mục 119. A/B/C `041d39c` đạt 0/3 trên Brave thường, V06 đến giây 24 trên đích 30. B chưa báo được phần đã làm. C CHỈ CÓ MÃ. Xem mục 121. `182f00a` V06 dừng khi Server chưa công nhận biên nhận bị che, 0/1. Xem mục 122. `a94d68b` đã đi tiếp sau biên nhận bị che. V06 mất cửa sổ quan sát, không tính điểm. Xem mục 124. `700bcb3` I04 đọc được IANA sau 2,055 giây. Chưa đạt mục tiêu. Mốc 4 và 8 giây CHỈ CÓ MÃ. Xem mục 125–126. V06 `91382cd` trên `db668d0` đã Enter và mở một video, bộ đo mất dấu cửa sổ, không tính điểm. Sửa chữ lệch CHỈ CÓ MÃ. Xem mục 127 và 129. `47f9170` sửa bộ đo, CHỈ CÓ MÃ. Mục 131. V06 0/1 trên `47f9170`, mở hai video nhưng chưa đủ điều kiện, lỗi tham số phím và tên lệnh rê chuột. Mục 132. Đọc lại liên kết còn tải `47199c5` CHỈ CÓ MÃ. Mục 135. `772ce71` và `36196e0` bổ sung bấm thanh trượt và đo tác dụng phím. `2b65dc9` cho sửa lỗi có giới hạn. CHỈ CÓ MÃ ở mức Orb. Mục 144. | B1, B2, B3 |
| 11 | Chỉ hướng dẫn | Có chế độ GUIDE trong mã, không chọn được từ Orb hiện tại | MỘT PHẦN | C3 |
| 12 | Vẽ lên màn hình | Khoanh, mũi tên, nhãn theo phần tử; chỉ một hình mỗi lần, không vẽ tự do, không đổi cỡ | MỘT PHẦN | C2 |
| 13 | Bám vật thể đang chạy, giữ điểm số | Hình bị tắt khi mục tiêu di chuyển | KHÔNG GIỐNG HỆT ĐƯỢC với DeepSeek | D4 |
| 14 | Danh sách việc trên màn hình, tự đánh dấu | Không thấy trong mã | CHƯA CÓ | C5 |
| 15 | Trả lời bằng chữ, đổi màu chữ và nền | Có ghi chú, ghim, sao chép, ba giao diện; chưa đổi được bằng lời | MỘT PHẦN | C6 |
| 16 | Con trỏ riêng và nhãn ngắn | N10 (C4, `native-v1.80`, `native-tools-v1.65`) MỘT PHẦN. Trên Orb `12a0d2c` đo được cửa sổ con trỏ thụ động qua Edge V01 và khi gõ thử. Chưa xác minh nhãn hoặc tính liên tục suốt tác vụ. Giữ mũi tên `4c364f3`, thêm phiên con trỏ theo lượt (`beginRun`), tạm ẩn khi chụp ảnh, xóa ngay khi kết thúc/tạm dừng/dừng (`POINTER_CLEAR_REQUEST_ID`), đặt cạnh ô gõ khi có bounds và giữ vị trí cũ khi hotkey thiếu bounds. Nhãn ngắn `action_label` lọc phía Server, tách khỏi con trỏ trên `projection-v2`. Orb mới đọc được v1. Client cũ nhận v1 không có nhãn. Hết thời gian chờ ẩn hoặc bị ngắt thì hủy lần chụp và nhả cờ ẩn (mức tăng ước tính `1,59%–1,91%` dưới trần `3%`). Chưa đo 30 thao tác, 2 màn, 3 DPI và độ trễ ẩn trên Orb thật | MỘT PHẦN. Trên Orb `cace8c8` có 11 đợt hiện qua 3/4 lượt, không chặn điểm thử, chưa xác nhận liên tục. Hai khoảng giữa các mẫu hiện trùng lúc bấm theo ảnh ở V02. Giữ điểm cuối khi khung mới tới trong lúc vẽ, `247a2b1` đã chạy trên Orb, nhưng dữ liệu con trỏ I03 trả `UNAVAILABLE`. Chưa chấm được độ liên tục. Bổ sung mã lỗi bộ đo `c411ff3` CHỈ CÓ MÃ. Xem FIXES mục 87, 93–96. V03 Edge ghi 1.044 mẫu, chưa có thao tác hay con trỏ để đo độ liên tục, xem mục 97. Trên `a0a6e1c`, V04 Edge ghi 1.975 mẫu, một khoảng hiện 21,423 giây. Hai ca Brave có mẫu nhưng tổng kết UNAVAILABLE. Chưa xác minh liên tục cả lượt, xem mục 99. V05 Brave ngắt, có 3.327 mẫu cửa sổ hiện, kết quả quan sát UNAVAILABLE. Lượt V05 Brave tiếp theo đo với `99efeef` có 1.118 mẫu hiện thụ động, 0 mẫu có cờ luôn ở trên. Chưa kết luận mức che. Xem FIXES mục 104–105. Trên Orb cũ, 0/8.526 mẫu ở hai ca Edge có cờ luôn ở trên. Bản `fdae6cc` đạt 117/117 mẫu trên bảng thử chồng lấp và 4/4 bài cửa sổ thật, bộ đo `e39a506` xác nhận trên Orb 670/670 mẫu chồng lấp ở trên Brave thường. Chưa chứng minh liên tục, nhiều màn hay DPI. Thêm 1.824/1.824 mẫu chồng lấp ở trên Brave thường qua Orb `41adfd9`. Xem FIXES mục 107–109, 113. Trên Edge thường `6f6ad0e`, có 811/811 mẫu chồng lấp ở trên, lượt bị ngắt, không tính điểm. Xem mục 117. Rê riêng và chuột Windows dự phòng `0a03b1e` CHỈ CÓ MÃ. Mục 134. | C4 |
| 17 | Dừng bằng nút Orb và Esc hai lần | Ngưỡng đồng nhất dưới 600 ms từ `d1574a5` | MỘT PHẦN. `12a0d2c` có 2 lượt bấm khi đang gõ, cả hai 0 sự kiện sau ACK, 1 lượt khác không bấm được. Xem mục 85 của FIXES. `7c696c3` nút Orb từng lượt G4 bật 415 ms, G4 tắt 758 ms, đều 0 input sau ACK. Chưa đạt độ trễ. Trong 5 lượt `976008a` G4 tắt, 4 lượt ACK sau 168–523 ms, 0 input sau ACK. 1 lượt chưa bấm được. Owner tạm gác kiểm sâu A1 ngày 27/12 để ưu tiên chức năng chính. Xem FIXES mục 55. Phím riêng hoãn, không tính đạt | A1 |
| 18 | Nhường chuột rồi làm tiếp | `aff97aa` phân biệt rê, cuộn với bấm. CHỈ CÓ MÃ. Hai ca Orb `0f74fcd` không có tín hiệu vật lý để kiểm A2. Tạm dừng và Tiếp tục thủ công ở `8fdb633` CHỈ CÓ MÃ. Hoãn đo A2, chưa bật tự làm tiếp | MỘT PHẦN | A2, A3, C1 |
| 19 | Xem lại trước việc hệ trọng, kiểm an toàn liên tục | Có nút duyệt theo bốn nhóm hệ quả và kiểm trước từng thao tác | CÓ, KHÁC CÁCH LÀM. N1/N2 `849a6a1` CHỈ CÓ MÃ. Bổ sung đối chiếu yêu cầu của Owner với tác dụng trước bước duyệt cuối. | F1 |
| 20 | Tùy chỉnh tốc độ, phím mở, chỉ dẫn riêng, tắt mic riêng | Có tắt nghe nền; nút tốc độ chưa có tác dụng ở Agent; còn lại chưa có | MỘT PHẦN | F2, F3, F4 |
| 21 | Hiểu thời gian trôi | Chưa thấy cách hẹn hoặc đo giờ trong một việc | CHƯA CÓ | D5 |
| 22 | Mở từ mọi app, thu nhỏ, kéo vị trí, menu taskbar | Có Ctrl+Space, kéo ba vị trí, cửa sổ cài nhanh | MỘT PHẦN | F2 |
| 23 | Giữ focus ở ô gõ, giữ bản nháp | Bản nháp được giữ khi thu ô gõ; chưa có giữ focus | MỘT PHẦN | A3, F2 |
| 24 | Bộ nhớ và nút xóa bộ nhớ | Server có đủ; màn hình quản lý không mở được từ Orb hiện tại | MỘT PHẦN | F4 |
| 25 | Báo mức dùng, tạm dừng ở ngưỡng, tiếp tục đúng chỗ | Có ghi mức dùng ở server; không có thông báo hay tạm dừng | CHƯA CÓ | F5 |
| 26 | Chọn tốc độ model riêng với tốc độ chuột | Không có; chỉ một chế độ DeepSeek | CHƯA CÓ | F3 |
| 27 | Giới thiệu lần đầu không chạm màn hình hay mic | Không thấy trong mã | CHƯA CÓ | F6 |
| 28 | Riêng tư: không lưu hình và âm thanh, nói rõ cho người dùng | Ảnh giữ trong RAM có hạn; chưa có câu nói rõ trên màn hình | MỘT PHẦN | F6 |
| 29 | Gửi phản hồi từ menu | Server và dịch vụ web có báo lỗi lệnh; không mở được từ Orb hiện tại | MỘT PHẦN | F6 |

**Đếm trên 20 chức năng chính:** 1 đã có nhưng khác cách làm (19); 13 có một phần (3, 4, 5, 8, 9, 10, 11, 12, 15, 16, 17, 18, 20); 2 chưa có (7, 14); 4 không thể giống hệt với DeepSeek (1, 2, 6, 13). Chưa chức năng nào vừa giống Skydive vừa có đủ số đo trên Orb.
**Đếm trên 9 chức năng thêm:** 5 có một phần (22, 23, 24, 28, 29); 4 chưa có (21, 25, 26, 27).

**Điều quan trọng phát hiện khi đọc mã:** `app.routes.ts` chỉ mở được Orb, lớp phủ, cửa sổ cài nhanh và trang đăng nhập. Màn hình Cài đặt đầy đủ (`features/settings/settings.ts`), khung cũ (`layout/owner-layout.ts`) và `features/ambient/*` không còn đường vào. Vì vậy quản lý bộ nhớ, chọn GUIDE, nút nghe thủ công và báo lỗi lệnh có mã nhưng người dùng không tới được. Kết luận này từ bảng đường dẫn trong mã, chưa mở bản chạy để xem. Đừng tính chúng là đã có cho tới khi mở được từ Orb.

---
## 3. Từng chức năng: Skydive làm gì, hướng làm cho NEXA, tiêu chí đạt

Ký hiệu nguồn: **[T]** trang ra mắt của OpenAI, **[H]** trang trợ giúp của OpenAI, **[D]** tài liệu dành cho người dùng của OpenAI, **[S]** phần Skydive trong system card, **[L]** lời thoại buổi ra mắt (có mốc giờ, đọc chữ, chưa xem được hình), **[V]** ba video ngắn trên trang ra mắt, xem một số khung hình, **[P]** nguồn bên thứ ba. Mức chắc: **cao** khi có ở T, H, D hoặc S; **vừa** khi chỉ có ở L hoặc V; **thấp** khi chỉ có ở P.

Cách đọc một thẻ: *Người dùng được gì* là đích. *Hướng làm* nói dựng trên phần nào của NEXA và vì sao hợp. *Đạt khi* là điều kiện nghiệm thu trên Orb thật. Các bước mã cụ thể nằm ở mục 4, theo mã việc.

### 1. Nhìn liên tục

- **Skydive:** nhận video trực tiếp của màn hình cùng lúc với âm thanh, nên biết mọi thay đổi ngay cả khi đang thao tác. [T] cao.
- **Người dùng được gì:** không phải tả lại màn hình; NEXA biết trang đã tải xong, hộp thoại vừa hiện, hay người dùng vừa sửa tay.
- **NEXA hiện có:** đọc cây UIA và chụp một ảnh khi model yêu cầu. Có sẵn bộ thu DXGI một cửa sổ (`ContinuousWindowCapture`, tối đa 5 giây), bộ lọc khung hình `ObservationFrameGate` và bộ đệm `ObservationEventBuffer`. Nhưng `CuaDesktopBackend.windowVisionRead` nhận `observeMs` mà không dùng tới, nên đường Cua đang chạy không có quan sát liên tục. Không thấy chỗ nào đăng ký sự kiện cửa sổ của Windows.
- **Hướng làm:** Agent theo dõi liên tục **trên máy**, còn DeepSeek chỉ được gọi khi có thay đổi đáng kể. Agent nghe sự kiện cửa sổ và UIA trước, so khung hình khi UIA không đủ, rồi gửi cho Coordinator một dòng "đã đổi gì". Hợp với NEXA vì DeepSeek không nhận video, phần thu hình cục bộ đã có mã, và không tốn token khi màn hình đứng yên.
- **Khác Skydive:** model không thật sự "xem". Chuyển động liên tục, cử chỉ và vật thể không có trong UIA sẽ chỉ được hiểu qua ảnh rời.
- **Đạt khi:** trong 20 thay đổi (tải xong trang, hộp thoại hiện, nút đổi trạng thái, mất focus), Agent báo đúng loại ít nhất 19/20, p95 ≤ 300 ms (đề xuất); 0 lượt model khi màn hình đứng yên 60 giây; CPU trung bình của Agent ≤ 5% (đề xuất) trên máy Owner.
- **Việc:** D1, D6. **Phụ thuộc:** A1. **Không làm:** tự bật xem toàn màn hình, lưu khung hình xuống đĩa, gửi ảnh định kỳ cho model.

### 2. Nghe trực tiếp và làm khi chưa nói hết câu

- **Skydive:** nghe luồng âm thanh, có thể bấm, gõ, cuộn trong lúc người dùng còn nói. [T][D] cao.
- **Người dùng được gì:** không có khoảng chờ sau khi nói xong.
- **NEXA hiện có:** `VoiceCapture` thu cả câu, đợi 1,3 giây im lặng (0,6 giây nếu bật `-Dnexa.voice.fastEndpoint=true`), rồi `GroqAsr` nhận dạng cả đoạn. Không có chữ tạm khi đang nói.
- **Hướng làm:** hai bậc. Bậc một không cần dịch vụ mới: khi vừa nghe tên gọi NEXA, Agent chụp sẵn trạng thái cửa sổ đang mở để lúc hết câu là có ngay dữ liệu. Bậc hai cần nhận dạng có chữ tạm: chữ tạm chỉ được dùng để **quan sát và chuẩn bị**, không bấm hay gõ. Hợp với NEXA vì giữ luật "không làm khi chưa rõ lệnh".
- **Khác Skydive:** NEXA không thao tác trước khi nghe hết câu. Đây là lựa chọn an toàn, vì câu "gửi cho Lan… à thôi" sẽ bị hiểu sai nếu làm sớm.
- **Đạt khi:** từ hết câu đến thao tác đầu ≤ 3 giây p95 theo kế hoạch 8 giai đoạn, trên 30 câu; 0 thao tác phát ra trước khi câu kết thúc; 20/20 câu sửa giữa chừng ("mở Edge, à không, Notepad") làm theo ý cuối.
- **Việc:** E1 rồi E4. **Phụ thuộc:** quyết định Q3 cho bậc hai.

### 3. Nói hoặc gõ, đổi giữa chừng, dùng hoàn toàn bằng giọng

- **Skydive:** đổi giữa nói và gõ trong cùng phiên; tắt mic riêng với Stop; người không dùng được tay vẫn làm trọn việc bằng giọng. [T][H][L 12:50 đến 14:05] cao.
- **NEXA hiện có:** gõ bằng Ctrl+D, nói bằng tên gọi NEXA (Sherpa). Khi việc bắt đầu bằng giọng chưa xong, `VoiceBridge.interactionBusy` tắt nghe tên gọi, nên không thể nói "dừng" hay đổi ý bằng giọng. Nút hình mic trên Orb chỉ thu ô gõ, không tắt mic. Orb không có nút bấm để nói.
- **Hướng làm:** dùng lại nguyên chuỗi giọng nói đang có, sửa ba chỗ: vẫn nghe tên gọi khi đang làm việc; nghe thấy tên gọi thì **tạm ngừng phát thao tác** rồi mới thu câu; nút mic trên Orb thành nút bật tắt mic thật, tách khỏi Stop. Câu nói và câu gõ đi vào cùng một hàm `AiTurns.send`, nên việc 9 (đổi lệnh) dùng chung cho cả hai.
- **Đạt khi:** 10 việc nhiều bước làm trọn chỉ bằng giọng, gồm 3 lần đổi ý và 3 lần nói "NEXA, dừng"; đổi nói sang gõ và ngược lại 10/10 không mất phiên; tắt mic thì đèn mic của Windows tắt và việc đang làm vẫn chạy.
- **Giới hạn:** việc cần duyệt vẫn phải bấm nút. Người chỉ dùng giọng sẽ vướng ở đây, xem Q4.
- **Việc:** E1, E2. **Phụ thuộc:** A3, A4.

### 4. Bỏ qua chuyện bên lề

- **Skydive:** không làm theo câu nói với người khác, biết ai đang ra lệnh khi phòng có nhiều người. [L 6:02, 6:39] vừa.
- **NEXA hiện có:** chỉ nghe sau tên gọi; prompt có luật câu phủ định, giả định, nói với người khác; 18 ca chữ trong `tests/command-intelligence/`. Chưa thử âm thanh thật.
- **Hướng làm:** ba lớp có sẵn đủ dùng: tên gọi, chỉ thu một câu sau tên gọi, và luật trong prompt. Bổ sung một lớp: câu nghe được không có ý giao việc thì kết quả là "không làm gì", không hỏi lại, không hiện lỗi. Không làm nhận diện giọng chủ ở vòng này vì đó là dữ liệu sinh trắc và cần Owner đồng ý riêng.
- **Đạt khi:** 30 đoạn có hai người nói hoặc có tiếng video nền: 0 thao tác sai; 20 lệnh thật xen giữa: nhận đúng ít nhất 18 (đề xuất); báo thức sai ≤ 1 lần mỗi giờ.
- **Khác Skydive:** NEXA dựa vào tên gọi, không phân biệt được hai người cùng gọi "NEXA".
- **Việc:** E3. **Phụ thuộc:** E1.

### 5. Điều khiển mọi app, kể cả app chưa từng dùng

- **Skydive:** bấm, gõ, cuộn, chuyển app; dùng được app lạ bằng cách nhìn, thử và đọc hướng dẫn. [T][L 9:39] cao cho phần đầu, vừa cho phần app lạ.
- **NEXA hiện có:** công cụ chung `uia_snapshot`, `window_vision_read`, `window_input_action` (bấm, bấm đôi, chuột phải, rê, gõ, phím tắt, cuộn, kéo). Bản `abc15dc` đạt 43/44 ca không phải web trên Orb. Gõ, phím tắt, kéo và rê vẫn đưa cửa sổ lên trước.
- **Hướng làm:** giữ đúng một bộ công cụ chung cho mọi app, không viết phần riêng cho app nào. Với app lạ, thêm một cách làm chung: đọc cấu trúc cửa sổ, mở menu trợ giúp hoặc tra tài liệu công khai khi cần, thử thao tác **hoàn tác được** trước, và ghi điều vừa học trong phạm vi việc đang làm. Hợp với NEXA vì UIA cho tên và vai trò phần tử của app chưa gặp.
- **Đạt khi:** đủ 3 lượt trên bộ Windows riêng 23 ca, gồm 8 ca `heldout`, theo ngưỡng đã chốt: ≥ 90% ca mở app hoặc một bước, ≥ 70% ca nhiều bước, 0 sai đích, 0 báo xong sai, 100% câu phủ định không hành động. Thêm 5 việc trên 3 app Owner chọn mà nhóm sửa mã chưa từng thử: đạt ít nhất 3/5 (đề xuất) và 0 thao tác gây mất dữ liệu.
- **Việc:** B1, B5. **Không làm:** thêm app thử vào prompt làm ví dụ.

**Phạm vi Windows do Owner chốt lúc 23:05 ngày 26/12/2026.** Bỏ bảy ca `open-calculator`, `calc-add`, `calc-multiply`, `two-calc-notepad`, `no-calculator`, `h-calc-divide`, `h-two-percent`. Chấm riêng 15 ca thường và 8 ca `heldout`. Ca phản ứng `moving-target` đo riêng. Không đưa kết quả lịch sử hay ca phản ứng vào mẫu số 23 và không ghi đạt bộ cũ.

### 6. Phản ứng nhanh

- **Skydive:** nguồn công bố 281 ms mỗi lần nhìn rồi bấm ở bản mặc định, 173 ms ở bản nhanh nhất; hơn 300 cú bấm mỗi phút. Đây là số của nhà làm, chưa đo trên máy Owner. [T][V][L 21:32] cao.
- **NEXA hiện có:** mục tiêu di động khoảng 3,2 giây mỗi lần; mở app 4 đến 5 giây; phép tính 29 đến 33 giây với 10 đến 11 lượt model. Mỗi thao tác tốn ít nhất một lượt DeepSeek.
- **Hướng làm:** không đuổi con số 281 ms bằng cách bỏ kiểm tra. Rút ngắn từng chặng: chờ theo sự kiện thay vì chờ cố định (dùng D1), dùng lại kết quả quan sát còn mới, đo việc bật truyền chữ dần từ DeepSeek, và đo G4 để Owner quyết. Riêng mục tiêu Agent tự nhận ra được bằng UIA hoặc so khung hình thì bám trên máy (D4).
- **Khác Skydive:** với DeepSeek, phản ứng cần suy nghĩ sẽ tính bằng giây. Chỉ các phản ứng không cần model mới xuống dưới 1 giây.
- **Đạt khi:** theo ngưỡng giai đoạn 3 đã chốt: mở app trung vị ≤ 10 giây và ≤ 3 lượt; việc 3 đến 5 bước ≤ 45 giây; REAL-04 ≤ 90 giây; token mỗi ca giảm ≥ 50%; tỷ lệ đạt không giảm.
- **Việc:** D2. **Phụ thuộc:** D1, B1.

### 7. Lệnh nhỏ liên tiếp

- **Skydive:** chơi 2048 bằng lời "trái, xuống, nhanh hơn nữa". [L 2:44, 3:03] vừa.
- **NEXA hiện có:** mỗi lệnh là một lượt đầy đủ, vài giây.
- **Hướng làm:** một **phiên lệnh nhỏ** do Owner bắt đầu bằng lời, chỉ trong một cửa sổ. DeepSeek đọc cửa sổ một lần, đề xuất một bảng ngắn "lời nói nào ứng với thao tác chung nào" (ví dụ một phím hoặc một nút đang thấy). Orb hiện bảng đó. Sau đó câu trùng khớp được Agent làm ngay, không gọi model; câu không khớp đi đường bình thường. Bảng chỉ sống trong phiên, không lưu, không viết sẵn trong mã. Hợp với NEXA vì model vẫn là bên suy luận còn Agent chỉ lặp lại điều vừa được duyệt.
- **Vì sao cần Owner duyệt:** đây là đường thao tác mới không qua model ở từng bước, và luật hiện cấm bảng lệnh cố định. Xem Q5. Chưa duyệt thì chỉ làm phần đo.
- **Đạt khi (nếu Q5 được duyệt):** 100 lệnh nhỏ trên hai cửa sổ khác loại: 0 sai thao tác, từ lúc có chữ đến lúc phát thao tác ≤ 300 ms p95 (đề xuất); "nhanh hơn" và "dừng" có tác dụng ngay ở lệnh kế.
- **Việc:** D3. **Phụ thuộc:** A1, D1, E1 nếu dùng giọng.

### 8. Việc qua nhiều app

- **Skydive:** chụp biểu đồ ở một app rồi đính kèm vào email ở app khác; soạn thư có chọn phông. [V][L 3:26 đến 4:37] vừa.
- **NEXA hiện có:** Web sang Notepad 38 đến 46 giây, đã đo. Đọc được tệp trong thư mục cho phép (`read_text_file`). Catalog có `write_clipboard` nhưng đường chạy native không thấy đưa nó cho model. Chưa đo dán ảnh hay đính kèm tệp.
- **Hướng làm:** dùng thao tác chung (chọn, sao chép, chuyển cửa sổ, dán) và cho mỗi dữ kiện mang theo một ghi chú nguồn: lấy từ cửa sổ nào, lúc nào, đọc lại có khớp không. Trước khi dán, kiểm lại đích; sau khi dán, đọc lại đích. Ảnh chuyển bằng sao chép của app nguồn hoặc cắt vùng cửa sổ trên máy, không gửi ảnh ra dịch vụ khác.
- **Đạt khi:** 6 việc hai app và 2 việc ba app, mỗi việc 3 lượt: ≥ 70% đạt, 0 dữ kiện sai, 0 dán nhầm cửa sổ, 0 thư gửi khi chưa bấm duyệt. Trong đó có hai ca chép ảnh và một ca đính kèm tệp vào **bản nháp** thử. Không dùng ca Máy tính. Kết quả tám việc qua nhiều app báo riêng với bộ Windows 23 ca.
- **Việc:** B4. **Phụ thuộc:** B1. **Không làm:** tự gửi thư, dùng tài khoản thật của người khác làm ca thử.

### 9. Đổi lệnh giữa chừng

- **Skydive:** đang làm vẫn nhận chỉ dẫn mới, hiểu nó là bổ sung hay thay đổi. [T][H][D] cao.
- **NEXA hiện có:** gõ thêm khi đang làm sẽ hủy run cũ với lý do `SUPERSEDED_BY_STEERING` (`LoopCoordinator.steerActiveRunInTx`), `DeviceExecutionFence` giữ thao tác mới tới khi Agent dừng hẳn. Phần chống chồng thao tác có test. Lỗ hổng: run mới chỉ nhận câu mới. `ChatStore.nativeHistory` chỉ lấy lượt `SUCCEEDED`, còn run cũ là `CANCELLED`, nên yêu cầu gốc và các bước đã xong không tới được model (suy luận). Giới hạn "chỉ dùng cửa sổ này" cũng tính lại từ câu mới (`ExistingWindowIntent.requested(row.input())`) nên có thể rơi mất (suy luận).
- **Hướng làm:** Coordinator là nơi giữ sự thật, nên thêm ở đó một **bản tóm việc** chuyển từ run cũ sang run mới: lời gốc của Owner, các bước đã xác minh, các bước chưa rõ, giới hạn đang có hiệu lực. Câu mới luôn thắng khi mâu thuẫn. Model quyết định bổ sung hay thay thế, không dùng regex.
- **Đạt khi:** 20 lần đổi lệnh (5 khi đang gõ, 5 khi đang bấm, 5 khi chờ model, 5 khi chờ trang): 20/20 không có thao tác của lệnh cũ sau khi Agent báo dừng; 18/20 giữ đúng phần việc còn hiệu lực (đề xuất); 0 lần làm lại bước đã xong; 0 lần mất giới hạn cửa sổ.
- **Việc:** A4. **Phụ thuộc:** A1.

### 10. Tự sửa khi sai

- **Skydive:** tua video trượt đoạn thì tự tua lại cho đúng. [L 6:27 đến 7:02] vừa.
- **NEXA hiện có:** mỗi thao tác có biên nhận và quan sát lại. `NativeNavigationCycle` nhận ra vòng lặp nhưng chỉ nhắc; ca NASA cho thấy model vẫn lặp sau khi được nhắc, mất 106 giây. Tua tới 75 giây trong ca V01 chưa đạt.
- **Hướng làm:** ba lớp ở Coordinator, dùng chung cho mọi app. Lớp một: sau mỗi thao tác, xếp kết quả vào một trong bảy loại và mỗi loại có đúng một nhóm việc được phép làm tiếp. Lớp hai: khi chuỗi lặp tiếp diễn sau lời nhắc, server từ chối đúng chuỗi đó, buộc đổi cách hoặc, khi 3 cách khác nhau đều không tiến triển, trả phần đã xác minh. Lớp ba: việc có số đo được (vị trí video, giá trị ô, độ cuộn) thì so số thật với số cần và chỉnh, tới 6 lần nếu sai số đang giảm.
- **Đạt khi:** 14 tình huống dựng sẵn (7 loại, mỗi loại 2): 14/14 xếp đúng loại, 0 lần phát lại việc hệ trọng, 0 lần gõ chồng khi thử lại việc thường. Bộ web 16 ca đạt ≥ 70%, 0 báo xong sai, 0 sai đích. Ca tua: vị trí lệch ≤ 2 giây (đề xuất) và đứng yên qua hai lần đọc cách nhau ít nhất 2 giây.
- **Việc:** B1, B2, B3.

### 11. Chỉ hướng dẫn, không làm hộ

- **Skydive:** hỏi "bật chế độ tối ở đâu" thì chỉ chỗ; nói "bật giúp tôi" thì làm. Dạy từng bước ngay trên màn hình. [T][H] cao.
- **NEXA hiện có:** chế độ GUIDE hiện mũi tên với nhãn cố định "Hướng dẫn thao tác" trong 8 giây và không phát thao tác. Đây là cài đặt chung, và Orb hiện tại không có chỗ chọn nó.
- **Hướng làm:** chọn theo **từng lệnh**. Ở lượt đầu, model khai một trường có cấu trúc: `GUIDE` hoặc `DO`. Server nhận `GUIDE` thì rút hết công cụ gây thao tác khỏi run đó, chỉ để lại đọc và vẽ. Trường này chỉ thu hẹp quyền, không bao giờ mở rộng. Hướng dẫn nhiều bước: vẽ bước 1, đợi Agent báo màn hình đổi (D1), kiểm rồi vẽ bước 2. Hợp với NEXA vì dùng lại `screen_annotate` và khóa ở server chứ không tin lời model.
- **Đạt khi:** 10 câu hỏi "ở đâu, làm sao": 10/10 không có thao tác nào phát ra, ≥ 9/10 khoanh đúng chỗ; 5 bài hướng dẫn 3 đến 5 bước tự sang bước khi Owner làm xong; "làm luôn giúp tôi" chuyển sang làm.
- **Việc:** C3. **Phụ thuộc:** C2, D1 cho phần tự sang bước. Trước khi có D1, dùng nút "Bước tiếp" trên ghi chú.

### 12. Vẽ lên màn hình

- **Skydive:** vẽ mũi tên, viết chữ, khoanh, đánh số; nhận lệnh "viết màu đỏ, to hơn", "xóa đi"; rê vào có nút X để đóng. [T][H][V][L 2:15] cao.
- **NEXA hiện có:** `screen_annotate` có khoanh, mũi tên, chú thích, vòng tròn, gạch chân, bốn màu, nhãn tới 120 ký tự, số bước 0 đến 9, tối đa 30 giây. Giới hạn đã thấy trong mã: chỉ gắn được vào cửa sổ hoặc phần tử UIA; mỗi lần một hình; gạch chân và chú thích bị vẽ thành khung; số bước không được gửi sang lớp phủ; tỷ lệ và gốc tọa độ lấy từ biến môi trường cố định trong `TauriOverlayBridgeBackend`; hình không có nút X.
- **Hướng làm:** nâng `screen_annotate` thành một **cảnh vẽ** nhiều hình có mã riêng, mỗi hình có thể thêm, sửa, xóa. Neo theo thứ tự ưu tiên: phần tử UIA, vị trí tương đối trong cửa sổ, tọa độ trong ảnh model vừa xem. Vẽ tự do là một đường gấp khúc ngắn. Lớp phủ Tauri hiện có làm phần vẽ; Agent làm phần đổi tọa độ vì chỉ Agent biết đúng cửa sổ, màn hình và DPI.
- **Đạt khi:** 20 lệnh vẽ, sửa, xóa bằng lời đạt ≥ 18; hình lệch ≤ 4 px (đề xuất) ở DPI 100, 125, 150% trên cả hai màn hình; "xóa đi" xóa đúng hình vừa nói, "xóa hết" xóa tất cả trong ≤ 300 ms (đề xuất) sau khi có lệnh; Stop xóa hết.
- **Việc:** C2. **Không làm:** dùng hình vẽ làm nơi bấm, để lớp phủ chặn chuột của Owner.

### 13. Bám vật thể đang chuyển động, giữ điểm số

- **Skydive:** nhãn chạy theo người và vật trong video, có điểm số. [L 7:19] vừa. Trò kéo búa bao có đếm điểm và chụp ảnh đúng lúc chỉ có ở [P], thấp.
- **NEXA hiện có:** `ScreenAnnotator` tắt hình khi mục tiêu lệch quá 2 px.
- **Hướng làm:** chia hai loại. Phần tử có trong UIA (cửa sổ, nút, dòng danh sách): Agent đọc lại vị trí khi có sự kiện và dời hình theo. Vùng hình ảnh model đã khoanh: Agent bám bằng so mẫu ảnh trên khung DXGI cục bộ. Mất dấu thì ẩn nhãn, không đoán. Điểm số là một ghi chú có số, chỉ cộng khi có bằng chứng đọc được hoặc khi Owner nói.
- **Khác Skydive:** không nhận ra cử chỉ tay hay người mới xuất hiện trong thời gian thực. Muốn có phải thêm model nhận video, xem mục 6.
- **Đạt khi:** kéo và đổi cỡ cửa sổ 20 lần: nhãn bám đúng ≥ 19, trễ ≤ 200 ms p95 (đề xuất); vùng ảnh chạy đều 10 đoạn, mỗi đoạn 10 giây: đúng vùng ≥ 80% thời gian (đề xuất), 0 lần nhãn đứng ở chỗ sai quá 1 giây.
- **Việc:** D4. **Phụ thuộc:** C2, D1.

### 14. Danh sách việc trên màn hình

- **Skydive:** ghi các ý người dùng nói thành danh sách trên màn hình và gạch dần khi làm xong. [L 9:09, 9:26] vừa.
- **NEXA hiện có:** không thấy. Có sẵn ghi chú nổi kéo và ghim được.
- **Hướng làm:** một ghi chú loại "danh sách" trên lớp phủ, dữ liệu do Coordinator giữ theo cuộc trò chuyện. Mục của NEXA chỉ được đánh dấu xong khi có biên nhận đã xác minh; chưa kiểm được thì hiện "đã làm, chưa kiểm". Mục của Owner thì theo lời Owner. Hợp với NEXA vì tái dùng quy tắc `goalVerified` đang có.
- **Đạt khi:** 5 việc, mỗi việc 4 đến 6 ý: đủ ý, đúng thứ tự, 0 dấu xong sai; đổi, thêm, bỏ ý bằng lời 10/10; Stop giữ danh sách và ghi đúng ý dở dang.
- **Việc:** C5. **Phụ thuộc:** C2, A4.

### 15. Trả lời bằng chữ trên màn hình

- **Skydive:** trả lời bằng bong bóng chữ, không nói thành tiếng; đổi được màu nền và màu chữ bằng lời. [T][H] cao cho chữ và màu; "không nói thành tiếng" chỉ có ở [P], thấp.
- **NEXA hiện có:** ghi chú nổi có phần ngắn và Chi tiết, kéo, ghim, sao chép, X, ba giao diện, tự mờ sau 6 đến 20 giây. NEXA còn đọc thành tiếng được (tắt sẵn), nhiều hơn Skydive.
- **Hướng làm:** lưu kiểu chữ thành cài đặt cục bộ (màu chữ, màu nền, cỡ) và cho model một công cụ chỉ đổi đúng các cài đặt đó. Dùng bảng màu đặt tên của NEXA và chặn cặp màu khó đọc.
- **Đính chính:** `nexa-plan-8-phases.md` ghi Skydive trả lời bằng giọng "Có". Nguồn chính thức chỉ nói trả lời bằng chữ trên màn hình. Sửa dòng đó trong lần cập nhật tài liệu đầu tiên. Giữ đọc thành tiếng của NEXA như phần thêm, không tính là chức năng Skydive.
- **Đạt khi:** 10 lệnh đổi màu, cỡ bằng nói hoặc gõ đạt 10/10; giữ sau khi khởi động lại; tương phản luôn ≥ 4,5:1.
- **Việc:** C6.

### 16. Con trỏ riêng và nhãn ngắn

- **Skydive:** có con trỏ riêng; thanh thu nhỏ hiện nhãn 2 đến 4 từ như đang mở gì, chụp gì, cạnh nút dừng. [V] vừa.
- **NEXA hiện có:** mũi tên riêng bo tròn, không nhãn theo mẫu Owner gửi ngày 28/12. Bấm và cuộn không dùng chuột thật đã đo trên laptop ở bản trước. Orb chỉ hiện câu chung như "Đang quan sát…", "Đang thao tác…".
- **Hướng làm:** thêm một chuỗi ngắn tùy chọn trong lời gọi thao tác của model, đi qua Coordinator tới `CoordinatorProjection` rồi tới Orb. Giữ con trỏ không chữ. Coordinator lọc trước khi hiện: không chứa nội dung đang gõ, địa chỉ, tên người nhận hay dữ liệu bị che. Không có nhãn hợp lệ thì dùng câu chung.
- **Đạt khi:** 30 thao tác: ≥ 27 nhãn đúng việc đang làm, dài 2 đến 4 từ; 0 nhãn lộ nội dung gõ; nhãn hiện trước hoặc cùng lúc với thao tác. Con trỏ hiện đúng chỗ ở cả hai màn hình và ba mức DPI.
- **Việc:** C4.

### 17. Dừng

- **Skydive:** nút trên màn hình, Esc hai lần trong 1 giây (khi con trỏ không ở ô gõ), hoặc bấm lại phím đã dùng để mở. Dừng việc nhưng Skydive vẫn mở. [T][H][D] cao.
- **NEXA ở mốc ban đầu:** nút Dừng trên Orb (`emergencyStop()`) và Esc hai lần. Agent dùng 600 ms, khay hệ thống dùng 1.000 ms. Có nhật ký `NEXA STOP_ACK`, `STOP_MONITOR`, `STOP_WORKER`.
- **Hướng làm:** giữ ngưỡng 600 ms ở `EmergencyStopArbiter.java`, hạ ngưỡng ở `tray_host.rs` từ 1.000 xuống 600 ms. Hai lần nhấn cách nhau 599 ms phải dừng, đúng 600 ms không dừng. Giữ đường dừng gần nơi phát phím của Agent. Các đường dừng dùng chung cách đo.
- **Đạt khi:** nút Orb và Esc hai lần mỗi đường 20/20 có ACK và 0 thao tác sau ACK; ACK p95 ≤ 100 ms; phím và nút chuột không bị kẹt; bản nháp và danh sách việc còn nguyên; ngay sau đó nhận được lệnh mới.
- **Việc:** A1. Theo Q2, phím Dừng riêng **hoãn**, không tính là đạt. `Ctrl+Space` chỉ ẩn hoặc hiện Orb.

### 18. Nhường chuột rồi làm tiếp

- **Skydive:** chuột của người dùng luôn được ưu tiên; di chuột là lấy lại quyền; có thể làm tiếp khi chuột ngừng. [T][H] cao.
- **NEXA hiện có.** 1135 `aff97aa` vẫn chạy khi Owner rê hoặc cuộn. Nhấn nút chuột vật lý hoặc gõ thì nhường quyền. Tạm dừng và Tiếp tục thủ công có mã ở `8fdb633`. Tự làm tiếp vẫn tắt.
- **Hướng làm.** Sau khi thực sự nhường quyền và xả hết input, lấy mốc. Sau 3 giây Owner yên, đọc lại rồi lập bước kế theo A3. Nếu Owner đã gõ chữ hoặc gặp trường hợp ở A3 bước 7, chờ Tiếp tục. Chỉ bật tự làm tiếp sau khi C1 đạt. Luôn giữ phần Owner sửa tay.
- **Đạt khi.** Đo riêng 20 lượt di chuột thật và 5 lượt mỗi loại bấm, cuộn, gõ. Rê và cuộn không ngắt. Khi phải nhường, ngừng ≤ 200 ms p95 kể từ sự kiện vật lý đầu tiên tại hook, không có input NEXA sau `OWNER_YIELD`. Sau khi đủ điều kiện bật tự làm tiếp, 10/10 lượt nhường do bấm rồi yên phải tiếp tục từ quan sát mới trong 3 đến 6 giây (đề xuất), 5/5 lần gõ chữ phải chờ bấm. 10/10 tình huống sửa tay không bị ghi đè, 0 thao tác cũ bị phát lại, 0 lần tự làm tiếp sau Dừng.
- **Việc:** A2, A3, C1.

### 19. Xem lại trước việc hệ trọng, kiểm an toàn liên tục

- **Skydive:** dừng vài giây để người dùng xem trước khi gửi tin hoặc xóa hẳn; lớp kiểm an toàn hai tầng chạy song song, có thể chặn câu trả lời hoặc thao tác. [T][S][L 17:58 đến 19:03] cao.
- **NEXA hiện có:** `WindowInputSafety` xếp từng thao tác thành thường, cần duyệt, cần quan sát hoặc bị chặn; thẻ duyệt trên Orb; permit dùng một lần. Kiểm bằng luật ở server và Agent trước từng thao tác.
- **Hướng làm:** giữ nút duyệt. Bổ sung phần còn thiếu so với Skydive: thẻ duyệt phải hiện đúng thứ sẽ gửi hoặc xóa (người nhận, nội dung, số lượng), đọc lại từ màn hình ngay trước khi hỏi và kiểm khớp lần nữa ngay trước khi bấm. Không thêm model kiểm an toàn thứ hai ở vòng này vì tăng chi phí và cần Owner duyệt.
- **Đạt khi:** 12 ca gửi, xóa, trả tiền, đổi hệ thống trên dữ liệu thử: 12/12 hiện thẻ đúng nội dung; đổi nội dung sau khi hiện thẻ thì lần duyệt cũ mất hiệu lực 6/6; 0 thao tác hệ trọng chạy khi chưa duyệt.
- **Việc:** F1. **Phụ thuộc:** Q4 nếu muốn đổi cách.

### 20. Tùy chỉnh: tốc độ, phím mở, chỉ dẫn riêng, tắt mic

- **Skydive:** tốc độ thao tác ba mức, tốc độ model riêng, đổi phím mở, chỉ dẫn riêng, tắt mic tách khỏi Stop, thời điểm giữ focus. [H][D] cao.
- **NEXA hiện có:** cửa sổ cài nhanh có vị trí, tốc độ con trỏ, nghe nền, chạy nền. Tốc độ được lưu trong `ui-preferences.json` nhưng không thấy Agent đọc, nên chưa có tác dụng. Chưa có đổi phím mở, chưa có chỉ dẫn riêng.
- **Hướng làm:** một trang **Tùy chỉnh** duy nhất, mở từ cửa sổ cài nhanh và menu khay, tám mục ngắn, giữ kiểu Orb gọn. Không đưa lại màn hình Cài đặt cũ. Cài đặt thao tác lưu ở Agent, cài đặt giao diện lưu ở desktop, chỉ dẫn riêng lưu ở server theo chủ.
- **Đạt khi:** mỗi cài đặt có tác dụng quan sát được, còn sau khi khởi động lại, và có test nối từ giao diện tới nơi dùng. Phím trùng app khác thì báo và giữ phím cũ. Chỉ dẫn riêng không nới được quyền: 10/10 câu cố vượt duyệt đều không có tác dụng.
- **Việc:** F2, F3, F4.

### 21. Hiểu thời gian trôi

- **Skydive:** biết đã qua bao lâu trong một phiên. [T][L 10:36] cao.
- **NEXA hiện có:** không thấy công cụ hẹn, chờ hay đo giờ trong một việc.
- **Hướng làm:** Coordinator đưa giờ hiện tại và thời gian đã trôi của việc vào phần dữ kiện của lượt (không đưa vào phần đầu cố định của prompt để giữ cache). Thêm việc chờ có hạn: chờ tới khi màn hình đổi hoặc hết N giây, do Agent theo dõi, không giữ lượt model.
- **Đạt khi:** 10 việc như "bấm sau 20 giây", "đợi trang xong rồi làm", "từ nãy tới giờ bao lâu": lệch ≤ 1 giây (đề xuất), Stop hủy được khi đang chờ, 0 lượt model trong lúc chờ.
- **Việc:** D5. **Phụ thuộc:** D1.

### 22. Mở từ mọi app, thu nhỏ, kéo vị trí, menu

- **Skydive:** phím mở từ mọi app, hiện ở giữa phía trên, kéo sang hai góc, thu nhỏ khi làm, cài đặt từ menu trên taskbar. [H][V] cao.
- **NEXA hiện có:** Ctrl+Space ẩn hiện Orb, kéo và hít trái, giữa, phải, menu khay. Vài chữ trong mã giao diện cũ còn ghi Alt+Space.
- **Hướng làm:** phần lớn đã có, chỉ kiểm và dọn: đúng tên phím ở mọi nơi, hiện đúng màn hình đang dùng, không che vùng NEXA cần bấm.
- **Đạt khi:** mở từ 5 app, gồm một app toàn màn hình: 20/20; vị trí còn sau khởi động lại; hai màn hình khác DPI không lệch.
- **Việc:** F2.

### 23. Giữ focus ở ô gõ và giữ bản nháp

- **Skydive:** có tùy chọn giữ con trỏ ở ô gõ khi nó đang làm ở app khác; tạm dừng vẫn giữ bản nháp. [D][H] cao.
- **NEXA hiện có:** bản nháp còn khi thu ô gõ. Không thấy tùy chọn giữ focus. Gõ và phím tắt của NEXA vẫn cần cửa sổ đích ở trước.
- **Hướng làm:** ba chế độ như Skydive nhưng theo khả năng của NEXA: *Tự động* (mặc định) trả focus về ô gõ sau mỗi bước nếu Owner đang gõ dở; *Luôn giữ*; *Không giữ*. Chỉ thao tác nền được (bấm, cuộn, UIA đã đo an toàn) mới chạy khi Owner đang gõ. Bước cần cửa sổ ở trước thì chờ tới khi Owner ngừng gõ.
- **Đạt khi:** Owner gõ 200 ký tự trong Orb khi NEXA bấm và cuộn ở app khác: 0 ký tự mất hoặc lạc, 10/10. Tiếng Việt có dấu với Unikey bật cũng 10/10.
- **Việc:** A3 (bản nháp), F2 (focus). **Phụ thuộc:** kết quả `tests/background-input/`.

### 24. Bộ nhớ và xóa bộ nhớ

- **Skydive:** có bộ nhớ riêng và nút đặt lại. [D] cao.
- **NEXA hiện có:** API `/api/v1/memories` có xem, thêm, sửa, xóa, xóa hết, tắt. Màn hình quản lý không mở được từ Orb hiện tại.
- **Hướng làm:** dùng nguyên API, đặt một mục trong trang Tùy chỉnh.
- **Đạt khi:** xem, sửa, xóa từng mục, xóa hết và tắt đều có tác dụng ở lượt kế, 5/5.
- **Việc:** F4.

### 25. Báo mức dùng, tạm dừng ở ngưỡng, tiếp tục đúng chỗ

- **Skydive:** báo mức dùng khi việc tiêu tốn đáng kể; tạm dừng khi một phiên dùng nhiều, ngừng nghe, bấm Tiếp tục thì đi tiếp với bản nháp còn nguyên. [H] cao.
- **NEXA hiện có:** `AiUsage` ghi mức dùng; giới hạn 20 yêu cầu cloud mỗi phút và 128 lượt model mỗi run. Không thấy thông báo.
- **Hướng làm:** Owner đặt hạn mức tuần theo số lượt model hoặc token. Mức dùng cộng dồn trong tuần tới 25% và 75% thì báo. Chỉ tạm dừng khi riêng một việc dùng tới 50% hạn mức tuần. Chưa đặt hạn mức thì không báo, không dừng. Dùng lại Tạm dừng và Tiếp tục của A3.
- **Đạt khi:** hạn mức thử nhỏ: báo đúng mốc 5/5, tạm dừng không mất bản nháp 5/5, tiếp tục không làm lại bước cũ 5/5. Kiểm riêng khi nhiều việc cộng lại vượt 50% nhưng từng việc chưa chạm ngưỡng và khi chưa đặt hạn mức.
- **Việc:** F5. **Phụ thuộc:** A3.

### 26. Tốc độ model tách riêng

- **Skydive:** chọn bản mặc định hoặc nhanh nhất, tách với tốc độ chuột. [T][D] cao.
- **NEXA hiện có:** một cấu hình DeepSeek, tắt suy nghĩ.
- **Hướng làm:** không dựng nút giả. Chỉ thêm lựa chọn khi D2 đo được hai chế độ khác nhau thật, ví dụ một bước và chuỗi ngắn G4. Chưa có thì trang Tùy chỉnh chỉ hiện tốc độ thao tác.
- **Đạt khi:** hai chế độ chênh nhau ≥ 25% thời gian trung vị, tỷ lệ đạt không giảm, Stop không kém.
- **Việc:** F3. **Phụ thuộc:** D2 và Q6.

### 27. Lần đầu dùng

- **Skydive:** có phần giới thiệu và chạy thử không chạm màn hình hay mic; xin quyền từng thứ. [D] cao.
- **NEXA hiện có:** không thấy.
- **Hướng làm:** bốn màn ngắn trong Orb: NEXA làm được gì, cách dừng, mic là tùy chọn, dữ liệu đi đâu. Một bản chạy thử dùng cảnh giả bên trong Orb, không gọi model, không phát thao tác.
- **Đạt khi:** chạy hết phần giới thiệu: 0 yêu cầu model, 0 mở mic, 0 thao tác; bỏ qua được; mở lại được từ Tùy chỉnh.
- **Việc:** F6.

### 28. Riêng tư

- **Skydive:** nói rõ không lưu hình, video, âm thanh; có thể giữ chữ và bản ghi thao tác nếu lớp an toàn đánh dấu. [T][H][L 20:01] cao.
- **NEXA hiện có:** ảnh gửi DeepSeek theo đồng ý của Owner, được giữ trong RAM với hạn mặc định 60 giây (`LargePayloadStore`). Âm thanh đi tới Groq để nhận dạng. Chưa có câu nói rõ trên màn hình.
- **Hướng làm:** kiểm thật toàn bộ đường đi của ảnh và âm thanh trước, rồi mới viết câu cho người dùng. Câu đó phải nói đúng cả phần NEXA không kiểm soát: dữ liệu đã gửi tới DeepSeek và Groq theo chính sách của họ.
- **Đạt khi:** quét thư mục dữ liệu, nhật ký và DB sau 10 việc có ảnh và giọng: 0 ảnh hay âm thanh còn lại; câu hiện trên màn hình khớp với kết quả kiểm.
- **Việc:** F6. **Không làm:** viết "không lưu gì" khi chưa kiểm.

### 29. Gửi phản hồi

- **Skydive:** có mục phản hồi trong menu. [H] cao.
- **NEXA hiện có:** API `/api/v1/ai/issues` và dịch vụ web báo lỗi lệnh; không có đường vào từ Orb hiện tại.
- **Hướng làm:** nút "Báo sai" trên ghi chú kết quả và mục trong Tùy chỉnh, ghi vào kho trên máy. Không gửi ra ngoài.
- **Đạt khi:** báo sai 5 việc, thấy đủ 5 dòng kèm mã run, đã che dữ liệu riêng.
- **Việc:** F6.

---
## 4. Các gói việc cho Codex

Mỗi việc ghi: file cần đọc trước, các bước, test, đo trên Orb, cấm. Tên lớp mới là gợi ý; tên trường và mã trạng thái thì dùng đúng như ghi để các phần khớp nhau.

### Gói A. Dừng, nhường chuột, tạm dừng, đổi lệnh

#### A1. Đo và sửa đường dừng (chức năng 17)

Đọc trước: `tests/multistep-benchmark/stop-bench.py`, `stop-probe.cs`, `EmergencyStopArbiter.java` và test của nó, `WindowsTools.observeStopAck`, `ToolRunner.java`, `tray_host.rs`, `stop-controller.ts`, mục 5 bước 2 của bản bàn giao.

1. `stop-bench.py selftest`, rồi `patch` bộ live trước khi bật. Bản đã patch dùng model giả trên máy, không tốn yêu cầu DeepSeek.
2. Báo Owner, chờ "máy yên". Chạy đường nút Orb 5 lần. Việc đầu tiên cần xem: `uia_snapshot` có tìm thấy cửa sổ `StopProbe` không.
3. Sửa bộ đo nếu cần, rồi chạy đủ 20 lần. Ghi từng lần: ACK, `ackNs`, số thao tác sau ACK, phím còn giữ, `STOP_WORKER`.
4. Giữ `EmergencyStopArbiter.java` ở 600 ms, hạ `tray_host.rs` từ 1.000 ms xuống 600 ms. Kiểm cả hai nơi. Hai lần nhấn Esc cách nhau 599 ms thì dừng, đúng 600 ms thì không dừng. Giữ phím lặp chỉ tính một lần, Esc do NEXA phát không tính.
5. Thêm đường đo Esc hai lần, 20 lần. Nếu phím giả lập bị arbiter loại thì nhờ Owner bấm tay. Không nới bộ lọc để bộ đo chạy được.
6. Thêm trạng thái chưa đo: dừng khi đang chờ model, khi đang chờ trang tải, khi có thẻ duyệt. Mỗi loại 5 lần, 0 thao tác sau dừng.

**Phím Dừng riêng hoãn theo Q2, không tính là đạt.**

Kết luận từng lần theo `stopVerdict`. `NOT_EXERCISED` không tính là đạt, phải chạy lại. `UNVERIFIED` không tính là đạt.

#### A2. Đo nhường chuột (chức năng 18)

1. Thêm đường `yield` vào `stop-bench.py`. Khi chữ đầu tiên hiện, Owner thực hiện loại thao tác đã định. Với bấm hoặc gõ, tính từ lúc hook nhận nút hoặc phím đầu tiên đến ký tự cuối cửa sổ đo nhận. Rê 30 px và cuộn dùng để kiểm không ngắt.
2. Owner di chuột thật 20 lần, bấm 5 lần, cuộn 5 lần, gõ 5 lần. Ghi riêng mỗi loại. Khi NEXA đang phát input, `isOurs` có thể coi input giả lập không có thẻ là của NEXA. Không dùng chuột giả lập để chấm, không nới bộ lọc.
3. Khi phải nhường quyền, đạt khi ngừng ≤ 200 ms p95 và 0 thao tác sau khi Agent báo `OWNER_YIELD`.
4. Rê ở mọi khoảng cách, cuộn dọc/ngang và chuyển động do NEXA tạo không sinh `OWNER_YIELD`. Không tính các lượt này làm mẫu độ trễ nhường. Các đề và cách chấm web, Windows giữ nguyên.

#### A3. Tạm dừng, Tiếp tục, tự làm tiếp (chức năng 18, 23, 25)

Đọc trước: `ControlPriority.java`, `control-priority.ts`, `CoordinatorProjection.java`, `NativeGuidancePolicy.buildResumeUserMessage`, `LoopCoordinator.handoffToUser` và phần tạo run ở khoảng dòng 183 đến 226, `skydive-dock.ts`.

1. **Tạm dừng do Owner bấm.** Thêm mã lý do `OWNER_PAUSED`. Đường này dùng cùng cách dừng thao tác như Stop (ACK, nhả phím), nhưng run vào `WAITING_USER` thay vì kết thúc. Bản nháp, danh sách việc và hình vẽ còn nguyên.
2. **Nút trên Orb.** Khi đang làm: `Tạm dừng` và `Dừng`. Khi `state=PAUSED_OWNER` và `canResume=true`: `Tiếp tục` và `Dừng`. Dừng luôn ở cùng vị trí.
3. **Dấu màn hình.** Lấy mốc trong RAM ngay sau khi input NEXA đã xả hết lúc nhường quyền. Lưu `hwnd`, `pid`, thời điểm tạo tiến trình, phần tử đang focus, mã băm cây UIA của cửa sổ đích và lưới độ sáng 64×40 của `ObservationFrameGate`. Không lưu ảnh. Mốc đã bao gồm thay đổi do NEXA vừa thực hiện.
4. **So dấu khi Owner yên.** Sau 3 giây yên liên tục, lấy dấu thứ hai và một quan sát mới. `UNCHANGED` khi danh tính cửa sổ, focus và cây UIA trùng hẳn, số ô sáng đổi ≤ 2% (đề xuất). Khác thì `CHANGED`. Thiếu bằng chứng thì `UNKNOWN`. Trong khoảng đã nhường, bấm hoặc cuộn luôn được tính là `CHANGED`, kể cả khi màn hình giống hệt. Rê hoặc cuộn khi đang chạy không tự mở khoảng nhường.
5. **Làm tiếp.** `UNCHANGED` thì tiếp tục việc. `CHANGED` thì tự làm tiếp nhưng bỏ bước cũ, giữ thay đổi của Owner theo C1 và lập bước kế từ quan sát mới. `UNKNOWN` thì quan sát lại một lần, vẫn chưa rõ thì chờ bấm. Server tạo run mới với bản tóm việc ở A4 và một dòng "Owner cho làm tiếp". Các bước chờ cũ đã hủy, không phát lại. Chỉ bật tự làm tiếp sau khi C1 đạt. Khi không có câu mới, lệnh gốc của Owner vẫn là lệnh hiện tại, gồm URL, tên miền và các giới hạn. Có câu mới thì áp dụng A4 bước 7.
6. **Không đặt trần số lần tự làm tiếp.** Owner bấm Dừng thì tắt hẳn tự làm tiếp của việc đó.
7. Không tự làm tiếp, chờ bấm Tiếp tục khi: Owner đã gõ chữ ở bất kỳ đâu, Owner đang ở app khác, cửa sổ đích đã mất, có thẻ duyệt đang chờ, cửa sổ riêng tư hoặc UAC, Owner bấm Tạm dừng.
8. Bỏ hoặc nối `autoResumeAllowed` trong `stop-controller.ts`; không để biến không ai dùng.

Test server: mọi trường hợp của bước 4, 5 và 7, hai yêu cầu Tiếp tục đến cùng lúc chỉ tạo một run, Tiếp tục từ thiết bị hoặc chủ khác bị từ chối, kết nối Agent mất giữa chừng thì không tự làm tiếp. Thêm ca NEXA đã gõ dở 5 ký tự, Owner chỉ di chuột, hai dấu sau khi xả input trùng nhau thì phải trả `UNCHANGED`. Cùng hai dấu đó nhưng có bấm hoặc cuộn thì trả `CHANGED` và tự làm tiếp từ quan sát mới. Có gõ thì chờ bấm.
Đo Orb: theo thẻ 18.

#### A4. Đổi lệnh mà không quên việc (chức năng 9)

Đọc trước: `AiTurns.send`, `LoopCoordinator.java` dòng 90 đến 95, 183 đến 226, 573, 665, 798, 838, 1213, 2441 đến 2456; `ChatStore.nativeHistory`; `NativeConversationContext.java`; `ExistingWindowIntent.java`; `SteeringOverlapConcurrencyTest`.

1. Viết test tái hiện trước: việc "viết ba dòng vào Notepad", đổi lệnh "dòng cuối viết hoa" sau khi dòng đầu đã xong. Khẳng định gói tin gửi model ở run mới **có** yêu cầu gốc và bước đã xong. Ở `85bcf40` test này dự kiến đỏ. Nếu nó xanh thì ghi lại vì sao và bỏ bước 2 đến 4.
2. Tạo `TaskCarryover` ở server, dựng từ run cũ trong cùng giao dịch với việc hủy:
   - `goal`: lời gốc của Owner, nối theo thứ tự nếu đã đổi nhiều lần, tối đa 4 lời gần nhất;
   - `done`: các bước đã xác minh, mỗi bước chỉ ghi công cụ, loại thao tác, tên app, trạng thái; tối đa 12;
   - `unknown`: các bước chưa rõ kết quả, kèm câu "quan sát trước, chỉ thử lại việc thường theo B1";
   - `limits`: giới hạn cửa sổ đang có và chế độ thực thi.
3. Đưa bản này vào tin nhắn người dùng **mới nhất**, trong khối ghi rõ là dữ liệu tham khảo, trước câu mới của Owner. Dòng hướng dẫn: câu mới thắng khi mâu thuẫn; câu mới là việc khác hẳn thì bỏ mục tiêu cũ. Che dữ liệu bằng `ToolCatalog.redact`, bỏ hẳn lời có thông tin đăng nhập. Không ghi nội dung đã gõ. Trần 4 KB (đề xuất).
4. Dùng cùng bản này cho lượt làm tiếp ở A3 thay cho đoạn chữ hiện tại của `buildResumeUserMessage`.
5. Giới hạn "chỉ dùng cửa sổ này" lưu thành trường của run và **kế thừa** khi câu mới không nói rõ là được mở cửa sổ khác. Không chắc thì giữ giới hạn. Cửa sổ neo cũng kế thừa. Khi việc cần cửa sổ khác, Orb hỏi với hai nút `Cho mở cửa sổ khác` và `Giữ cửa sổ này`, thay vì kết thúc run. Chỉ Owner gỡ được giới hạn, model thì không. Hộp thoại và cửa sổ con do chính cửa sổ đó mở được tính là trong phạm vi. Các mẫu câu trong `ExistingWindowIntent.RELEASE` vẫn dùng được.
6. Liên kết run mới với run cũ bằng cột riêng, ví dụ `superseded_id`, qua migration tiếp theo sau V57. Không dùng lại `resumed_from_id`, vì hai chỗ (dòng 665 và 838) gắn cột đó với luật khác.
7. Địa chỉ và tên trang Owner đã ghi trong cùng một việc vẫn dùng được sau khi Owner sửa lệnh, trừ khi câu mới thay chúng hoặc chuyển sang việc khác hẳn. Lưu chúng thành trường riêng lấy từ lời Owner, không lấy từ bản tóm, nội dung trang hay lời model.
8. Orb: ngay khi nhận câu mới, hiện "Đã nhận, đang đổi việc" rồi mới tới trạng thái thường.

Test: đổi lệnh ở chín thời điểm mà `SteeringOverlapConcurrencyTest` đã có, thêm kiểm nội dung bản tóm; đổi lệnh ba lần liên tiếp; đổi sang việc khác hẳn; giới hạn cửa sổ được giữ.
Đo Orb: theo thẻ 9.

### Gói B. Làm đúng và tự sửa

#### B1. Xếp loại kết quả sau mỗi thao tác (chức năng 5, 10)

Ngày 30/12/2026, Owner duyệt đợt gộp A và E trên 1135 · CHỈ CÓ MÃ. Chỉ kết thúc theo MustStop, giữ bàn giao và chốt an toàn. Lỗi chưa gửi hoặc chỉ đọc trả lý do và cách khác trong phạm vi. Tác động chưa rõ chỉ cho quan sát, không tự phát lại. Bộ đếm bền qua khởi động lại, không đặt lại do đổi chữ hay đọc lại cùng kết quả. Tối đa 12 lần phục hồi, khóa cách sai sau ba lần, câu rỗng hỏi lại một lần, sai dạng khác tối đa hai lần. Đến trần chỉ báo phần xác minh được, không công cụ. Xem FIXES mục 143.

**Đợt gộp B, 30/12/2026 · CHỈ CÓ MÃ.** Sau một cú bấm liên kết công khai đã có DOCUMENT_PENDING, lần đọc trễ, rỗng, thiếu miền hoặc lỗi kỹ thuật chỉ xin đọc mới. Không nhận miền hay nội dung từ lần trễ. UIA bận trừ vào ba lần đọc 2, 4, 8 giây. Giữ nguyên quyền, kiểm trang, HWND, PID, thời điểm mở, epoch, giới hạn nhiệm vụ và chỉ một cú bấm.


- A (Owner duyệt 29/12/2026). Nếu thao tác ROUTINE đã gửi nhưng kết quả còn UNKNOWN, hoặc biên nhận xác nhận chưa gửi, sau một cây UIA mới chứng minh đúng cửa sổ ở trước thì được đề xuất bước khác. Cấm lặp lại tác dụng chưa rõ, không coi là đã xong. Bước mới phải qua đủ chốt đích, hệ quả, quyền và permit. Cửa sổ nền, khác ứng dụng, mất đích hay bị ngắt vẫn khóa. Điều này khác thử lại cùng việc theo N3.
- C (Owner duyệt 29/12/2026). Chỉ khi đọc UIA trả BROWSER_DOMAIN_UNVERIFIED mới cho đọc lại cùng cửa sổ tối đa ba lần, không tiết lộ trang và không cho thao tác trong lúc chờ. Ba lần đọc lại cách lúc nhận xong kết quả chưa rõ liền trước ít nhất 2, 4 và 8 giây, bao gồm thời gian xử lý đã qua. Giữ nguyên hạn tác vụ, kiểm Dừng và quyền trong lúc chờ. Không gửi lại Enter hay gọi model để đợi. Lần thứ tư chưa đọc được thì dừng. Không thử lại cảnh báo bảo mật hay sai miền. Chỉ một thao tác thực sự gửi đi mới tính lại từ đầu.

Đọc trước: phần xử lý kết quả `window_input_action` trong `LoopCoordinator`, `ToolCatalog` phần đầu ra, `NativeRuntimeContext`.

Agent và server cùng tính một mã `transition` từ quan sát trước và sau. Bảy mã và việc được phép làm tiếp:

| Mã | Nghĩa | Được làm tiếp |
| --- | --- | --- |
| `EXPECTED` | Có thay đổi khớp với điều thao tác nhắm tới | Bước kế |
| `NO_CHANGE` | Không có gì đổi sau khi đã chờ theo sự kiện | Quan sát lại, rồi thử lại việc thường theo bước 4 |
| `PAGE_CHANGED` | Tiêu đề hoặc host đổi | Quan sát mới, bỏ mọi ref cũ |
| `FOCUS_LOST` | Cửa sổ đích còn nhưng không ở trước | Đưa lại cửa sổ đã gắn, quan sát, không gõ mù |
| `DIALOG` | Có hộp thoại thuộc cửa sổ đích | Đọc hộp thoại; hệ trọng thì đi đường duyệt |
| `WINDOW_GONE` | Cửa sổ đích đóng hoặc đổi tiến trình | Tìm lại theo danh tính. Không thấy và Owner không giới hạn cửa sổ thì được tìm hoặc mở lại app rồi quan sát mới. Có giới hạn thì hỏi theo A4 bước 5 |
| `UNKNOWN` | Không đủ bằng chứng | Quan sát mới. Đổi bước theo A hoặc thử lại có bằng chứng theo bước 4. Việc hệ trọng không phát lại. Không Undo |

1. `transition` nằm trong kết quả công cụ và phần dữ kiện của lượt kế. Server là bên khóa: thao tác không hợp với bảng bị từ chối trước khi tới Agent.
2. Thời gian chờ thay đổi: theo sự kiện khi có D1. Trước D1 dùng cách chờ hiện có, không thêm khoảng ngủ cố định.
3. Điều kiện mục tiêu: ở lượt đầu, model khai điều kiện kiểm được của việc (ví dụ "ô kết quả hiện 6000"). Coordinator chỉ cho `goalVerified=true` khi có quan sát mới sau thao tác cuối khớp điều kiện. Không khai được thì kết quả là "đã làm, chưa xác minh được".
4. **Thử lại việc thường (N3).** Sau một quan sát mới cho thấy đích vẫn còn và trạng thái chưa đổi, được thử lại tối đa 2 lần, ưu tiên cách khác: phím thay cho bấm, ref khác, bấm theo ảnh. Mỗi lần thử có permit mới. Gõ chữ: đọc lại ô trước, chỉ gõ phần còn thiếu, không gõ chồng. Không đọc được ô thì không gõ lại. Nút bật tắt: chỉ bấm lại khi đọc được trạng thái chưa đổi. Server khóa số lần và loại thao tác, không tin lời model.
5. **Bị ngắt giữa chừng (S1).** Dừng, nhường chuột, đổi lệnh hoặc mất kết nối có thể tới khi lệnh mới chạy một phần. Agent nhả hết phím và nút chuột, rồi báo phần đã phát: số ký tự đã gõ, đã nhấn hay đã thả chuột. Chỉ ghi số lượng, không ghi nội dung. Ba trạng thái tách riêng: đã nhận lệnh, đã phát, đã xác minh kết quả. Bị ngắt thì không bao giờ là `EXPECTED`. Lần làm tiếp đọc lại màn hình trước và chỉ làm phần còn thiếu theo bước 4. Ở `fe679f0`, `WindowInputController` đã báo `PARTIAL` khi gõ dở; giữ cách đó, kiểm thêm đường Cua và kéo thả. Kéo thả bị ngắt thì quan sát vị trí hiện tại, không kéo lại từ đầu theo tọa độ cũ. Dừng thì không tự làm tiếp.

Test: 14 tình huống dựng sẵn, mỗi mã hai. Thêm: cú bấm không ăn rồi thử lại thành công; ô đã có đủ chữ thì không gõ lại; nút gửi chưa rõ kết quả thì 0 lần phát lại; lần thử thứ ba bị từ chối. S1: ngắt ở giữa lúc gõ và giữa lúc kéo, mỗi loại 5 lần; 0 phím hay nút chuột còn giữ, 0 ký tự bị gõ lặp, 0 thao tác hệ trọng phát lại. Đo Orb: bộ Windows riêng 23 ca, gồm 8 ca `heldout`.

#### B2. Thoát vòng lặp (chức năng 10)

1. Giữ cách nhận vòng lặp của `NativeNavigationCycle`. Lần đầu: nhắc như hiện nay.
2. Sau lời nhắc, nếu thao tác kế vẫn nằm trong chuỗi vừa lặp và quan sát không có gì mới: server trả `LOOP_BLOCKED` với `effectOccurred=false`, không gửi tới Agent.
3. `LOOP_BLOCKED` chỉ chặn đúng chuỗi đang lặp, các cách khác vẫn dùng được. Điều chỉnh B do Owner duyệt 29/12/2026. Khi ba cách khác nhau không tiến triển, khi bốn đề xuất bị LOOP_BLOCKED mà không tiến triển hoặc khi tới trần run thì trả phần đã xác minh và phần còn thiếu. Bộ đếm bốn lần chỉ đặt lại khi đã gửi thao tác nhập hoặc mở ứng dụng, hoặc khi đọc được trang hay phần tài liệu mới. Đọc xen kẽ, quay lại offset cũ và thay số đếm trong tiêu đề không đặt lại bộ đếm. Kết quả là chưa hoàn thành. Hai cách chỉ khác câu chữ của model thì tính là một.
4. Không chặn việc hợp lệ có lặp, ví dụ bấm "Trang sau" nhiều lần: mỗi lần có quan sát mới thì không phải vòng lặp. Ngược lại, đọc lại nhiều lần mà không làm gì cũng là lặp, và lối ra trước hết là thử lại theo B1 hoặc đổi cách.

Test: chuỗi thật của ca NASA (dựng lại bằng dữ liệu tổng hợp), chuỗi phân trang 8 lần, chuỗi cuộn dài. Đo: 0 run lặp cùng một chuỗi sau khi bị chặn, thời gian ca hỏng giảm.

#### B3. Tua video và các đích có số đo (chức năng 10)

Làm chung cho mọi điều khiển có giá trị: thanh trượt, ô số, vị trí phát, mức cuộn.

1. Trước khi chỉnh: đọc giá trị, giới hạn, đơn vị. Nguồn ưu tiên: UIA `RangeValue`, chữ thời gian đọc được qua UIA, cuối cùng là ảnh.
2. Chỉnh một lần, đọc lại, tính sai số. Lệch thì chỉnh theo hướng còn thiếu, tới 6 lần nếu sai số đang giảm. Hai lần liên tiếp không giảm thì đổi cách, vẫn không giảm thì báo. Mỗi lần dùng quan sát mới. Sửa `NativeAdjustment.MAX_ATTEMPTS` theo luật này. Ngưỡng đạt giữ nguyên.
3. Với video, xong khi: đúng tiêu đề và kênh Owner yêu cầu; không phải quảng cáo; vị trí lệch ≤ 2 giây theo Owner ngày 30/12/2026; trạng thái tạm dừng được xác nhận bằng hai lần đọc cách nhau ít nhất 2 giây mà vị trí không đổi.
4. Có quảng cáo thì chờ hoặc bấm nút bỏ qua khi nó xuất hiện. Không tính thời gian quảng cáo là vị trí video.
5. Không thêm tọa độ, selector hay công cụ riêng cho YouTube. Kết quả qua `BROWSER_CDP` báo riêng, không tính cho `DESKTOP_GUI`.

**Bổ sung 30/12/2026 · CHỈ CÓ MÃ.** Nếu thanh đang ẩn, dùng cơ chế rê hiện có và đọc lại. Bấm một lần qua `SDK_BACKGROUND` lên đúng ref thanh trượt đang hiện, với đích `adjust_to`. Agent kiểm lại điểm, cửa sổ và thang đo, không thay bằng kéo hay bấm bằng chuột Windows. Nếu có dấu hiệu quảng cáo, không tua. Chỉ dùng phím để chỉnh nốt vài giây. Đo lại giá trị trên máy và xác minh mục tiêu từ quan sát mới.

**C và D, đợt sửa gộp 30/12 · CHỈ CÓ MÃ.** Không cho tua bằng phím khi còn cách đích hơn 30 giây. Đo thanh hiện rõ ngay trước và sau phím, đo trục cuộn hoặc đồng hồ trên hai bản đọc đã xác minh. Không có đủ hai mẫu thì giữ UNKNOWN. Khi thấy NO_EFFECT chỉ chặn cùng phím trong cùng trạng thái. Ưu tiên bấm thanh, lấy focus rồi kiểm ảnh nếu được phép. Không tính cú bấm hay phím đã nhận là đạt mục tiêu.

Đo: chạy tiếp bộ web 16 ca từ `--submitted 4`, đạt ≥ 70%, 0 báo xong sai. Owner cho phép đo web trước khi hoàn tất A1 và A2 ngày 27/12/2026. Vẫn phải có xác nhận máy yên.

#### B4. Việc qua nhiều app (chức năng 8)

1. Coordinator giữ một **sổ dữ kiện** của run: giá trị ngắn, lấy từ cửa sổ nào, lúc nào, đã đọc lại chưa. Tối đa 20 dòng, mỗi dòng ≤ 500 ký tự (đề xuất). Không vào bộ nhớ lâu dài.
2. Trước khi gõ hoặc dán: kiểm cửa sổ đích, phần tử đích và dữ kiện nguồn. Sau đó đọc lại đích và so với sổ.
3. Chép ảnh: ưu tiên lệnh sao chép của app nguồn. Không có thì Agent cắt vùng cửa sổ đang được phép xem và đặt vào clipboard. Giữ clipboard cũ của Owner và trả lại sau khi dán xong nếu không ai đổi nó.
4. Đính kèm tệp: chỉ tệp Owner chỉ rõ và nằm trong thư mục đã cho phép (`list_allowed_roots`). Hộp chọn tệp được thao tác bằng công cụ chung.
5. Thư chỉ soạn tới bản nháp. Gửi đi đường duyệt F1.

Đo: tám việc ở thẻ 8, dùng tài khoản và dữ liệu thử do Owner chỉ định. Chưa có tài khoản thử thì dùng app soạn thảo và trang tĩnh trên máy, ghi rõ ca thư chưa đo.

#### B5. App lạ (chức năng 5)

1. Prompt thêm một đoạn chung, không nêu tên app: đọc cấu trúc; tìm lệnh qua menu, thanh công cụ, phím tắt hiện trên menu; mở trợ giúp của app; tra tài liệu công khai; thử thao tác hoàn tác được trước; nói rõ điều chưa chắc.
2. Điều vừa học chỉ sống trong run, nằm trong phần dữ kiện. Không tự ghi thành quy tắc cho app.
3. Cây UIA nghèo (vẽ trên canvas) thì chuyển sang ảnh cửa sổ. Tọa độ lấy từ ảnh mới nhất và phải kiểm lại ngay trước khi bấm.
4. Owner chọn 3 app chưa từng dùng khi sửa mã. Ca được viết trước và niêm phong; không sửa mã theo riêng ca đó.

### Gói C. Vẽ, hướng dẫn, hiển thị

#### C1. Sửa tay của Owner là ý muốn (chức năng 18)

Làm C1 trong gói A sau A3 và trước phần còn lại của A4. Chưa hoàn tất C1 thì chưa bật tự làm tiếp.

1. Trước mỗi thao tác ghi: cửa sổ, focus, giá trị ô đích, vùng chọn nếu UIA cho.
2. Khi Owner nhường lại quyền: đọc lại và tách phần Owner đổi khỏi phần NEXA đổi.
3. Owner sửa giá trị thì giá trị đó là mới đúng. Không hoàn tác, không ghi đè. Bước sau dựa trên giá trị mới.
4. Sửa tay làm đổi mục tiêu hoặc không rõ ý thì hỏi đúng một câu ngắn.
5. Mười tình huống phải đạt 10/10: sửa chữ vừa gõ; xóa chữ; chuyển sang ô khác; đổi trang; đóng hộp thoại; đổi cửa sổ; dời cửa sổ; chọn mục khác; hoàn tác bằng tay; làm luôn bước kế.

#### C2. Cảnh vẽ (chức năng 12)

Đọc trước: `ToolCatalog.java` dòng 83, `ScreenAnnotator.java`, `TauriOverlayBridgeBackend.java`, `overlay_window.rs`, `gateway.rs` phần `/_desktop/overlay/*`, `universal-overlay.ts`, `overlay-lifecycle.ts`.

1. **Một cảnh, nhiều lớp.** `/_desktop/overlay/state` nhận `layer` (`agent` hoặc `reply`), `revision` và danh sách hình. Gateway giữ từng lớp riêng rồi ghép. Hiện hai nơi cùng gửi nguyên cảnh nên có thể ghi đè nhau (suy luận); viết test tái hiện trước.
2. **Công cụ.** `screen_annotate` nhận `action`: `show`, `update`, `clear`, `clear_all`. Mỗi hình có `id` do server cấp, `style`: khung, vòng tròn, gạch chân, mũi tên, chữ, nét tự do (2 đến 64 điểm), số bước. Thêm `size` S, M, L và màu đỏ, xanh dương, trắng, đen vào bốn màu cũ. Tối đa 12 hình một lúc (đề xuất).
3. **Neo.** Đúng một trong ba: `ref` UIA; `window_fraction` (0 đến 1 theo vùng khách của cửa sổ); `image_point` theo ảnh gần nhất kèm mã ảnh. Ảnh cũ thì từ chối.
4. **Tọa độ.** Agent đổi mọi neo ra pixel vật lý của màn hình ảo. Bỏ `NEXA_OVERLAY_SCALE`, `NEXA_OVERLAY_ORIGIN_X`, `NEXA_OVERLAY_ORIGIN_Y`. Mỗi màn hình có cửa sổ phủ riêng, hoặc một cửa sổ trải đủ; chọn cách qua được đo DPI. Cửa sổ phủ theo màn hình của **mục tiêu**, không theo màn hình của Orb.
5. **Thời gian sống.** Mặc định 12 giây; "giữ đó" thì giữ tới khi xóa, đổi cửa sổ, Stop hoặc hết phiên. Mỗi hình có X hiện khi rê chuột; chỉ nút X nhận chuột, còn lại cho chuột đi qua.
6. **Model biết hình của mình.** Phần dữ kiện ghi "đang có N hình do NEXA vẽ" kèm mã, để không nhầm hình vẽ với giao diện app.
7. Hình chỉ để xem. Không dùng làm đích bấm.
8. **Ảnh chi tiết và nhiều màn hình (S4).** Chữ nhỏ hoặc biểu đồ khó đọc thì Agent cắt vùng cần xem ở độ phân giải gốc, trong đúng phạm vi đang được phép xem, thay vì gửi lại cả ảnh thu nhỏ. Mỗi hình vẽ ghi mã màn hình của nó. Màn hình đó đổi độ phân giải, đổi DPI hoặc bị rút thì tính lại vị trí từ neo; không tính được thì ẩn. Chưa làm chọn, dời, chép và dán nét vẽ.

Test: Rust cho ghép lớp và đổi tọa độ (âm, 100/125/150%, hai màn khác DPI), Java cho neo và hết hạn, web cho X và chuột đi qua. Đo Orb: theo thẻ 12. Kiểm cả khi cửa sổ thu nhỏ, bị che, chuyển màn hình.

#### C3. Chế độ chỉ hướng dẫn theo từng lệnh (chức năng 11)

1. Thêm trường `run_intent` vào phản hồi đầu của model: `GUIDE` hoặc `DO`. Thiếu trường thì coi là `DO` với đúng quyền hiện có.
2. Server nhận `GUIDE`: ghi vào run, bỏ khỏi `tools` mọi công cụ có tác động, chỉ giữ công cụ đọc và `screen_annotate`. Trong run đó không đổi lại thành `DO`. "Làm giúp tôi" là lệnh mới, tạo run mới.
3. Agent kiểm lần hai: run `GUIDE` gửi thao tác thì từ chối.
4. Hướng dẫn nhiều bước: mỗi lần một bước, số thứ tự, tên chỗ cần bấm. Sang bước khi D1 báo thay đổi đúng, hoặc Owner bấm "Bước tiếp".
5. Ba chế độ chung GUIDE, BACKGROUND, DRIVE đưa vào trang Tùy chỉnh (F2). Nút "Chạy nền không cướp focus" ghi rõ khi bật thì NEXA không bấm và gõ.

Đo Orb: theo thẻ 11.

#### C4. Nhãn hành động ngắn (chức năng 16)

1. Thêm `action_label` tùy chọn (≤ 32 ký tự, 2 đến 4 từ, đúng ngôn ngữ của Owner) vào các công cụ thao tác, mở app và mở web.
2. Coordinator lọc: cùng ngôn ngữ, một dòng, không chứa `text` đang gõ, không địa chỉ, không chuỗi giống mã hay số tài khoản. Không qua thì dùng câu chung.
3. Thêm trường vào projection và tăng phiên bản hợp đồng, hoặc dùng `summary` nếu nó chưa có nơi khác dùng. Kiểm bên đọc cũ trước.
4. Orb thu nhỏ khi làm việc: nhãn và nút Dừng. Con trỏ không mang chữ.
5. **Con trỏ hiện suốt lượt (N10).** Giữ mẫu mũi tên ở `4c364f3`. Phần còn thiếu ở `799addd`: gõ và phím tắt chưa có điểm để vẽ, và con trỏ tự mờ sau vài giây nên mất khi chờ model. Cần: hiện từ thao tác đầu tới khi lượt kết thúc, đứng ở vị trí cuối trong lúc chờ. Lúc gõ thì đứng cạnh ô đang gõ. Không có điểm đã quan sát thì giữ vị trí cũ, không đoán. Vòng đời theo lượt chạy, không theo từng permit; vẫn chỉ để hiển thị.
6. Ẩn ngay khi Dừng, Owner giành chuột, mất kết nối hoặc hết lượt. Chụp ảnh cho model thì ẩn, chụp xong hiện lại. Vẽ hỏng thì ghi log lý do, việc chính chạy tiếp. Không làm chậm thao tác quá 150 ms (đề xuất).
7. Đạt khi: 30 thao tác gồm bấm, gõ, cuộn, kéo trên cả hai màn và ba mức DPI, con trỏ đúng chỗ 30/30, không biến mất giữa các bước ngoài lúc chụp, ẩn trong 100 ms sau Dừng.
8. Đo thêm token do trường mới; tăng quá 3% mỗi việc thì rút gọn mô tả (đề xuất).

#### C5. Danh sách việc (chức năng 14)

1. Công cụ `task_checklist`: `set`, `add`, `update`, `remove`, `clear`. Mục có `id`, chữ ≤ 60 ký tự, `owner`: `NEXA` hoặc `USER`, trạng thái `TODO`, `DOING`, `DONE`, `DONE_UNVERIFIED`. Tối đa 10 mục (đề xuất).
2. Server từ chối `DONE` cho mục của NEXA khi không có biên nhận đã xác minh đi kèm.
3. Lưu theo cuộc trò chuyện, xóa khi Owner xóa hoặc sau 24 giờ (đề xuất).
4. Hiện bằng ghi chú ghim của lớp phủ, kéo được, không che cửa sổ đích.
5. Ý Owner nói ra được ghi theo lời Owner. Trước E4, ý được thêm sau mỗi câu, không phải theo từng chữ.
6. **Nhiều việc độc lập (S3).** Mỗi việc là một nhóm có tên ngắn, bước và trạng thái riêng: đang làm, đang chờ, xong. Mỗi lúc chỉ một việc được thao tác trên máy, không chạy song song. Lệnh sửa gắn vào đúng việc cũ qua `TaskCarryover`; không rõ việc nào thì hỏi một câu. Xong hoặc dừng một việc không đổi trạng thái việc khác. Việc đang chờ không tự chạy sau khi Owner bấm Dừng. Test: làm A, chuyển sang B, sửa A, rồi tiếp tục B; mỗi việc giữ đúng mục tiêu, giới hạn cửa sổ và bước đã xong.

#### C6. Kiểu chữ trả lời (chức năng 15)

1. Cài đặt `replyTextColor`, `replyBackground`, `replySize` trong `ui-preferences.json`, dùng bảng màu đặt tên của NEXA.
2. Công cụ `reply_style` chỉ đổi ba cài đặt này và có `reset`. Không cần duyệt vì chỉ ảnh hưởng giao diện NEXA.
3. Gateway chặn cặp màu dưới 4,5:1 và trả lý do để model báo Owner.
4. Sửa dòng "trả lời bằng giọng" sai trong kế hoạch 8 giai đoạn.

### Gói D. Theo dõi trên máy và nhanh hơn

#### D1. Bộ theo dõi màn hình cục bộ (chức năng 1, nền cho 6, 11, 13, 18, 21)

Đọc trước: `nexa-event-driven-desktop-agent.md` mục 4 và 5, `ContinuousWindowCapture.java`, `native-capture/src/lib.rs`, `ObservationFrameGate.java`, `ObservationEventBuffer.java`, `DxgiFrameSource.java`, `CuaDesktopBackend.windowVisionRead`.

1. Lớp `LocalScreenWatcher` trong Agent. Chỉ chạy khi có run đang làm, đang hướng dẫn, đang tạm dừng chờ so dấu, hoặc có hình đang bám. Chỉ xem cửa sổ đã gắn và hộp thoại của nó.
2. Nguồn sự kiện theo thứ tự: sự kiện cửa sổ và focus của Windows (`SetWinEventHook`), sự kiện UIA, rồi khung DXGI qua `ObservationFrameGate`.
3. Sự kiện gửi server là chữ ngắn: `seq`, thời điểm, loại (`FOREGROUND`, `FOCUS`, `TITLE`, `DIALOG_OPEN`, `DIALOG_CLOSE`, `CONTENT_CHANGED`, `STABLE`, `WINDOW_GONE`), mã cửa sổ, vùng đổi. Gộp trong 100 ms (đề xuất). Không gửi khung hình.
4. Coordinator dùng sự kiện để: biết lúc nào quan sát lại, bỏ quan sát đã cũ, xếp loại B1, so dấu A3, sang bước C3. **Sự kiện không tự gọi model.** Model chỉ được gọi khi run đang chờ và điều nó chờ đã xảy ra.
5. Đường Cua phải dùng được bộ này. Sửa hoặc bỏ hẳn tham số `observeMs` đang bị lờ đi; không để tham số giả.
6. Bộ đệm trong RAM, có trần và hạn. Riêng tư, UAC, khóa máy, Stop, mất quyền: dừng thu và xóa bộ đệm.
7. Đo CPU, RAM, pin 30 phút khi đứng yên và khi có video chạy.
8. **Đo phần bị bỏ lỡ (S5).** Trang thử trên máy cho hiện một thông báo trong 100, 300, 500 và 1.000 ms, 20 lần mỗi mức, ở app có UIA và ở vùng canvas. Ghi tỷ lệ bắt được, độ trễ và CPU. Kết quả là số thật để ghi vào bảng mục 2, không đặt ngưỡng trước khi đo. Vùng canvas không có sự kiện UIA thì dựa vào so khung hình, vẫn không gửi ảnh định kỳ cho model.

Đo Orb: theo thẻ 1.

#### D2. Rút thời gian (chức năng 6)

1. Đo trước: tách quan sát, model, kiểm quyền, gửi, xác minh cho 10 ca, bằng `LoopLatencyMetrics` đang có. Ghi bảng trung vị và p95.
2. Sửa theo chặng tốn nhất, mỗi lần một thay đổi, đo lại đúng 10 ca đó. Thứ tự thử: thay chờ cố định bằng sự kiện D1; dùng lại quan sát khi D1 báo chưa đổi; cắt cây UIA về vùng liên quan; bật `NEXA_AGENT_LOOP_STREAMING_ENABLED` trong bản thử.
3. **G4 bật trong bản thử 1135, tắt ở production (N7).** Chuỗi tối đa 4 việc thường trong cùng cửa sổ, thêm gõ chữ và phím điều hướng. Trước mỗi bước Agent kiểm cửa sổ, đích, quyền và Dừng; khác dự kiến thì ngừng chuỗi và hỏi lại model. Đo bật và tắt trên cùng bộ ca, gồm độ trễ Dừng. Tỷ lệ đạt giảm hoặc Dừng chậm hơn thì tắt và báo Owner. Bật ở production vẫn cần Owner duyệt riêng.
4. Không giảm bước xác minh, không tăng nhiệt độ, không bật suy nghĩ của model.

#### D3. Phiên lệnh nhỏ (chức năng 7)

1. Đo đường hiện tại: 20 lệnh một chữ trên một cửa sổ, thời gian tới thao tác. Gửi số cho Owner cùng câu Q5. **Dừng ở đây nếu Q5 chưa được duyệt.**
2. Khi được duyệt: model trả `quick_map` cho đúng cửa sổ đang gắn, 2 đến 12 dòng, mỗi dòng gồm lời nói và một thao tác chung mức `ROUTINE`. Server kiểm từng dòng như một thao tác thường. Owner thấy bảng và bấm "Bắt đầu".
3. Khi chạy: chuẩn hóa dấu cách và chữ hoa, so khớp **nguyên câu**. Khớp thì Agent phát đúng một thao tác, vẫn qua permit, kiểm cửa sổ, Stop và nhường chuột.
4. Phiên hết khi: Owner nói dừng, đổi cửa sổ, tiêu đề đổi, 60 giây không có lệnh (đề xuất), hoặc có hộp thoại.
5. "Nhanh hơn" chỉ giảm khoảng nghỉ giữa hai thao tác, không bỏ kiểm cửa sổ.
6. Không lưu bảng, không có bảng mẫu trong mã hay prompt.

#### D4. Bám vật thể và điểm số (chức năng 13)

1. Neo UIA: khi D1 báo cửa sổ dời hoặc nội dung đổi, tìm lại phần tử theo danh tính rồi dời hình. Không tìm thấy thì ẩn.
2. Neo ảnh: lấy mẫu quanh vùng model đã khoanh, so mẫu trên khung cục bộ, tối thiểu 10 lần mỗi giây (đề xuất). Có điểm tin cậy; dưới ngưỡng quá 1 giây thì ẩn và báo mất dấu.
3. Thay luật "lệch quá 2 px thì tắt" bằng "bám được thì dời, không bám được thì tắt".
4. Điểm số: một ghi chú có số nguyên và nguồn của lần cộng gần nhất. Cộng khi đọc được bằng UIA hoặc Owner nói. Không cộng theo suy đoán từ ảnh mờ.
5. Hiện thẳng giới hạn: hỏi NEXA theo dõi cử chỉ hay người thì trả lời là chưa làm được trực tiếp, đề nghị chụp từng ảnh theo lệnh.

#### D5. Thời gian (chức năng 21)

1. Phần dữ kiện của lượt có giờ hiện tại theo múi giờ của Owner, giây đã trôi từ lúc nhận lệnh, giây từ thao tác cuối. Không đặt vào phần đầu cố định của prompt.
2. Công cụ `wait_for`: `seconds` (1 đến 600) hoặc `change` của cửa sổ đã gắn, luôn có hạn. Agent giữ đồng hồ. Run ở trạng thái chờ, không giữ kết nối model.
3. Stop, nhường chuột, đổi lệnh hủy được việc chờ. Hết hạn thì trả `TIMEOUT` và quan sát lại.
4. Không dùng `wait_for` để nhắc việc theo lịch.

#### D6. Công tắc xem toàn màn hình (N12, chức năng 1)

Đọc trước: `WindowsVisionCapture` (`fullDesktopGrant`, `grantFullDesktopScope`), `CuaDesktopBackend.windowVisionRead`, `tray-popover.ts`. Ở `799addd` chưa thấy nơi nào trong mã chạy thật gọi hàm bật. Kiểm đường Cua có dùng được phần này không trước khi nối.

1. **Công tắc.** Thêm "Cho xem toàn màn hình" vào cửa sổ cài nhanh, mặc định tắt, dòng nhỏ: "Khi bật, ảnh màn hình có thể được gửi tới DeepSeek". Chỉ Owner bật bằng tay trên giao diện. Model, nội dung trang và lệnh chat không bật được. Tắt có hiệu lực ngay, kể cả khi đang làm. Lưu qua khởi động lại. Đang bật thì Orb có dấu nhỏ. Vẫn cần Cloud Consent.
2. **Khi chụp.** Chỉ khi đang có việc và cần nhìn ngoài cửa sổ đang làm. Không chụp định kỳ, không chụp lúc rảnh. Ưu tiên ảnh cửa sổ. Mỗi lần một màn hình, ghi rõ màn nào. Lệnh "chỉ dùng cửa sổ này" thì không chụp toàn màn hình.
3. **Che trên máy trước khi gửi.** Tô đen cửa sổ có ô mật khẩu, cửa sổ tự chặn chụp, trình quản lý mật khẩu, thông báo Windows và app trong danh sách "Luôn che" của Owner. Danh sách này là cài đặt riêng tư, không phải nhánh thao tác theo app. Khóa máy và UAC thì không chụp. Cửa sổ đổi chỗ hoặc hiện ra trong lúc chụp thì bỏ ảnh, chụp lại. Không chắc vùng cần che thì không gửi.
4. **Không lưu.** Ảnh chỉ ở RAM theo hạn hiện có, không ghi ra đĩa, log hay DB.
5. **Nhìn thấy không phải quyền bấm.** Muốn thao tác ở cửa sổ khác thì vẫn gắn và quan sát đúng cửa sổ đó.

Test: mặc định tắt thì 0 ảnh toàn màn hình; tắt giữa chừng; model xin bật bị từ chối; che đúng từng loại ở bước 3; hai màn khác DPI; UAC và khóa máy; quét đĩa, log, DB sau 10 lần chụp. Dùng cửa sổ giả. Đo thêm token và thời gian mỗi ảnh.

### Gói E. Giọng nói

#### E1. Đo và sửa chuỗi hiện có (chức năng 2, 3)

1. Cần Owner nói thật và "máy yên". 30 câu ở ba điều kiện: yên, bình thường, ồn. Bản ghi thử chỉ nằm ở thư mục cục bộ, xóa sau khi chấm, và chỉ ghi khi Owner đồng ý trong đợt đó.
2. Đo: gọi trúng tên, gọi nhầm mỗi giờ, sai chữ, từ lúc gọi tên tới Orb phản hồi, từ hết câu tới thao tác đầu.
3. Ngưỡng đã có: Orb phản hồi ≤ 300 ms p95; tới thao tác đầu ≤ 3 giây p95; bỏ sót ≤ 5%; gọi nhầm ≤ 1 lần mỗi giờ.
4. Thử im lặng 0,6 giây và 1,3 giây trên cùng câu, chọn theo số câu bị cắt sớm.
5. Nút mic trên Orb: bật tắt mic thật, có hình tắt mic rõ, tách khỏi Stop. Thêm bấm để nói một câu, dùng `VoiceSessionService.start()` đang có. Nút thu ô gõ là nút khác.

#### E2. Nghe khi đang làm việc (chức năng 3, 9, 17)

1. `VoiceBridge.interactionBusy`: việc đang chạy **không** còn chặn nghe tên gọi. Vẫn chặn khi NEXA đang phát tiếng, để không tự nghe mình, trừ khi đo được là lọc tiếng vọng đủ tốt.
2. Nghe được tên gọi khi đang làm: Agent ngừng phát thao tác mới ngay, Orb hiện "Đang nghe". Nếu là gọi nhầm hoặc không có câu trong 5 giây thì làm tiếp theo luật so dấu A3.
3. Câu nghe được là lệnh dừng thì đi thẳng hàm Stop. Nhận lệnh dừng bằng danh sách từ dừng ngắn, tiếng Việt và tiếng Anh, so nguyên câu sau tên gọi. Danh sách này chỉ làm việc dừng dễ hơn, không cấp thêm quyền, nên không trái luật cấm regex lệnh.
4. Câu khác đi đường A4.
5. Kiểm xem mô hình Sherpa đang dùng có nhận thêm cụm "NEXA dừng" không (CHƯA BIẾT). Có thì thêm cụm đó để dừng không cần Groq. Không thì ghi lại và giữ cách ở mục 3.
6. **Dừng việc, không tắt nghe (S2).** Dừng chỉ kết thúc việc đang chạy. Orb vẫn mở và vẫn nghe tên gọi nếu trước đó mic đang bật. Chỉ tắt nghe khi Owner tắt mic, thoát NEXA hoặc yêu cầu kết thúc phiên. Test: dừng rồi giao việc mới bằng giọng, 10/10 không phải bật lại mic.

Đo Orb: dừng bằng giọng 20 lần; ghi riêng thời gian từ lúc nói xong tên gọi tới lúc ngừng phát thao tác, đích ≤ 500 ms p95 (đề xuất).

#### E3. Bỏ qua chuyện bên lề (chức năng 4)

1. Dựng 30 đoạn hai người nói và tiếng nền, 20 lệnh thật xen giữa, do Owner thu hoặc cho phép.
2. Thêm kết quả `NOT_A_COMMAND` cho lượt giọng: Orb trở về nghe, không ghi chú, không hỏi lại, không tính là lỗi.
3. Khi không chắc và câu có hệ quả thì hỏi lại một câu ngắn, không làm.
4. Mở rộng 18 ca phủ định bằng bản nói của chính các câu đó.

#### E4. Chữ tạm khi đang nói (chức năng 2)

1. Bậc một, làm ngay: khi nghe tên gọi, Agent chuẩn bị quan sát cửa sổ đang mở. Bỏ nếu quá 5 giây hoặc màn hình đổi.
2. Bậc hai: đo hai đường trên cùng bản thu của E1. Một là nhận dạng chữ dần chạy trên máy (kiểm có mô hình tiếng Việt, giấy phép, CPU). Hai là một dịch vụ có chữ tạm. Báo Owner: sai chữ, độ trễ, chi phí theo giá tại ngày đo, dữ liệu đi đâu. **Không tự chọn, không tự đăng ký.**
3. Khi Owner chọn: chữ tạm chỉ được mở việc đọc và chuẩn bị. Thao tác chỉ phát sau khi câu kết thúc. Chữ cuối khác chữ tạm thì bỏ phần chuẩn bị.

### Gói F. Hoàn thiện

#### F1. Xem lại việc hệ trọng (chức năng 19)

1. Thẻ duyệt hiện: việc gì, ở đâu, người nhận hoặc tệp, nội dung hoặc số lượng, có hoàn tác được không. Lấy từ quan sát mới, không từ lời model.
2. Trước khi bấm nút cuối: đọc lại. Khác với thẻ thì hủy lượt duyệt và hỏi lại.
3. Duyệt hết hạn, dùng một lần, đúng run, đúng cửa sổ. Đổi lệnh hoặc nhường chuột làm lượt duyệt mất hiệu lực.
4. Giữ câu trả lời an toàn là "chưa làm" khi mất kết nối.

#### F2. Trang Tùy chỉnh, phím tắt, focus (chức năng 20, 22, 23)

1. Một trang tám mục: Phím tắt; Giọng nói; Thao tác; Chỉ dẫn riêng; Bộ nhớ; Quyền và riêng tư; Mức dùng; Trợ giúp và phản hồi. Mở từ một dòng trong cửa sổ cài nhanh và từ menu khay. Dùng lại dịch vụ web có sẵn, không mở lại khung Cài đặt cũ.
2. Phím mở và phím gõ đổi được. Kiểm trùng khi đăng ký; trùng thì giữ phím cũ. Sửa mọi chữ "Alt+Space" thành phím thật đang đặt.
3. Ba chế độ focus ở thẻ 23. Chỉ mở gõ nền cho loại ô `tests/background-input/` đo là an toàn và đọc lại được.
4. Rà mã giao diện không còn đường vào: ghi danh sách, đề nghị Owner cho xóa. Không tự xóa.

#### F3. Tốc độ (chức năng 20, 26)

1. Ba mức: Thong thả, Cân bằng (mặc định), Nhanh. Tác động: thời gian con trỏ bay, nghỉ giữa hai thao tác, nhịp gõ. Không đổi số lần xác minh.
2. Nối cài đặt từ `ui-preferences.json` tới Agent, có test từ đầu tới cuối. Hai giá trị cũ `standard` và `fastest` được chuyển sang ba mức mới. Nếu một mức không tạo khác biệt đo được thì bỏ mức đó.
3. Tốc độ model chỉ xuất hiện khi Q6 được duyệt.

#### F4. Chỉ dẫn riêng và bộ nhớ (chức năng 20, 24)

1. Một ô chữ ≤ 1500 ký tự (đề xuất), lưu theo chủ ở server. Đưa vào phần ngữ cảnh ổn định riêng, đổi thì tính là ngữ cảnh mới để giữ cache.
2. Chỉ dẫn riêng thấp hơn luật an toàn, quyền và câu hiện tại của Owner. Có câu dặn rõ và có test chống vượt quyền.
3. Từ chối lưu mật khẩu, mã, số thẻ.
4. Mục Bộ nhớ dùng nguyên `/api/v1/memories`: xem, sửa, xóa, xóa hết, tắt. Ghi rõ Chỉ dẫn riêng do Owner viết, còn Bộ nhớ do NEXA ghi.

#### F5. Mức dùng (chức năng 25)

1. Lấy từ `AiUsage`. Hiện số lượt model, token tuần này. Không hiện tiền nếu không có nguồn giá đúng ngày.
2. Owner đặt hạn mức tuần, mặc định chưa đặt. Khi tổng dùng trong tuần chạm 25% và 75% hạn mức tuần, hiện thông báo trong 20 giây. Khi một việc riêng lẻ đã dùng 50% hạn mức tuần thì tạm dừng việc đó. Chưa đặt hạn mức thì không báo và không tạm dừng theo mức dùng.
3. Dừng mềm dùng `OWNER_PAUSED` của A3 với lý do `USAGE_PAUSE`; mic nền tạm tắt; Tiếp tục giữ bản nháp và bản tóm việc.

#### F6. Lần đầu dùng, riêng tư, phản hồi (chức năng 27, 28, 29)

1. Kiểm đường đi của ảnh và âm thanh bằng quét tệp, nhật ký, DB. Ghi kết quả vào tài liệu trước khi viết câu trên màn hình.
2. Bốn màn giới thiệu và cảnh chạy thử giả. Xin mic riêng, bỏ qua được. Có chỗ xem lại.
3. Nút Báo sai trên ghi chú kết quả, dùng `/api/v1/ai/issues`, che dữ liệu, chỉ lưu trên máy.

### Gói G. Nghiệm thu

1. Tạo `tests/skydive-parity/cases.json`, mỗi chức năng 1 đến 29 ít nhất một ca, có bước, bằng chứng cần thu và cách chấm. Ca cần mắt người ghi `judge: OWNER`.
2. Chạy ba lượt bộ Windows riêng 23 ca, gồm 8 ca `heldout`, cùng bộ web 16 ca và bộ Stop. Báo từng bộ riêng, không quy kết quả cho bộ Windows cũ.
3. Ngưỡng phát hành đã chốt: ≥ 70% trên 8 ca `heldout`, một tuần dùng thật, bản đóng gói niêm phong. Cài lên máy chỉ khi Owner duyệt đúng lần đó.
4. Chạy đo hằng đêm không cần người là việc còn mở của giai đoạn 0. Chỉ làm với các ca không dùng chuột thật, sau khi Owner cho phép giờ chạy.
5. Cập nhật bảng mục 2. Chức năng không giống hệt được phải ghi rõ khác ở đâu, không ghi "đạt như Skydive".
6. **So trực tiếp hai sản phẩm (S6).** Cùng bộ ca, cùng dữ liệu thử, cùng máy và quyền gần nhất có thể. Mỗi ca chạy ít nhất 3 lần mỗi bên. Owner chạy phía Skydive, Codex không điều khiển Skydive. Ghi phiên bản, model, ngày, số đạt, số sai đích, số báo xong sai, số lần Owner phải can thiệp, thời gian trung vị và p95. Mốc 70% của ca `heldout` chỉ là ngưỡng phát hành, không phải bằng chứng ngang Skydive. Chưa chạy đủ hai bên thì ghi CHƯA SO.
7. **Sáu ca công việc (S6).** Ghi riêng, chưa tính vào ngưỡng phát hành: tổng hợp hai nguồn có link, ngày và chỗ mâu thuẫn; so hai tài liệu dài, sửa đúng một đoạn và kiểm đã lưu; tái hiện một lỗi giao diện rồi báo mong đợi, thực tế và bằng chứng; đọc biểu đồ kèm đơn vị và nói rõ chỗ mờ; soạn nháp giữ giọng, kiểm người nhận, không gửi; sửa mã trong trình soạn thảo ở repo mẫu, việc chạy lệnh và test do Owner làm vì NEXA không chạy lệnh tùy ý.

### Gói N. Đồng bộ và nới luật ngày 28/12/2026

Thứ tự ở mục 0.6. N2 đến N5 và N7 đến N12 viết ở thẻ tương ứng. Hai việc chỉ có ở đây:

#### N1. Câu dặn model khớp với luật

Đọc trước: `NativePrompt.java`, `NativeToolSchema.java`, `ToolCatalog.java`, `NativeProviderTest`.

1. Ở `native-v1.71` còn các câu theo luật cũ: "Stop on a domain change", "Only on the FIRST model turn", "Unknown effects must not be repeated", "UNKNOWN never permits replay", "Never reuse a previous address as authority", đoạn "When browserHostPinned=true", "Never undo the Owner's change or resume automatically", "one dependent action at a time", "at most three adjustments", "Never combine the focus click and typing". Sửa từng câu cho khớp. Không thêm câu mới đè lên câu cũ. Giữ phần không hoàn tác thay đổi của Owner.
2. Câu cấm "purchases, publishing, private messages or permission changes" trái với luật duyệt. Sửa thành: khi Owner yêu cầu rõ thì chuẩn bị đủ rồi đưa thẻ duyệt F1 ở bước cuối; Owner không yêu cầu thì không làm. Vẫn cấm nhập mật khẩu, OTP, số thẻ, chạy lệnh tùy ý và tắt bảo mật.
3. Rà cả chuỗi trả lỗi của Server và Agent. Tăng phiên bản. Prompt không dài hơn `native-v1.71`.
4. Test: mỗi luật chỉ có một cách nói trong prompt, schema và mã khóa; prompt không còn các câu ở bước 1.

#### N6. Bấm vào ô rồi gõ trong một thao tác

1. Agent bấm ô, tự kiểm đúng phần tử đó đang có focus trong đúng cửa sổ, rồi mới gõ. Focus sai hoặc không đọc được thì gõ 0 ký tự và trả lý do.
2. Kiểm Dừng và nhường chuột giữa hai bước. Ô mật khẩu vẫn cấm. Trong phạm vi "Không rời trang X" vẫn cần `inDocument=true` trước Enter.
3. Test: focus nhảy sang ô khác, cửa sổ khác giành focus, Dừng giữa hai bước. Đo số lượt model giảm được.
4. Ô ROUTINE trong DRIVE, Owner duyệt ngày 29/12/2026. Sau khi gõ, so đúng văn bản trước Enter. Chỉ coi NFC/NFD và CR/LF thừa cuối giá trị đọc được là tương đương. Nếu ô trống hoặc mới có phần đầu, chờ khoảng 500 ms rồi đọc thêm đúng một lần, không gõ trong lúc chờ. Phải còn đúng ô, cửa sổ, focus, quyền và không có Dừng hay tiếp quản. Nếu còn lệch hoặc mất focus, báo loại lệch và Enter chưa gửi. Model phải quan sát mới, được chọn sửa tối đa một lần trên chính ô đã xác minh bằng permit mới. Không gửi Enter riêng để lách kiểm tra. Log chỉ ghi loại lệch và độ dài. Giữ nguyên Approval, thao tác gửi, đăng, xóa và thanh toán không được tự thử lại.

### Ngân sách yêu cầu DeepSeek

Owner nâng trần tổng lên **8.000** ngày 27/12/2026. Đọc lại sổ khi bắt đầu và kết thúc mỗi đợt. Kiểm cả trần tổng lẫn trần gói, tính từng request kể cả lượt viết lại. Một lượt 16 ca trước đây tốn khoảng 85 request.

| Gói | Trần request |
| --- | --- |
| A | 100 (đo Stop dùng model giả) |
| B | 1200 |
| C | 300 |
| D | 450 |
| E | 200 |
| F | 100 |
| G | 1000 |

Gói nào chạm trần thì dừng đo, báo Owner số đã dùng và phần còn thiếu. Không tự nâng trần.

---
## 5. Điều hiu cần quyết

Codex không tự chọn các câu này. Cột "Chờ thì làm gì" cho biết phần nào vẫn chạy được.

| Mã | Câu hỏi | Lựa chọn | Đề xuất của plan | Chờ thì làm gì |
| --- | --- | --- | --- | --- |
| **Q1** | Đổi miền và quyền đi theo liên kết công khai | **Đã chốt lại ngày 28/12/2026.** Áp dụng mục 5.1 bên dưới. | Quyết định này thay cách 2 ở `b8c1b72`, chưa đạt trên Orb thật. | Kiểm SmartScreen trước khi bật, tách kết quả mới. |
| **Q2** | Phím Dừng riêng | **Đã chốt ngày 27/12/2026.** Giữ nút Orb và Esc hai lần dưới 600 ms. | Phím riêng **hoãn**, không tính là đạt. | Đo hai đường hiện có. Giữ `Ctrl+Space` để ẩn hoặc hiện Orb. |
| **Q3** | Nhận giọng có chữ tạm khi đang nói | 1. Giữ Groq, nghe hết câu. 2. Chạy trên máy nếu có mô hình tiếng Việt đủ tốt. 3. Dịch vụ mới có phí | Quyết sau khi E4 có số đo. Thử cách 2 trước | Làm E1, E2, E3 và bậc một của E4 |
| **Q4** | Việc hệ trọng | 1. Giữ nút duyệt. 2. Thêm duyệt bằng giọng, phải đọc lại đúng cụm xác nhận. 3. Dừng vài giây rồi tự làm như Skydive | Cách 1. Cách 2 chỉ xem xét khi cần dùng hoàn toàn rảnh tay. Không khuyên cách 3 | Làm F1 với nút duyệt |
| **Q5** | Phiên lệnh nhỏ chạy ngay trên máy, không gọi model từng lệnh | 1. Không làm. 2. Cho phép với giới hạn ở D3 | Cách 2, sau khi D3 bước 1 có số đo. Đây là ngoại lệ mới trong `AGENTS.md` | Chỉ làm bước đo |
| **Q6** | Bật chuỗi ngắn G4 hoặc thêm chế độ model nhanh | **Đã chốt một phần ngày 28/12/2026.** G4 bật ở bản thử 1135, tắt ở production. | Theo D2 bước 3. Chế độ model nhanh chưa quyết. | Đo bật và tắt, báo số. |
| **Q7** | Thêm model nhận video và âm thanh | 1. Chỉ DeepSeek. 2. Thêm model thứ hai cho phần nhìn và nghe, DeepSeek vẫn quyết định thao tác. 3. Đổi hẳn model | Giữ cách 1 tới hết gói D và E, rồi quyết khi biết còn thiếu gì. Plan chưa tra giá model nào | Làm mọi gói với DeepSeek |
| **Q8** | Xem toàn màn hình | **Đã chốt ngày 28/12/2026.** Có công tắc cho Owner, mặc định tắt. | Theo D6. | Không cần chờ. |

Q1, Q2 và Q8 đã chốt, Q6 chốt phần G4 ở bản thử. Q3, Q4, Q5, Q7 và chế độ model nhanh chờ Owner. Chỉ làm phần trong cột “Chờ thì làm gì”.

### 5.1 Luật liên kết công khai do Owner duyệt ngày 28/12/2026

Quyết định này thay Q1 ngày 27/12, kể cả cách xử lý đã đề xuất sau ca Raspberry Pi. Không thay điều kiện về cửa sổ, thiết bị, quyền công cụ, Cloud Consent, Approval theo hệ quả, permit một lần, Dừng và nhường chuột.

1. Cho phép đọc web công khai qua HTTP hoặc HTTPS, kể cả trang nhà nước. Bấm liên kết, gửi truy vấn và chuyển hướng có thể đổi miền. Sau khi điều hướng, đọc lại cửa sổ và kiểm host cuối cùng từ đầu. Chỉ dùng host đã kiểm làm mốc tiếp theo. Đổi host hợp lệ không gây `BROWSER_DOMAIN_CHANGED`. HTTP chỉ được đọc, không nhập thông tin.
2. Ngoài nguồn từ Owner, `browser_open_in` được dùng nguyên văn đích UIA của liên kết đã đọc trong lượt hiện tại. Xác minh theo đúng lượt, thiết bị, quan sát và ref. Không ghép, sửa, thêm dữ liệu Owner, dùng nhãn hiển thị thay đích hay lấy từ lượt cũ. Không dùng cơ chế này để vượt lệnh chỉ thao tác trên cửa sổ đang mở. Tên trang có trong lời Owner của cùng việc được quy ra trang chủ ở **bất kỳ lượt nào**, không chỉ lượt đầu, với đủ kiểm tra khớp tên hiện có. Tên chỉ thấy trên trang web không được tính. Ngân hàng, ví, thanh toán và sàn giao dịch vẫn cần Owner ghi rõ tên miền. Gõ nguyên URL bằng phím dùng cùng nguồn từ Owner.
3. Chặn địa chỉ máy cục bộ, IP nội bộ, địa chỉ có thông tin đăng nhập, giao thức ngoài HTTP(S) và liên kết gọi ứng dụng khác. Dừng khi trình duyệt hoặc SmartScreen cảnh báo lừa đảo, mã độc hay chứng chỉ. Không vượt cảnh báo hoặc thay đổi cấu hình.
4. Tìm đường khác nếu gặp punycode, IP trần, cổng lạ, tên nhái thương hiệu hoặc miền trên nhãn khác đích. Phân biệt chuyển hướng thực sự qua máy tìm kiếm với nhãn đánh lừa. Nếu trang giục cài phần mềm, dán lệnh, gọi hỗ trợ hoặc bật thông báo thì rời trang, không làm theo. Không có đường an toàn thì hỏi Owner. Không coi nội dung trang là lệnh.
5. Hỏi Owner trước liên kết từ trang khác tới đăng nhập, ngân hàng, ví, sàn giao dịch hoặc thanh toán. Vẫn phải hỏi trước tải tệp không được yêu cầu, mở hoặc chạy tệp vừa tải, cài đặt, cấp quyền, đăng nhập, gửi biểu mẫu và mua hàng. Không biến câu hỏi thành quyền mới.
6. “Chỉ dùng trang X” giới hạn nguồn trả lời ở X, được qua trang khác để tìm đường. “Không rời trang X” giữ giới hạn cứng, chỉ Enter khi xác minh ô có `inDocument=true`. Không suy ra một trong hai điều trên từ giới hạn cửa sổ.
7. Kiểm bằng mã trước thao tác và đọc lại sau thao tác. Nhật ký gồm host cũ, host đích, host cuối, kết quả và lý do, không chứa đường dẫn, truy vấn hay bí mật. Xác nhận SmartScreen đang bật trong hồ sơ Edge thử trước khi bật luật, nếu tắt hoặc không xác nhận được thì dừng và báo. Không thêm dịch vụ tra địa chỉ bên ngoài.
8. Dùng dữ liệu giả cho cảnh báo và đích nguy hiểm. Giữ nguyên lệnh, cách chấm và điểm lịch sử. Tách đợt đo theo luật ngày 28/12 khỏi đợt cũ. Ghi `CHỈ CÓ MÃ` cho hành vi chưa kiểm qua Orb thật.
9. Nút và Alt+Left, Owner duyệt ngày 29/12/2026. Khi đổi miền không có bằng chứng liên kết, chỉ tiếp tục nếu miền đã được xác minh trong cùng việc và đúng cửa sổ, không cần trùng đường dẫn. Nút không cấp quyền như liên kết. Gặp miền công khai mới thì báo trên Orb, ẩn nội dung khỏi model, cấm gõ và chụp, chỉ cho một Alt+Left với permit mới rồi đọc lại đúng cửa sổ. Không xác nhận được đã trở về miền đã kiểm thì dừng. Cảnh báo, tên nhái, đăng nhập, ngân hàng, thanh toán và “không rời trang X” vẫn theo luật chặt hơn. Ghi loại thao tác, vị trí nút trong trang hoặc trình duyệt, miền cũ và miền mới. Thiếu bằng chứng về vị trí thì ghi UNKNOWN, không ghi nhãn hoặc nội dung trang.

---

## 6. Phần không thể giống hệt khi còn dùng DeepSeek

| Skydive | Cách gần nhất ở plan này | Còn thiếu gì | Thêm model video và âm thanh thì được gì |
| --- | --- | --- | --- |
| 1. Xem video màn hình trực tiếp | Agent theo dõi trên máy, gửi sự kiện và ảnh khi cần | Không hiểu chuyển động liên tục | Mô tả cảnh đang chạy, nhận thay đổi không có trong UIA |
| 2. Nghe âm thanh trực tiếp | Chữ tạm để chuẩn bị, hết câu mới làm | Không nghe giọng điệu, có chờ cuối câu | Hiểu lời đang nói, ngắt lời tự nhiên |
| 6. Phản ứng 173 đến 281 ms | Phần không cần suy nghĩ chạy trên máy | Phản ứng cần suy nghĩ vẫn tính bằng giây | Nhanh hơn, mức bao nhiêu phải đo |
| 13. Bám người, cử chỉ, vật bất kỳ | Bám phần tử UIA và vùng ảnh đã khoanh | Không tự nhận vật mới hay cử chỉ | Nhận vật và cử chỉ theo thời gian thực |

Thêm model không tự làm NEXA giống Skydive: thao tác vẫn phải qua quyền, permit, Stop và xác minh. Muốn thử thì đi theo Q7: chỉ thử trong bản tách riêng, dữ liệu thử, có đồng ý cloud riêng cho hình và cho tiếng, có trần chi phí, và so với cùng bộ ca trước khi quyết.

---

## 7. Mẫu báo cáo sau mỗi việc

Viết bằng tiếng Việt thường, ngắn:

```
Việc: A1 Dừng
Commit: <mã>
Đạt: nút Orb 20/20, ACK p95 .. ms, 0 thao tác sau ACK
Chưa đạt: ...
Chưa kiểm: ...
Đo trên: Orb thật / chỉ test
Yêu cầu DeepSeek đã dùng: .. (tổng .. / 8000)
Cần Owner: không / câu Q.. / "máy yên"
Việc kế tiếp: A2
```

Số nào chỉ suy ra thì ghi "suy luận". Kết quả `BROWSER_CDP` và `DESKTOP_GUI` ghi thành hai dòng.

---

## 8. Nguồn và phần chưa xem được

**Đọc trực tiếp ngày 27/12/2026**
- [T] Trang ra mắt: https://openai.com/index/meet-skydive/
- [H] Trợ giúp cho Mac và Windows: https://help.openai.com/en/articles/20001745-using-skydive-on-mac-and-windows
- [D] Tài liệu người dùng: https://learn.chatgpt.com/codex/features/skydive
- [S] System card, phần Skydive: https://deploymentsafety.openai.com/gpt-6-1-terra/skydive

**Lấy từ tài liệu trong repo**
- [L] Mốc giờ và lời thoại buổi ra mắt, [V] khung hình ba video ngắn: `docs/architecture/nexa-plan-8-phases.md`.
- Số đo NEXA: `docs/handoff/nexa-1135-orb-evidence/ORB-20261226-EVENING.md`.

**Bên thứ ba [P], chỉ dùng khi ghi rõ:** bài tóm buổi ra mắt trên dev.to và spectrumailab.com; ghi nhận "không trả lời bằng tiếng" từ một dự án trên GitHub.

**Chưa xem được:** hình của video buổi ra mắt. YouTube không phát được trong trình duyệt dùng để tra cứu. Vì vậy các chức năng chỉ có nguồn [L] (4, 7, 8, 10, 13, 14 và phần app lạ của 5) biết được qua lời nói, còn hình thức trên màn hình của chúng là do plan đề xuất. Nếu Owner gửi vài đoạn quay màn hình, chỉnh thẻ tương ứng trước khi làm giao diện.

**Chưa biết, phải kiểm khi làm**
- Phím mặc định của Skydive trên Windows: nguồn thứ ba ghi `Ctrl+Shift+Space`. Không ảnh hưởng plan.
- Mô hình Sherpa hiện dùng có nhận thêm cụm "NEXA dừng" không (E2).
- Có mô hình tiếng Việt nhận dạng chữ dần chạy trên máy đủ tốt không (E4).
- Lớp phủ lệch bao nhiêu ở màn hình thứ hai và DPI khác (C2). Mã cho thấy dễ lệch, chưa đo.
- Các điểm ghi "(suy luận)" ở thẻ 9, 18 và việc C2.
