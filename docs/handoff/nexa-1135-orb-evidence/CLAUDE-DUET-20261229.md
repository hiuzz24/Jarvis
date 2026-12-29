# NEXA 1135 · Vì sao Brave dừng ở 00:05 dù DeepSeek đọc được ảnh

29/12/2026 · Nhánh `duet/windows-integration-20261225` · gói `6645927` · bộ đo `9159c9c` · G4 tắt · `native-v1.83` · `native-tools-v1.66`

## Nội dung gửi Claude Duet

Điều tra và sửa hai lỗi sau cú bấm thông thường trong luồng điều khiển chung. Lỗi thứ nhất nằm ở cách nhận diện phản ứng của nút đổi nhãn. Lỗi thứ hai nằm ở vòng lặp khi chưa xác minh được phản ứng và các cách đọc cũ đều đã bị chặn. Kiểm thêm lỗi độc lập của bộ chuẩn bị Edge ở cuối tài liệu. Giữ nguyên Approval, Stop, nhường chuột, quyền chụp, ràng buộc cửa sổ, permit, giới hạn request và cách chấm. Không viết đường xử lý theo từng ứng dụng hay trang web.

**Kết luận cho V08 trên Brave thường.** Cua nhận cú bấm và DeepSeek trả 6 kết quả ảnh hợp lệ. Server chưa chứng minh được tác dụng của cú bấm nên chỉ cho model đọc tiếp. Sau đó model đề xuất lại hai loại quan sát đã bị chặn. Không có lệnh tua nào được chuyển tới Agent. Không có bằng chứng tác vụ chờ nút Duyệt, mất quyền gửi ảnh hay bị từ chối do hạn mức.

## Dòng sự kiện đã kiểm trên Orb thật

DESKTOP_GUI, Brave thường trong hồ sơ thử trống. Đề V08 yêu cầu tìm video hướng dẫn vẽ phối cảnh một điểm tụ dài trên 5 phút, tua tới 02:10, tạm dừng, mô tả khung hình và trả link. Bộ đo chỉ gửi đề vào Orb và quan sát độc lập.

| Bước theo biên nhận | Kết quả có bằng chứng |
|---|---|
| 1, 4, 6 | Hai lần nhập kèm Enter, một cú bấm. Đã tới trang tìm kiếm và trang xem. Ba lần chuyển trang được ghi nhận. |
| 8, 9 | Cây trước bấm có 49 phần tử. Bước 9 là lần nhập thứ tư, bấm một nút. Cua trả `SENT_UNVERIFIED`, `CUA_ACCEPTED_NEEDS_OBSERVATION`, cửa sổ `TRACKED`. |
| 10, 13, 16, 19 | Cả 4 cây đều đủ, `FOREGROUND`, `MATCHED`. Có đúng một nút nhận focus ở vị trí cũ trong danh sách, đổi nhãn, giữ mẫu thao tác. Số phần tử là 49, 48, 48, 48. Có thêm lần lượt 1, 4, 4, 4 vị trí khác biệt về loại, nhãn hoặc mẫu thao tác. Cả 4 lần đều `UNKNOWN`, `requiresObservation=true`. |
| 11, 12, 14, 15, 17, 18 | 6 ảnh 1280 × 659, từng lần `observe_ms=0`, `CAPTURED` ở Agent và `verified / AGENT_READBACK / VERIFIED` tại Server. Các kết quả 11, 12, 17, 18 chứa đúng 0:05 và 25:31. Hai kết quả còn lại không có mốc thời gian trích được. |
| 20–31 | Server từ chối 7 đề xuất ảnh tĩnh và 5 đề xuất UIA. Cả 12 đều `LOOP_BLOCKED`, `effectOccurred=false`, không phát input. Bộ đếm phương pháp đi từ 1 lên 2 rồi giữ ở 2. |
| Kết thúc đo | Yêu cầu dừng do 10 đề xuất liên tiếp bị chặn. Tới lúc bộ đo ghi nhận Dừng đã có 12. Bản ghi gần nhất còn `RUNNING`. Không có câu trả lời cuối để chấm. |

Sau cú bấm, 104 mẫu ngoài quảng cáo trong 86,88 giây đều ở giây 5 trên 1.531. Không có mẫu ở giây 130. Không đủ bằng chứng để khẳng định nút nào được bấm, nút có còn là cùng một phần tử, video đứng do tạm dừng hay nguyên nhân khác, hoặc tiêu đề chắc chắn đúng đề. Không suy ra sai đích chỉ vì chưa đạt mục tiêu.

**Tốn 35 request**, sổ từ 4.113 tới 4.148, trong đó 28 dòng ghi sau biên nhận bước 9. Có 29 lượt vòng lặp đã giữ chỗ, 28 phản hồi vòng lặp có log và 6 kết quả ảnh. Không suy ra 35 lần phản hồi thành công. Từ gửi lệnh tới mẫu cuối 119,61 giây. Không có thời gian hoàn tất. Quota B còn 514/1.200. Tổng chiến dịch 4.148/8.000.

## Vì sao có ảnh nhưng không tua được

1. **Có đường gửi và trả ảnh.** Đã kiểm cấu hình dùng cloud thật. [DeepSeekCloudProvider.describeImage](../../../jarvis-server/src/main/java/dev/jarvis/server/chat/DeepSeekCloudProvider.java#L392) gửi riêng câu hỏi và JPEG trong `image_url` tới API. Hàm chỉ trả mô tả sau HTTP 200, model hợp lệ, câu trả lời khác rỗng, kết thúc hợp lệ. [LoopCoordinator](../../../jarvis-server/src/main/java/dev/jarvis/server/chat/LoopCoordinator.java#L474) chỉ phát kết quả ảnh đã xác minh khi có mô tả và qua bước kiểm nội dung. Lượt quyết định tiếp theo nhận mô tả bằng chữ. Đây là các ảnh rời. Không có log nội bộ nhà cung cấp để đánh giá model hiểu chính xác mọi pixel.
2. **Không nhận diện được phản ứng.** [NativeFeedback](../../../jarvis-server/src/main/java/dev/jarvis/server/chat/NativeFeedback.java#L419) yêu cầu hai danh sách cùng kích thước và mọi hàng ngoài nút trùng khớp cho nhánh `selectedButtonChanged`. [sameControl](../../../jarvis-server/src/main/java/dev/jarvis/server/chat/NativeFeedback.java#L460) lại so loại và nhãn. Đổi nhãn cùng một thay đổi ở nơi khác làm mất cả hai đường nhận diện trong ca này. [latest](../../../jarvis-server/src/main/java/dev/jarvis/server/chat/NativeFeedback.java#L44) giữ cây UIA làm căn cứ. Mô tả ảnh không tự thay bằng chứng định danh.
3. **Lượt kế không có công cụ tua.** [NativeFeedback.permits](../../../jarvis-server/src/main/java/dev/jarvis/server/chat/NativeFeedback.java#L575), [RoutineRecovery.permits](../../../jarvis-server/src/main/java/dev/jarvis/server/chat/RoutineRecovery.java#L76) và [LoopCoordinator.claim](../../../jarvis-server/src/main/java/dev/jarvis/server/chat/LoopCoordinator.java#L677) thu danh sách công cụ còn `uia_snapshot` và `window_vision_read` khi chưa chứng minh được phản ứng này. Không có `window_input_action`. Đây là kiểm tra sau thao tác. Cú bấm trước đã đi qua các kiểm tra cấp quyền.
4. **Lặp đọc.** [NativeReadCycle](../../../jarvis-server/src/main/java/dev/jarvis/server/chat/NativeReadCycle.java#L143) chặn đề xuất lặp. [NativeNavigationCycle](../../../jarvis-server/src/main/java/dev/jarvis/server/chat/NativeNavigationCycle.java#L84) đếm cách khác nhau. [LoopCoordinator](../../../jarvis-server/src/main/java/dev/jarvis/server/chat/LoopCoordinator.java#L1186) lại xếp lượt kế. Hai cách bị từ chối lặp lại không đạt ngưỡng ba. Có thể trả phần đã xác minh hoặc đề xuất quan sát thật sự khác nếu hợp lệ. Trong lượt đo này model tiếp tục xin hai cách cũ. Chưa có bằng chứng về vòng lặp vô hạn.

## Tái hiện ngoại tuyến

Đã khớp byte của 10 lớp so với JAR thử, gồm Coordinator, bộ đọc phản ứng, chu kỳ đọc, bộ đếm và provider. Hai nhóm thử bổ sung dùng dữ liệu tổng hợp và mạng giả, không có request DeepSeek. Kết quả tách khỏi G5.

- **3/3 bài kiểm vòng quyết định tái hiện đúng hành vi hiện tại.** Dùng `FakeLoopHarness` trong [LoopCoordinatorTest](../../../jarvis-server/src/test/java/dev/jarvis/server/chat/LoopCoordinatorTest.java#L1306). Tạo hai cây 49 phần tử của một cửa sổ, đổi nhãn nút nhận focus. Chỉ đổi nút cho `EXPECTED`. Thay thêm nhãn của một hàng khác cho `UNKNOWN`. Xen 6 kết quả ảnh và 4 cây, sau đó đề xuất theo chuỗi `VUVUVUUVVUVV`, V là ảnh tĩnh và U là đọc UIA. Từng lượt chỉ được cung cấp hai công cụ đọc. Kết quả là 12 lần từ chối, 2 cách, 0 dispatch mới, `QUEUED`, `goalVerified=false`.
- **4/4 bài đường ảnh.** Với HTTP giả, giải mã phần JPEG trong yêu cầu cho đúng byte của ảnh thử sau làm sạch. Từ chối phản hồi trống, bị cắt hoặc HTTP 400. Kiểm mô tả đi vào lượt sau và ảnh không nằm trong lịch sử lệnh. Kiểm quyền bị rút và cửa sổ riêng tư.
- **8 cặp kiểm tra định danh.** Hai tình huống nút cũ đổi nhãn và nút mới thay thế có thể tạo ra cùng JSON gửi tới Server. Trong thử nghiệm, Agent còn phân biệt được chúng bằng mã UIA cục bộ. Mã này không có trong biên nhận V08. Trùng tọa độ hoặc vị trí hàng không chứng minh cùng nút.

## Đề nghị kiểm và sửa theo thứ tự

1. Tại Agent, đối chiếu đúng nút trước và sau trên cùng cửa sổ, PID, mốc tiến trình và epoch. Ràng buộc với biên nhận và lần đọc mới, chỉ trả dấu hiệu tối thiểu nếu chứng minh được. Không gửi định danh thô. Phải loại được trường hợp thay nút, ID trùng hoặc tái sử dụng, đổi focus, mất cửa sổ, Dừng, đổi trang và cây bị cắt. Kiểm lại với danh sách thay đổi thứ tự.
2. Tách bằng chứng điều khiển vừa phản ứng khỏi đích cuối. Cùng ID hoặc ảnh có chữ không tự cấp quyền. Nếu chứng cứ đủ, cho Coordinator quyết định bước kế theo luật hiện hành. Không tự bấm lại nút bật tắt, không nâng mục tiêu lên đã đạt khi chưa có bằng chứng độc lập.
3. Sau khi gặp lặp, giữ ngưỡng ba cách hoặc trần run. Kiểm cả một phương pháp thực sự mới, đề xuất cũ bị chặn, quan sát có tiến triển và kết quả trả lời một phần. Không biến số lần từ chối thành số phương pháp. Nếu muốn đổi ngưỡng hoặc thêm điều kiện kết thúc sớm, hỏi Owner trước.
4. **Edge V07 là lỗi chuẩn bị khác.** SmartScreen đang bật. [orb_blank.py](../../../tests/multistep-benchmark/orb_blank.py#L142) nhận hai nhãn `ACCOUNT,IMPORT`, ngoài tập hộp giới thiệu được tự đóng. Lúc dọn, `single_blank=False`, bộ đo báo `BROWSER_CLOSE_ValueError`. 0 lệnh, 0 request, không chấm. Chưa xác định vì sao không xác nhận được trang trắng. Ghi riêng số tab, trạng thái tài liệu và cửa sổ cha, không ghi nội dung. Không tự chấp nhận nhập dữ liệu, đồng bộ hay đăng nhập. Dừng trước thanh toán hoặc Visa.
5. Không đổi đề hay cách chấm. Sau kiểm ngoại tuyến và G5, xin Owner xác nhận máy yên mới trước khi mở cửa sổ. Đo bằng Orb thật, tách Brave, Edge và cấu hình G4. Chấm thời điểm, trạng thái phát, bằng chứng khung hình và link. Báo riêng lỗi chuẩn bị, số request và mục tiêu. Chưa đo không kết luận đã sửa.

## Phạm vi

Brave thường G4 tắt đạt 0/5 trên nhiều bản sau N10. Bốn ca kết thúc phần quan sát ở UNKNOWN nhưng khác nhau về nguyên nhân. V06 và V08 cùng có hiện tượng đổi nhãn nút. V07 vướng chọn chữ, I07 vướng điểm bấm, I06 vướng phân loại địa chỉ. Không quy mọi lỗi cho một chốt. Edge thường chưa có lượt hợp lệ. Không gộp với ẩn danh. BROWSER_CDP chưa đo. Xem [FIXES](FIXES-20261225.md), mục 109–120.
