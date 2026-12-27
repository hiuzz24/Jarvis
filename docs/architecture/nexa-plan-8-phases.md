# Kế hoạch 8 giai đoạn của NEXA (bản chép)

> Từ 27/12/2026, theo [kế hoạch phát triển NEXA theo Skydive](nexa-skydive-parity-plan.md) để chọn việc, đo và báo cáo.

> Bản chép ngày 26/12/2026 từ Claude Doc https://claude.ai/artifact/QYiQSb1rLAShomE1Vs7Y7E, giữ nguyên chữ, chỉ mất định dạng gạch đầu dòng. Số đo trong mục "NEXA đang ở đâu" và bảng so sánh là của ngày 25/12, nay đã cũ.
> Mục "Điểm bạn cần quyết" **đã được chốt**: xem `docs/handoff/nexa-1135-orb-evidence/HANDOFF-CODEX-20261226.md`, mục 3. Khi hai file khác nhau, file bàn giao đúng hơn.
> Ngày 27/12/2026, Owner giữ nút Dừng trên Orb và hai lần Esc trong 600 ms, hoãn phím tắt Dừng riêng. Ctrl+Space chỉ ẩn/hiện Orb và Ctrl+D chỉ mở ô gõ. Không tính phím hoãn là đã đạt. Giữ nguyên các ngưỡng nghiệm thu.

·

## NEXA đang ở đâu (25/12, 16:25 UTC)

NEXA đã mở được app đơn giản qua Orb thật, nhưng chậm hơn Skydive nhiều và câu nhiều bước còn hỏng. Mở một app mất 34–41 giây với 7–9 lượt model; Skydive làm cả một tác vụ OSWorld trong khoảng 2 phút. Số liệu dưới đây lấy từ nhánh duet/windows-integration-20261225 và báo cáo của phiên Claude Code “Windows integration testing candidate 1135” trên máy bạn.

| Câu gõ vào Orb (bản 0175ba8, mỗi câu 1 lượt) | Kết quả | Lượt model | Thời gian |
| --- | --- | --- | --- |
| “mở máy tính” | Đạt | 8 | 35 s |
| “mở notepad” | Đạt | 7 | 34 s |
| “mở edge vào wikipedia” | Đạt | 9 | 41 s |
| “125 x 48 bằng máy tính” | Không đạt: tính nhẩm, không mở Máy tính | 1 | 9 s |
| Edge → Wikipedia → History | Không đạt: tới đúng trang rồi hết giờ | 8 | 61 s |

Đã kiểm trên Windows: hồi quy 529df9b đạt 1067 bài Java, 0 lỗi, 63 bỏ qua; cổng kiểm trước đóng gói G5 đạt.Đã sửa nhưng chưa chạy lại qua Orb: đọc trang bận tối đa 12 giây trong giới hạn 15 giây, hiểu “X bằng Y” là làm bằng app Y, báo tên cửa sổ và chữ đang hiện thay cho câu “Chưa có bằng chứng…”. Lúc 16:17 UTC phiên trên máy bạn đang chạy lại 6 ca, lúc 16:24 đang sửa lệnh cuộn tới tiêu đề History.Chưa kiểm thật: Stop qua Orb khi đang gõ, bạn giành quyền chuột, Pause, giọng nói và wake word.Đã có trong source: Orb chỉ báo “Xong” khi đã xác minh, bảng ưu tiên Stop > bạn giành quyền > Pause > lệnh mới, click và cuộn nền không đụng chuột thật (một phần), chuỗi 2–3 bước G4 (mặc định tắt).DeepSeek: bạn cho dùng không giới hạn. Báo cáo lúc 16:12 UTC của phiên trên máy ghi 1760/2000 request. Tôi chưa đối chiếu với ledger.

## NEXA so với Skydive

Khoảng cách lớn nhất là tốc độ, giọng nói liên tục và việc NEXA vẫn giành bàn phím của bạn khi gõ. Phần Skydive lấy từ trang giới thiệu và trang hướng dẫn của OpenAI. Phần NEXA ghi rõ đã kiểm thật, chỉ có trong source, hay là tôi suy ra từ đọc code.

### Chức năng

| Hạng mục | Skydive | NEXA hôm nay | Mức chắc |
| --- | --- | --- | --- |
| Tốc độ | Nhìn và bấm nhanh hơn 17 lần (Default) đến 26 lần (Fastest) so với computer use cũ; tác vụ OSWorld 2.1 khoảng 2 phút thay vì 11 | Mở 1 app 34–41 s; tác vụ tra cứu REAL-04 khoảng 4 phút với 70 lượt model | Đã kiểm |
| Lượt model mỗi tác vụ | Không công bố | 7–9 cho mở app, phần lớn để nhìn lại màn hình | Đã kiểm |
| Nhìn màn hình | Video liên tục toàn desktop, cả khi đang thao tác | Cây UIA, chữ đang hiện và ảnh chụp theo lượt. DeepSeek chỉ nhận ảnh tĩnh, tối đa 1024 token mỗi ảnh, không nhận video | Đã kiểm (tài liệu DeepSeek) |
| Nghe | Audio đi thẳng vào model, bắt đầu làm trước khi bạn nói xong | Wake word cục bộ (Sherpa), ASR Groq ra chữ rồi mới gửi model. Độ trễ và độ nhạy chưa đo, bạn từng thấy bỏ lỡ wake word | Source; chưa kiểm |
| Trả lời bằng giọng | Có | Có đường TTS tiếng Việt ở Server; chưa thấy đo trong đợt gần đây | Suy ra |
| Chỉ dẫn thêm giữa chừng | Có, bằng lời hoặc gõ | Có ô “Bổ sung hoặc đổi yêu cầu…” và steering | Source; chưa kiểm qua Orb |
| Dừng | Nút Stop, Esc hai lần trong 1 giây, phím tắt khởi động | Nút Dừng trên Orb và Esc hai lần trong 600 ms. Phím riêng đang hoãn. Xem số đo thực tế trong báo cáo Orb | Kiểm một phần |
| Giành quyền | Bạn di chuột hoặc gõ là Skydive tạm dừng, ngừng là nó lấy lại | Chạm chuột/phím thì vào PAUSED_OWNER; chưa tự lấy lại | Source; chưa kiểm |
| Tạm dừng, tiếp tục | Continue, giữ nguyên bản nháp | Chưa có nút Pause/Resume (PROPOSED) | Đã đọc code |
| Xác nhận trước việc hệ trọng | Dừng vài giây cho xem lại trước khi gửi tin hoặc xóa vĩnh viễn | Approval theo 4 nhóm hệ quả, phải bấm duyệt, không có đếm ngược | Source |
| Kiểm an toàn | Kiểm thời gian thực trên việc sắp làm | Permit một lần, ràng buộc HWND/PID/epoch, chặn UAC và ô mật khẩu thật | Source, nhiều bài test |
| Màn hình nhạy cảm | Không nói rõ | Chặn ô mật khẩu, bề mặt PRIVATE, UAC. Chưa có luật làm mờ hoặc bỏ qua trang ngân hàng, chưa có quyền theo từng app | Source; phần sau là suy ra |
| Đa màn hình, DPI | Không nói rõ | Có đọc DPI thật theo cửa sổ; từng thấy viền đen ở DPI 125%; đa màn hình chưa có bộ kiểm | Kiểm một phần |
| Gõ tiếng Việt | Có (gõ chữ thường) | Gõ Unicode; chưa kiểm khi Unikey/Telex đang bật, chưa thấy code xử lý bộ gõ | Suy ra |
| Phục hồi khi app treo hoặc NEXA sập | Không nói rõ | Rào chống chạy lại kết quả không chắc chắn, reconnect không replay; chưa có tiếp tục tác vụ sau khi khởi động lại | Source |
| Bộ đo lặp lại được | OSWorld 2.1 | tests/multistep-benchmark/ (5 ca mẫu, chưa chạy), bộ câu tests/command-intelligence/; chưa có bộ kiểu OSWorld cho Windows kèm giây, lượt và chi phí token | Source |

### Giao diện và trải nghiệm

| Hạng mục | Skydive | NEXA hôm nay | Mức chắc |
| --- | --- | --- | --- |
| Khởi động | Phím tắt (Mac: Control + Space) hoặc trong sidebar ChatGPT | Orb luôn hiện, phím tắt Ctrl+Space, wake word | Source |
| Hình dạng và vị trí | Thanh ở giữa trên màn hình, kéo về góc, thu nhỏ bằng X | Orb liquid có mắt, kéo tự do; Stop và ô gõ hai bên quả cầu; cửa sổ rộng ra khi có trạng thái | Source, bản xem thử |
| Chỉ vào control, vẽ, ghi chú trên màn hình | Có; di chuột lên hình vẽ rồi bấm X để xóa | Tool screen_annotate (khung, mũi tên, chú thích, comment, vòng tròn, gạch chân) gắn vào ref UIA đã xác minh, không nhận chuột; ghi chú trả lời cạnh Orb kéo được | Source; chưa kiểm qua Orb |
| Con trỏ của trợ lý | Con trỏ riêng | Con trỏ NEXA hiện ở điểm bấm; click và cuộn nền không đụng chuột thật ở một số app; gõ, phím tắt, kéo, rê vẫn dùng input hệ thống | Đã kiểm trên laptop |
| Lời kể đang làm gì và vì sao | Chú thích trên màn hình | Dòng trạng thái ngắn trên Orb, tự ẩn sau 8 giây khi xong; chưa nói lý do từng bước | Source |
| Cài đặt tốc độ | Tốc độ thao tác Deliberate, Balanced, Fast; tốc độ model Default, Fastest | Chưa có | Đã tìm trong code |
| Tắt mic riêng với Stop | Có | Có trang cài đặt giọng nói; chưa thấy nút tắt mic trên Orb | Suy ra |
| Lần đầu dùng | Cài trong app ChatGPT, mic là tùy chọn | Chưa có luồng làm quen; quyền và consent nằm rải trong Settings | Suy ra |
| Lịch sử tác vụ | Không nói rõ | Danh sách 12 cặp lệnh gần đây trong Settings, tóm tắt tác vụ; chưa có xem lại từng bước kèm ảnh | Source |

### Overlay, ghi chú, chuột và bàn phím riêng

Tôi hiểu “chuột bàn phím riêng” là NEXA thao tác bằng kênh riêng của nó, để bạn vẫn dùng chuột và bàn phím thật cùng lúc mà không bị giành. Nếu bạn muốn ý khác, bạn sửa giúp tôi ở đây.

Windows chỉ có một con trỏ hệ thống và một cửa sổ nhận phím tại một thời điểm, nên không có cách chung cho mọi app. Mỗi loại thao tác cần đường riêng:

| Việc | Cách làm trên Windows | Chạy nền được không | Rủi ro | Mức chắc |
| --- | --- | --- | --- | --- |
| Overlay và ghi chú | Cửa sổ trong suốt, luôn trên cùng, không nhận chuột, không lấy focus; bám theo khung của ref UIA và tắt khi cửa sổ đổi | Có | Che mất chữ bạn đang đọc; lệch vị trí khi đổi DPI hoặc màn hình; model nhìn thấy hình vẽ của chính nó vì Orb đang để hiện trong ảnh chụp | Source (ScreenAnnotator), chưa kiểm qua Orb |
| Con trỏ NEXA trên màn hình | Vẽ con trỏ riêng trên overlay, di chuyển tới điểm sắp bấm | Có | Chỉ là hình, không phải bằng chứng đã bấm | Đã kiểm trên laptop |
| Bấm | UIA Invoke/Toggle, hoặc click gửi thẳng vào cửa sổ đích qua Cua SDK | Phần lớn: Máy tính 5 click nền ra 56, link Edge bấm nền được | Nút app ghim trên Taskbar và hộp thoại Edge lần đầu vẫn cần chuột thật; cửa sổ đích vẫn bị đưa lên trước | Đã kiểm trên laptop |
| Cuộn | UIA ScrollPattern; SDK cuộn nền | Có với control có ScrollPattern; SDK từ chối cuộn nền trên Chromium | Cuộn theo đoạn chữ trên Edge nhảy sai vị trí (16:24 UTC) | Đã kiểm một phần |
| Gõ chữ | UIA ValuePattern.SetValue cho ô nhập thường; gửi ký tự vào cửa sổ cho app Win32 cổ điển | Một phần | SetValue bỏ qua gợi ý tự động, kiểm hợp lệ và bộ gõ tiếng Việt; Chromium và app UWP thường không nhận ký tự gửi nền | Suy ra, cần đo (G3) |
| Phím tắt | Input hệ thống | Không | Cần cửa sổ đích ở trước, tranh với bàn phím của bạn | Suy ra |
| Kéo thả, rê chuột | Input hệ thống; trên trang do NEXA sở hữu thì dùng con trỏ trong trang | Chỉ trên trang NEXA sở hữu | App thường cần chuột thật | Đã kiểm trên fixture 22/12 |
| Tách hẳn (máy ảo, phiên Windows thứ hai) | NEXA làm trong một phiên riêng, bạn xem qua cửa sổ | Có, hoàn toàn | App không nằm trên màn hình của bạn, nặng, cần giấy phép và cài đặt | Suy ra |

### Những gì buổi ra mắt Skydive cho thấy thêm

Tôi đọc hết transcript 23 phút của livestream “Introducing Skydive in ChatGPT” trên kênh YouTube OpenAI (14/12/2026). Hình của livestream thì tôi không xem được: YouTube chặn trình duyệt của tôi, cả trên YouTube lẫn bản nhúng trong trang OpenAI. Phần hình ảnh ở mục sau bảng này lấy từ các video khác trên trang Meet Skydive.

| Điều video cho thấy (phút) | NEXA hôm nay | Cần thêm |
| --- | --- | --- |
| Vẽ và viết lên màn hình theo lời nói: “viết màu đỏ, to hơn”, “xóa đi” (2:15) | screen_annotate gắn vào control, chưa vẽ tự do | Overlay vẽ chữ, hình ở bất kỳ đâu, đổi màu, cỡ, xóa bằng lời |
| Ghi nhãn theo vật thể đang chuyển động, giữ điểm số trên màn hình (7:19) | Chưa có | Cần nhìn liên tục; với DeepSeek chỉ làm được bản chậm |
| Vẽ ý tưởng lên màn hình rồi đánh dấu từng ý khi làm xong (9:09, 9:26) | Chưa có | Danh sách việc trên overlay, tích từng dòng khi bước được xác minh |
| Lệnh rất nhỏ, nói liên tục: “trái, xuống, trái…”, “nhanh hơn nữa” (2:44, 3:03) | Mỗi lệnh là một lượt, 7–9 lượt model cho mở app | Đường nhanh cho lệnh một thao tác, không qua vòng quan sát đầy đủ |
| Tự bỏ qua cuộc nói chuyện xung quanh, biết ai đang ra lệnh (6:02, 6:39) | Có luật câu nói với người khác trong prompt và 18 ca phủ định; chưa kiểm bằng giọng thật | Kiểm bằng audio có nhiều người nói |
| Soạn email theo lời, đổi font, ký tên, rồi chờ xác nhận mới gửi (3:26–4:37) | Approval cho nhóm gửi/xuất bản | Duyệt bằng lời nói “gửi đi” ngoài nút bấm |
| Tìm đúng đoạn trong video đang phát, tự sửa khi tua trượt (6:27–7:02) | Chưa có | Cần nhìn liên tục hoặc chụp dày |
| Dùng app chưa biết bằng cách đọc hướng dẫn hoặc thử (9:39) | Thao tác tổng quát theo UIA, chưa tự đọc hướng dẫn | Cho phép tra cứu hướng dẫn khi bí, vẫn không viết kịch bản theo app |
| Biết thời gian trôi, làm việc theo thời gian thực (10:36) | Chưa có | Chưa ưu tiên |
| Người không dùng được tay điều khiển Premiere hoàn toàn bằng giọng (12:50–14:05) | Phải gõ hoặc bấm khá nhiều | Mục tiêu dùng rảnh tay hoàn toàn |
| Kiểm an toàn hai tầng chạy liên tục, chỉ chậm lại khi hành động bị gắn cờ (17:58–19:03) | Rule cố định: Approval, permit, binding | Giữ rule; tránh làm chậm thao tác thường |
| Không lưu video, audio, không dùng để huấn luyện (20:01) | Ảnh gửi DeepSeek theo Cloud Consent; chưa thấy câu nói rõ với bạn về việc lưu | Một câu riêng tư rõ ràng trong lần đầu dùng |
| Chế độ Fastest bấm hơn 300 lần mỗi phút (21:32) | Khoảng 1 thao tác mỗi 4–5 giây | Chỉ đạt gần nếu chuỗi bước chạy cục bộ |

### Giao diện Skydive trong video của trang Meet Skydive

Tôi xem video giới thiệu 2 phút 20, đoạn quay Photoshop và video đo tốc độ trên trang Meet Skydive của OpenAI, chụp khoảng 10 khung hình. Các mục dưới đây là điều tôi thấy trong hình.

| Điều thấy trong hình | NEXA hôm nay | Cần thêm |
| --- | --- | --- |
| Thanh giọng nói ở giữa trên màn hình: ô chữ “Control computer”, nút mic, nút Stop tròn màu đen ngay cạnh | Orb tròn kéo được, Stop và ô gõ hai bên | Một thanh nhập lệnh ngang có mic và Stop cạnh nhau, bật tắt bằng phím tắt |
| Khi đang làm, thanh thu lại thành một viên nhỏ dưới thanh menu: biểu tượng xanh, một cụm 2–3 chữ nói việc đang làm (“Show the full map”, “Screenshot hike profile”, “Create shader grid”) và nút dừng nhỏ | Dòng trạng thái ngắn trên Orb | Nhãn việc đang làm chỉ 2–4 chữ, đổi theo từng bước, nằm sát nút dừng |
| Chú thích lớn trên overlay kiểu bong bóng trắng, có đánh số bước (“1. Quick Selection (W) is highlighted… I’ll use it to…”), kèm nét vẽ tay mũi tên chỉ vào đúng công cụ | screen_annotate có callout và mũi tên gắn ref UIA | Chú thích đánh số bước, nói rõ sẽ làm gì tiếp, chữ đủ to để đọc từ xa |
| Có một con trỏ riêng của Skydive, khác con trỏ người dùng; khi chụp màn hình thì đổi thành dấu thập có toạ độ | Con trỏ NEXA hiện ở điểm bấm | Con trỏ NEXA đổi hình theo việc (bấm, kéo, chọn vùng) |
| Lệnh kết hợp nhiều app trong một câu: “chụp biểu đồ này rồi đính kèm vào email” | Mỗi bước một lượt, chưa thử ca hai app | Thêm ca hai app vào bộ đo |
| Bài đo bấm ô di động: Default 200 lần/phút, phản ứng 281 ms; Fastest 327 lần/phút, 173 ms | Chưa đo | Thêm ca đo phản ứng cùng kiểu vào bộ đo, để so thẳng với số của Skydive |

Trên trang, OpenAI còn nói Skydive có thể trả lời bằng chữ trên màn hình để nhanh hơn nói, người dùng có thể bảo đổi màu chữ và nền, và chỉnh được tốc độ chuột. NEXA chưa có hai điều này.

## Lộ trình đến bản hoàn thiện

NEXA cần 8 giai đoạn, bắt đầu bằng một bộ đo cố định, vì không có bộ đo thì không biết đã gần Skydive hơn hay chưa. Các con số trong cột “Xong khi” là mục tiêu tôi đề xuất, bạn có thể đổi. Giai đoạn 1 và 2 đi trước; từ giai đoạn 3 trở đi có thể làm xen nhau nếu không sửa cùng file.

| Giai đoạn | Mục tiêu | Xong khi |
| --- | --- | --- |
| 0. Bộ đo Windows | Đo được NEXA bằng số trên cùng một bộ ca | 30 ca tiếng Việt trên khoảng 10 app, 10 ca giữ riêng không dùng khi sửa; mỗi ca chạy 3 lượt qua Orb, tự ghi đạt/không, giây, lượt model, token DeepSeek, số ảnh, số lần dùng chuột thật; chạy hằng đêm không cần người; có thêm ca bấm ô di động để so phản ứng với mức 281 ms của Skydive |
| 1. Đúng và trung thực | Làm đúng điều được nói, báo đúng kết quả | ≥ 90% ca mở app hoặc 1 bước và ≥ 70% ca nhiều bước đạt; 0 thao tác sai đích; 0 lần Orb báo Xong khi chưa xác minh; 100% câu phủ định không hành động |
| 2. Dừng và giành quyền | Bạn luôn thắng NEXA | Mỗi đường Stop (nút Orb, Esc hai lần, phím tắt) đạt 20/20 lần có ACK và 0 input sau ACK, ACK p95 ≤ 100 ms; bạn di chuột thì NEXA ngừng phát input trong ≤ 200 ms p95; có Pause/Resume giữ nguyên bản nháp |
| 3. Nhanh | Gần tốc độ Skydive trên cùng loại việc | Mở app: trung vị ≤ 10 s và ≤ 3 lượt model; tác vụ 3–5 bước: trung vị ≤ 45 s; REAL-04 ≤ 90 s; tỉ lệ đạt không giảm so với giai đoạn 1; token mỗi ca giảm ≥ 50% |
| 4. Chuột, bàn phím riêng và overlay | Bạn làm việc khác trong lúc NEXA làm, và thấy NEXA đang làm gì | ≥ 80% cú bấm và cuộn trên bộ đo không dùng chuột thật; bạn gõ ở cửa sổ khác suốt tác vụ mà không mất ký tự (10/10 lần); ghi chú bám đúng control ở DPI 100/125/150% và hai màn hình |
| 5. Giọng nói | Nói chuyện tự nhiên như Skydive | Wake word → Orb sáng ≤ 300 ms p95; nói xong → thao tác đầu ≤ 3 s p95; bỏ lỡ wake ≤ 5% với giọng thường; đánh thức nhầm ≤ 1 lần mỗi giờ; tắt mic riêng với Stop |
| 6. Hoàn thiện sản phẩm | Những thứ người dùng thật cần hằng ngày | Mỗi mục bên dưới có test và đạt trên bộ đo; gõ đúng khi Unikey bật 20/20; sau khi NEXA sập, khởi động lại không phát input cũ và báo tác vụ dở |
| 7. Mở rộng và phát hành | Dùng được trên app chưa từng thấy | ≥ 70% trên 10 ca giữ riêng; 1 tuần dùng thật không lỗi an toàn; candidate sealed có hash, cài khi bạn duyệt |

### Việc chính từng giai đoạn

Bộ đo: mở rộng tests/multistep-benchmark/ thành bộ ca theo nhóm (mở app, một app nhiều bước, tra cứu web, hai app, câu phủ định). Oracle chỉ đọc kiểm cửa sổ, chữ và URL thật. Lấy token từ usage của DeepSeek, giây và lượt từ dòng NEXA native run summary. Ca chỉ nằm trong tests/, không thành kịch bản sản phẩm.Đúng và trung thực: chạy lại 6 ca đang dở, sửa theo mã lỗi đầu tiên; cho model khai điều kiện kết quả để Coordinator tự kiểm (phần G1 còn thiếu).Dừng và giành quyền: kiểm thật Stop khi đang gõ với chuỗi log STOP_CANCEL → STOP_ACK → STOP_MONITOR → STOP_WORKER; nối nút Pause vào ControlPriority; quyết việc NEXA tự lấy lại quyền khi bạn ngừng di chuột.Nhanh: Agent theo dõi màn hình cục bộ liên tục (sự kiện UIA, so khung hình) và chỉ gửi model khi có thay đổi đáng kể; ưu tiên chữ UIA, chỉ gửi ảnh khi cần và thử mức low 512×512; chạy bộ đo G4 để quyết bật chuỗi bước; giữ phần đầu prompt cố định để DeepSeek dùng cache; đo từng chặng quan sát, model, gửi thao tác, xác minh; thêm đường nhanh cho lệnh một thao tác như “cuộn xuống”, “bấm tiếp”.Chuột, bàn phím riêng và overlay: chạy harness tests/background-input/ để biết cách gõ nền nào dùng được cho từng loại app; chỉ đưa cửa sổ lên trước khi bắt buộc và trả focus về cửa sổ bạn đang dùng; nối screen_annotate vào Orb, thêm nút X và một câu lý do cho mỗi bước; cho vẽ chữ và hình tự do ở bất kỳ đâu, đổi màu, cỡ, xóa bằng lời; hiện danh sách việc trên màn hình và tích từng dòng khi bước được xác minh.Giọng nói: đo wake word Sherpa và ASR Groq hiện có trước khi thay; thêm ASR streaming nếu đo cho thấy chậm; trả lời bằng giọng ngắn qua TTS tiếng Việt; cho duyệt bằng lời “gửi đi” bên cạnh nút bấm; kiểm khi có nhiều người cùng nói trong phòng; hướng tới dùng rảnh tay hoàn toàn.Hoàn thiện sản phẩm: xác nhận có đếm ngược trước khi gửi tin hoặc xóa vĩnh viễn (nếu bạn duyệt); cài đặt tốc độ thao tác chậm, vừa, nhanh; luồng làm quen lần đầu gom quyền và consent; lịch sử tác vụ xem lại từng bước; quyền theo từng app và bỏ qua hoặc làm mờ trang ngân hàng, mật khẩu; kiểm gõ khi Unikey/Telex bật; kiểm đa màn hình và DPI; tiếp tục hoặc báo tác vụ dở sau khi app treo hay NEXA sập.Mở rộng và phát hành: chạy 10 ca giữ riêng, dùng thật một tuần, đóng gói theo cổng G5 đã có.

Vì DeepSeek không nhận video hay audio, NEXA không thể nhìn liên tục như Skydive bằng model này. Cách gần nhất là Agent tự theo dõi liên tục trên máy và chỉ gọi model khi cần, như bước 4. Mục tiêu tốc độ ở giai đoạn 3 dựa trên giả định đó.

## Điểm bạn cần quyết

Sáu điểm này đổi luật trong AGENTS.md, chi phí hoặc cách NEXA chạm vào máy bạn, nên phiên trên máy bạn không nên tự quyết. Điểm 1 ảnh hưởng nhiều nhất tới việc NEXA có gần được Skydive về tốc độ hay không.

Model: giữ DeepSeek và chấp nhận NEXA không nhìn video, không nghe audio trực tiếp, hay thử thêm một model có video và audio thời gian thực cho phần nhìn và nghe. Model khác cần Cloud Consent mới và có chi phí riêng.Chuỗi nhiều bước G4: bật mặc định khi bộ đo cho thấy ít hơn ít nhất 25% lượt model mà tỉ lệ đạt không giảm, hay vẫn giữ tắt.Xác nhận kiểu Skydive: với gửi tin và xóa vĩnh viễn, giữ nút duyệt như hiện tại, hay đổi thành tạm dừng vài giây có đếm ngược để bạn xem lại rồi mới làm. Việc này sửa chính sách Approval trong AGENTS.md.Giành và trả quyền: khi bạn ngừng di chuột, NEXA có tự làm tiếp như Skydive không, hay chờ bạn bấm Tiếp tục.Chuột, bàn phím riêng: cho NEXA gõ nền bằng UIA SetValue ở nơi đo thấy an toàn, hay chỉ gõ khi cửa sổ ở trước. Cách thứ nhất cho bạn làm việc song song nhưng bỏ qua gợi ý tự động và bộ gõ tiếng Việt.Bộ đo và ngưỡng: bạn duyệt danh sách khoảng 10 app, 30 ca và các con số trong cột “Xong khi”.

## Rủi ro

| Rủi ro | Dấu hiệu | Cách giảm |
| --- | --- | --- |
| DeepSeek không đủ nhanh cho trải nghiệm thời gian thực | Giai đoạn 3 không đạt 10 s cho mở app dù đã giảm lượt | Đo từng chặng trước; nếu model là nút thắt thì mang điểm quyết 1 ra lại |
| Sửa cho đạt bộ đo thành kịch bản theo app | Code có nhánh theo tên app hay câu lệnh | Ca chỉ nằm trong tests/; 10 ca giữ riêng không dùng khi sửa |
| Stop hoặc giành quyền hỏng sau khi thêm thao tác nền | Input sau ACK lớn hơn 0 | Chạy lại toàn bộ ca Stop sau mỗi thay đổi đường input |
| Gõ nền làm sai chữ hoặc bỏ qua kiểm hợp lệ của app | Giá trị đọc lại khác giá trị muốn gõ | Luôn đọc lại sau khi gõ; chỉ dùng cho loại ô đã đo |
| Overlay che chữ bạn đang đọc hoặc lọt vào ảnh gửi model | Model nhắc tới hình vẽ của chính nó | Tự ẩn, nút X, đặt tránh vùng focus; cân nhắc loại overlay khỏi ảnh chụp |
| Theo dõi màn hình liên tục làm lộ dữ liệu riêng tư | Ảnh trang ngân hàng hoặc ô mật khẩu đi ra ngoài máy | Chỉ theo dõi trên máy, chỉ gửi khi cần và theo Cloud Consent; bỏ qua bề mặt nhạy cảm |
| Hai phiên cùng sửa một nhánh | Xung đột ở LoopCoordinator, ToolCatalog, script UIA | Một phiên sở hữu mỗi giai đoạn; phiên khác chỉ đề xuất |
| Chi phí DeepSeek tăng nhanh | Ledger đã ghi 1760/2000 lúc 16:12 UTC | Ghi token mỗi ca trong bộ đo, dừng thử lại vô ích sau 2 lần thất bại |

## Nguồn

Trang Meet Skydive của OpenAI.Trang hướng dẫn Using Skydive on Mac and Windows.Transcript livestream Introducing Skydive in ChatGPT trên kênh OpenAI; chỉ đọc lời, không xem được hình vì YouTube chặn trình duyệt của tôi. Hình giao diện lấy từ video giới thiệu, đoạn quay Photoshop và video đo tốc độ trên trang Meet Skydive, xem ngày 25/12.Tài liệu DeepSeek vision.Nhánh duet/windows-integration-20261225: docs/architecture/nexa-development-framework.md, docs/handoff/nexa-1135-orb-evidence/, AGENTS.md.Báo cáo của phiên “Windows integration testing candidate 1135” trên máy bạn, lúc 16:12 và 16:17 UTC ngày 25/12.
