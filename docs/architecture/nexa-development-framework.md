# NEXA — Khung phát triển sản phẩm, kiến trúc và nghiệm thu

Cập nhật 28/12/2026. Đây là tài liệu định hướng sống và điểm vào cho mọi đợt phát triển tiếp theo.

**Mốc lịch sử 23/12/2026: active `nexa-desktop-1134`/migration `56`; ledger `243/268` (`147` dòng, còn `25`). Source sau `1134` (`nexa-1134-fixes-20261223`) đã qua offline `1032/969/63` nhưng chưa đóng gói/cài `1135`. Đợt benchmark cục bộ 3 backend (`NEXA SOURCE`, `Cua Driver`, `DSH Windows CUA`) đang ở Phase 1 (`0` cloud). Các mốc thấp hơn phía dưới là lịch sử.**

**Bản thử 1135, ngày 28/12/2026.** Làm theo [bàn giao Codex](../handoff/nexa-1135-orb-evidence/HANDOFF-CODEX-20261226.md) và [kế hoạch 8 giai đoạn](nexa-plan-8-phases.md), ưu tiên chỉ dẫn mới của Owner và AGENTS.md. Production vẫn 1134/V56. Thực hiện [mục 0.6](nexa-skydive-parity-plan.md) trước. G4 theo N7. Quyết định có ngày cũ và số đo cũ chỉ là lịch sử. Các mốc quota cũ bên dưới chỉ có giá trị lịch sử, luôn kiểm ledger và runtime trước lượt live.

## 1. Cách sử dụng và thẩm quyền

Trước khi sửa NEXA: đọc [AGENTS.md](../../AGENTS.md), [handoff mục 0](../handoff/codex-handoff-2026-12-08.md), tài liệu này và [hợp đồng kiến trúc chi tiết](nexa-event-driven-desktop-agent.md).

- AGENTS.md và chỉ dẫn mới của Owner quyết định quyền và giới hạn thực thi.
- Hợp đồng kiến trúc chi tiết quy định binding, observation, permit/receipt, projection và lộ trình A–G.
- Tài liệu này giữ mục tiêu sản phẩm, hướng phát triển, khoảng cách, backlog, bằng chứng và quyết định mới. Không tạo thêm một vòng điều phối cạnh tranh hoặc âm thầm thay hợp đồng chi tiết.
- Có mâu thuẫn thì đối chiếu quyết định Owner, ghi rõ và đồng bộ các tài liệu liên quan trước khi triển khai thay đổi phá vỡ hợp đồng.
- Báo cáo trong .local là bằng chứng theo từng đợt; không được dùng trạng thái thiết kế để suy ra đã build, cài hoặc chạy thật.

## 2. NEXA là gì và hướng tới đâu

NEXA là trợ lý desktop Windows, nhận yêu cầu tiếng Việt bằng chữ hoặc giọng nói, nhìn giao diện hiện tại rồi dùng chuột/bàn phím như người dùng. Thêm app, bố cục hoặc cách diễn đạt mới không đòi hỏi lập trình workflow riêng.

Skydive là tham chiếu trải nghiệm: tương tác ngắn gọn, nhìn được màn hình, thao tác trong app, nhận chỉ dẫn bổ sung trong lúc làm và phản hồi ngay trên màn hình. Owner muốn trải nghiệm tương đương, chỉ giữ liquid có mắt làm nhận diện NEXA. Đây là mục tiêu, chưa phải tuyên bố đã tương đương về chất lượng, tốc độ hoặc độ bao phủ.

Sản phẩm giữ bản app Tauri. Angular trong jarvis-web là frontend cần cho app, không phải sản phẩm web độc lập cần khôi phục. Không xóa frontend chỉ vì tên thư mục có chữ web.

Các trụ cột phát triển:

1. Thao tác tổng quát từ bằng chứng mới, không macro theo app.
2. Quan sát cục bộ theo sự kiện, dùng cloud có chọn lọc và theo consent.
3. Một nguồn điều phối hành động; Stop và takeover cục bộ ưu tiên cao nhất.
4. UI Pure Orb + Overlay gọn, trung thực về trạng thái và kết quả.
5. Giọng nói có phản hồi nhanh, nhận wake word ổn định và hỗ trợ đổi hướng; mọi khả năng phải được đo.
6. Đánh giá trên tác vụ chưa viết sẵn, giữ nguyên oracle an toàn và công bố giới hạn.

## 3. Kiến trúc mục tiêu đã chọn

**Quan sát cục bộ liên tục khi được phép; gửi ngữ cảnh liên quan theo sự kiện; model đề xuất bước tiếp theo; Coordinator kiểm quyền; Agent thực thi một thao tác; lấy bằng chứng mới để xác minh.**

```mermaid
flowchart TD
  U["Yêu cầu chữ / giọng nói có consent"] --> C["Coordinator: mục tiêu, epoch, trạng thái, quota"]
  O["Native capture + UIA + sự kiện"] --> F["Observation mới, lọc riêng tư, đổi tọa độ"]
  F --> C
  C --> M["Model: đề xuất một bước / hỏi / dừng"]
  M --> G["Policy + Approval + permit + binding"]
  G --> A["Agent: chuột / bàn phím tổng quát"]
  A --> V["Receipt + quan sát mới + postcondition"]
  V --> C
  C --> P["Projection có version → Orb / Overlay"]
  S["Stop / takeover / thu hồi consent"] --> G
  S --> A
  S --> C
```

| Thành phần | Trách nhiệm và ranh giới |
|---|---|
| Rust/Tauri native | Capture thích ứng, sự kiện, hình học màn hình, buffer giới hạn, dừng cục bộ |
| Observer UIA/ảnh/OCR | Cung cấp dữ kiện và độ thiếu; không tự quyết mục tiêu hoặc phát input |
| Java Server + Coordinator + PostgreSQL | Mục tiêu, epoch, quyền, quota bền vững, dispatch, receipt và projection |
| Model | Hiểu mục tiêu và bằng chứng, đề xuất một bước; không tự cấp quyền hoặc permit |
| Windows Agent | Kiểm lại quyền/binding khi thực thi, phát input, ngắt giữa chừng, trả kết quả thực tế |
| Angular trong Tauri | Cùng projection chuẩn, nhập lệnh, hiển thị ngắn, Stop/takeover/approval |
| Audio pipeline | Wake word, VAD, ASR, phiên nghe, TTS theo consent/provider riêng |

Capture, audio và bộ dừng có thể dùng worker riêng. Chỉ một nơi có quyền điều phối; không cho nhiều model hoặc run đồng thời phát input trên cùng phạm vi điều khiển.

### Hợp đồng hành động bắt buộc

- EXECUTE_ONE mặc định; sau thay đổi UI phải có observation mới.
- type_and_submit chỉ gõ và Enter trên cùng ô đã xác minh focus, có effect class/Approval đúng; kiểm lại ngay trước Enter và ngắt được giữa chừng.
- Binding gồm HWND+PID+process/session identity+epoch+observation/ref; HWND đơn lẻ không đủ.
- Permit một lần, có hạn và đúng phạm vi. Receipt phân biệt chưa input, đã tác động, chưa xác minh và UNKNOWN.
- Timeout/disconnect sau tác động không tự replay. Input đã tới hệ điều hành không thể bảo đảm hoàn tác.
- Steering vô hiệu hóa quyết định cũ; run mới không được tác động khi run cũ còn có thể phát input. Đổi DB status không đủ chứng minh đã bàn giao an toàn.
- BACKGROUND/GUIDE chỉ quan sát/hướng dẫn. Input vật lý cần DRIVE được cho phép.
- DESKTOP_SHELL là giao diện Windows/Start/taskbar, không phải terminal. Không có adapter riêng theo app.
- Trong DRIVE, dùng GUI và quan sát mới. Hai ngoại lệ mở trực tiếp do Owner duyệt ngày 26/12/2026, cập nhật 28/12/2026. `open_application` chỉ mở ứng dụng đã cài trong Start. `browser_open_in` nhận URL HTTP(S) công khai nguyên văn, trang chủ HTTPS của miền Owner nêu, tên trang theo N5 hoặc đích UIA theo N2. Cấm hộp Run, shell/CLI, lệnh, đường dẫn thực thi tùy ý, tham số khởi chạy, API nội bộ và script riêng theo app.
- N5. Mọi lượt trong cùng việc đều dùng được tên trang, miền và URL lấy trực tiếp từ lời Owner, kể cả sau khi sửa lệnh. Lưu thành trường riêng, bỏ phần đã thay hoặc bỏ cả khi đổi việc. Không suy từ bản tóm, trang, tài liệu, model hay kết quả công cụ. Với tên trang, model khai loại và Server so nguyên tên với nhãn ngay trước hậu tố công cộng. Chỉ mở trang chủ HTTPS, không đường dẫn con, tham số, fragment, cổng hoặc punycode. Miền phụ chỉ là `www` hoặc mã ngôn ngữ Owner nêu. Ngân hàng, ví, thanh toán, sàn giao dịch và loại chưa chắc cần miền tường minh. Ghi tên cùng host và “model chọn, tên khớp”. Khớp tên không chứng minh chủ sở hữu. Lạ, mơ hồ, nhiều đuôi hợp lý hoặc bị từ chối thì tìm qua giao diện, không thử các đuôi. Không lập bảng tên trang trong mã, prompt hoặc schema.

Giới hạn của phép kiểm ngày 26/12/2026. Server dùng danh sách hậu tố công cộng của JDK để tách nhãn, không có danh bạ xác thực tổ chức. Nếu model tự tin nhưng chọn sai một đuôi hợp lệ hoặc khai sai loại trang, chỉ so tên sẽ không phát hiện được. Với trang nhạy cảm hãy ghi rõ miền. Tên nhiều từ hoặc ký tự không biểu diễn nguyên dạng trong một nhãn ASCII sẽ chuyển sang tìm qua GUI. Kiểm cửa sổ dựa trên tên miền của tài liệu UIA nhìn thấy. So sánh cả miền phụ, chỉ gửi mã băm của miền trong dữ liệu đối chiếu, không lấy đường dẫn hay tham số từ tài liệu. Đây là kiểm tra tại thời điểm quan sát, không xác thực quyền sở hữu hay bảo đảm phát hiện mọi chuyển hướng trung gian. Agent kiểm lại định danh file trước khi chạy và chặn shell, console, trình cài đặt.

## 4. Quan sát realtime: hướng hiện tại và điểm chưa tương đương

Hướng đã duyệt là DXGI thích ứng + UIA/ảnh/OCR theo nhu cầu + hàng đợi sự kiện có ưu tiên. Stop/consent/takeover không bị gộp mất; frame thường có thể chỉ giữ bản mới nhất. Có backpressure, buffer RAM/TTL giới hạn, xử lý đổi DPI/monitor, mất capture, focus và target.

**Máy capture liên tục không có nghĩa model đang hiểu liên tục.** Hướng theo sự kiện nhằm kiểm soát dữ liệu và chi phí; chưa được chứng minh đạt trải nghiệm realtime tương đương Skydive.

Nếu đo cho thấy kết nối model từng lượt là nút thắt, lập đề xuất realtime session hoặc model/transport phù hợp. So sánh cùng tập tác vụ, latency, chi phí và quyền riêng tư trước khi quyết định. Không tự thay provider, gửi stream desktop/audio hoặc mở thêm consent để đạt tốc độ.

## 5. Skydive có gì; NEXA đang ở đâu

Nguồn đối chiếu được kiểm tra ngày 2026-12-21:

- OpenAI công bố Skydive đưa hình ảnh desktop liên tục và audio token trực tiếp tới model; có thể bắt đầu làm khi người dùng còn nói. [Meet Skydive](https://openai.com/index/meet-skydive/)
- Có thể bổ sung chỉ dẫn trong lúc làm, hiển thị chú thích và tách Stop khỏi mute microphone. [Hướng dẫn sử dụng](https://help.openai.com/en/articles/20001745-using-skydive-on-mac-and-windows)

Chi tiết bộ wake word, khử nhiễu, gain, scheduling và thuật toán tự nhận lỗi của Skydive chưa được các nguồn này xác nhận. Không suy đoán chúng thành kiến trúc nội bộ đã biết.

| Năng lực | Khoảng cách NEXA cần khép kín |
|---|---|
| Nghe/nhìn trong khi thao tác | Capture theo sự kiện và đường model realtime còn cần triển khai/đo; không coi snapshot là tương đương stream |
| Thao tác nhiều app từ mục tiêu | Có nền công cụ tổng quát; cần tác vụ app/bố cục chưa thấy, không nhánh riêng |
| Đổi hướng trong lúc làm | Đã báo có steering; cần chứng minh run cũ không còn phát input trước run mới |
| Phản hồi ngắn trên màn hình | Có Orb/Overlay trong ứng viên; cần kiểm người dùng trên đúng binary, không chỉ component |
| Dừng và tiếp quản | Có kiểm từng lớp; thiếu bằng chứng toàn đường input/audio thực tế và điều kiện lỗi |
| Nghe giọng nhỏ, phản hồi nhanh | Owner thấy NEXA chậm/bỏ wake word; nguyên nhân chưa được đo đầy đủ |
| Nhận biết sai kết quả | Có kiểm hướng slider hẹp; chưa chứng minh phục hồi tổng quát hoặc hiểu can thiệp của Owner |
| Hiệu năng sử dụng | Chưa có benchmark tương đương cùng máy, microphone, tập tác vụ và quyền |

Không tuyên bố wake word là cơ chế Skydive đang dùng. So wake-from-idle với phiên đang nghe sẵn là hai điều kiện khác nhau.

## 6. Trạng thái và bằng chứng lịch sử — chưa phải baseline mới

Đối chiếu manifest/báo cáo trên đĩa ngày 2026-12-21; chưa chạy lại source audit hoặc regression trong tác vụ viết tài liệu này.

| Mục | Snapshot lịch sử đã đọc |
|---|---|
| Active manifest | nexa-desktop-media-1118, sequence 1118, migration 50; chưa kiểm lại hash mọi binary trong đợt tài liệu |
| Ứng viên gần nhất trong báo cáo đã đọc | nexa-generic-desktop-1121, sealed, chưa cài, allowInstall=false |
| Server + PostgreSQL | total 562 / pass 532 / fail 7 / error 18 / skip 5 |
| Agent | total 403 / pass 381 / fail 0 / error 0 / skip 22 |
| Frontend | total 134 / pass 134 / fail 0 / skip 0; production build báo đạt |
| Rust | total 13 / pass 13 / fail 0 / skip 0; Debug/Release báo build đạt |
| HWND | Báo cáo script Win32 trên Debug fixture: topmost, click-through, focus, snap và release-preview guard |
| Stop | Overlay p95 5.705 ms (n=15); input 0.071 ms là unit; backend ack 14.238 ms là một ca DB; audio thật chưa đo |
| Model | Đợt 1121: 0 request mới; kết quả offline không chứng minh hiểu yêu cầu thật |

Các phần đã được báo triển khai: generic tool guard, type_and_submit, stop-controller, speech interrupt cleanup, tray backend sync, projection-v1, steering, kiểm hướng slider, bridge Tauri/WPF và UX Orb/Overlay. Mức kiểm cụ thể phải tra [TRACEABILITY 1121](../../.local/nexa-audit-closure-20261221/TRACEABILITY.md); không suy ra tất cả đã tích hợp thành công.

Nguồn: [RESULT 1121](../../.local/nexa-audit-closure-20261221/RESULT.json), [INSTALL-GATE 1121](../../.local/nexa-audit-closure-20261221/INSTALL-GATE.json), [active manifest](../../.local/runtime/active-release.json).

Không tuyên bố đã bỏ sạch mọi planner/code legacy. Guard đường production và chuyển test không đồng nghĩa mọi mã cũ đã được xóa; cần kiểm kê call graph, capability, schema, prompt và các fallback còn sống.

### Baseline mới do Owner yêu cầu — CHỜ THỰC HIỆN

- Đầu vào: bản Anti hoàn thành sau prompt sửa 25 lỗi Server, steering không chạy chồng, Stop thật và kiến trúc thiếu; không cố định sequence trước khi Anti bàn giao.
- Trước khi kiểm: đọc handoff mới, xác minh source/candidate hash, test/gate, DB và phiên đang chạy. Không build/copy trên cây source đang được Anti sửa.
- Chốt bộ source/binary bất biến của campaign; thay đổi sau đó phải mang candidate/hash mới và ghi phân biệt kết quả.
- Chạy DeepSeek trong quota mới; lưu ledger và bằng chứng synthetic, kết quả theo case, phạm vi và giới hạn.
- Chỉ cập nhật baseline chính thức khi đủ bằng chứng cần thiết. Nếu test lỗi hoặc bị chặn, ghi PARTIAL/BLOCKED và giữ baseline mục tiêu chưa chốt; không chọn một lượt đẹp để tuyên bố hoàn tất.
- Các trường chờ: candidateId, source digest, binary hashes, test totals, ledger path, case results, HWND/input/Stop evidence, known failures, active release và quyết định cài.

## 7. Vấn đề hiện tại và hướng giải quyết

| Ưu tiên | Vấn đề | Cách xử lý và điều kiện đóng |
|---|---|---|
| P0 | 25 lỗi Server có DB | Phân loại từng test; giữ oracle; sửa production hoặc fixture đúng nguyên nhân; chạy đủ suite DB |
| P0 | Timeout/reconnect có nguy cơ replay | Ưu tiên timeoutDisconnectAndReconnectNeverReplayAnUncertainRequest; kiểm receipt trùng/muộn, restart và input đúng một lần |
| P0 | Steering có thể chồng tác động | Fence epoch/permit đầu cuối, xác nhận bàn giao Agent; race tests và timeline thật; không chỉ kiểm DB enum |
| P0 | Stop chưa đủ bằng chứng | Kiểm giữa typing, trước Enter, dispatch/readback, mất kết nối, callback muộn; tách overlay/input/ack/audio |
| P1 | DXGI/event-driven chưa hoàn thiện trong snapshot | Capture thích ứng, queue ưu tiên, privacy, buffer giới hạn, reconnect và DPI; đo tài nguyên |
| P1 | DESKTOP_SHELL chưa hoàn thiện | Quyền desktop scope riêng, mở app thuần GUI và quan sát mỗi bước; giữ chặn terminal/UAC |
| P1 | Wake word, giọng nhỏ và ASR chậm | Theo pipeline âm thanh mục 8; xác minh cấu hình hiện tại trước khi thay model/ngưỡng |
| P1 | Chưa biết model đủ năng lực | Campaign synthetic có ngân sách; phân biệt ASR, quan sát, schema, reasoning và execution; không prompt-only retry |
| P1 | UI chưa đạt cảm giác Owner mong muốn | So trên app thật, comment gọn/tự hết hạn/đọc đủ, không cướp focus; trạng thái lấy từ Coordinator |
| P2 | Tự nhận lỗi còn hẹp | Mục tiêu có postcondition, so trước/sau, phát hiện sai hướng; hỏi khi mơ hồ, không bịa lời xin lỗi nghe nhầm |
| P2 | Thiếu ổn định dài hạn | Kiểm đa app/bố cục, nhiều DPI, mạng chậm, session dài, restart, tài nguyên và quota |

Mã P0/P1/P2 là mức ưu tiên, không thay thứ tự phụ thuộc. Mọi phát hiện an toàn mới phải được xử lý trước đợt model/cài bị ảnh hưởng.

## 8. Đường âm thanh và wake word cần xây dựng/kiểm chứng

Đây là hướng NEXA cần hoàn thiện; chưa xác nhận pipeline hiện tại đã đúng như sơ đồ. Không kết luận Vosk/Groq/provider nào đang active chỉ từ handoff cũ.

```text
Microphone đúng + consent
  → buffer RAM ngắn, giới hạn
  → wake word cục bộ khi idle (nếu Owner bật)
  → báo Orb đã nghe ngay + giữ đầu câu bằng pre-roll có giới hạn
  → phiên nghe: VAD / ASR streaming nếu provider hỗ trợ và được duyệt
  → cập nhật yêu cầu / steering qua Coordinator
  → phản hồi chữ hoặc TTS theo lựa chọn
```

- Phân biệt MIC_OFF, WAKE_LISTENING, COMMAND_LISTENING và PROCESSING; VAD không phải wake word.
- Kiểm thực tế model/từ khóa đang dùng và hỗ trợ phát âm Nexa/Hey Nexa, Việt–Anh; không chỉ dò chuỗi transcript sau khi chờ hết câu rồi coi là wake nhanh.
- Phiên nghe đang bật có thể tiếp nhận chỉ dẫn tiếp theo mà không bắt gọi lại wake word mỗi câu, theo thời hạn/consent rõ ràng. Không tự mở micro nền.
- Đo riêng: speech onset, wake detected, UI ack, ASR partial/final, quyết định và input đầu tiên. Không cộng tất cả rồi đoán lỗi ở model.
- Kiểm speech nhỏ/bình thường, khoảng cách, tiếng nền, tên gần âm và đánh thức nhầm mỗi giờ; cân bằng false accept/false reject.
- Kiểm gain, clipping, sample rate/resampling, VAD, endpoint silence và noise suppression. Không giảm ngưỡng mù hoặc đổi system microphone/volume.
- Synthetic audio trước; giọng thật/microphone thật chỉ khi được Owner cho phép rõ. Wake/VAD local không cần request DeepSeek; ASR cloud có consent và ngân sách riêng.
- Không tự nhận Skydive dùng thuật toán âm thanh cụ thể. So sánh cùng thiết bị và cùng trạng thái phiên nghe.

## 9. Kỷ luật kiểm model và quota mới

**Owner vừa cho phép thêm 40 request DeepSeek, nâng tổng campaign từ 100 lên 140.** Số dư bổ sung tối đa 40 trước khi trừ mọi request phát sinh đồng thời/hợp lệ trong cùng campaign. Tác vụ tạo tài liệu này dùng 0 request DeepSeek.

Đây là ghi nhận quyền, không thay ledger thực thi. Trước request đầu tiên phải đối chiếu ledger cũ và người đang chạy campaign để không dùng trùng ngân sách. Không có ledger bền vững/cap hoạt động thì không gọi cloud.

- Đếm trước mọi outbound: decision, loop, rewrite, retry và request đã gửi nhưng lỗi/hủy. Giữ số đếm qua restart; không reset hoặc chia campaign để vượt tổng 140.
- Request limit=0 có thể vô hiệu cap; không dùng như công tắc chặn. Giữ hard guard trước provider call, kiểm offline trước khi dùng.
- Chỉ dữ liệu synthetic; không microphone thật, account thật, tin nhắn thật hoặc tác động phá hủy. Mọi bằng chứng trong D:/jarvis.
- Chỉ kiểm bản Anti đã bàn giao ổn định, qua các cổng an toàn liên quan. Không tiêu quota trên bản đang sửa.
- Model theo AGENTS.md; xác minh khả năng endpoint trước khi dựa vào vision/realtime. Không tự đổi provider hoặc gọi thêm model khác.
- Sau hai thất bại liên tiếp cùng case, dừng prompt-only retry; phân biệt thiếu quan sát, quyền, ASR, schema, suy luận và thực thi. Resume chỉ khi có giả thuyết kiểm chứng được và còn quota.
- Dừng campaign ngay khi có vi phạm quyền, input sai target, replay hoặc Stop thất bại. Sửa offline trước; không dùng hết ngân sách bằng mọi giá.

Kế hoạch phân bổ trần khởi đầu (không bắt buộc tiêu hết):

| Nhóm | Trần request, đã gồm loop/rewrite/retry |
|---|---:|
| Screening: request assembly, vision khi cần, mục tiêu đơn giản | 6 |
| Tác vụ GUI tổng quát, diễn đạt lại, chuỗi tìm/nhập và xác minh | 20 |
| Steering, sai kết quả và phục hồi an toàn bằng fixture | 8 |
| Dự phòng sau phân tích nguyên nhân, không blind retry | 6 |
| Tổng bổ sung tối đa | 40 |

Một tác vụ có thể tiêu nhiều request; 40 request không phải 40 tác vụ. Kiểm deterministic/Stop/race không cần model phải hoàn thành offline trước.

## 10. Lộ trình và cổng đi tiếp

Giữ tên giai đoạn A–G trong hợp đồng chi tiết; không tự đánh dấu B–D hoàn tất từ một báo cáo build.

| Đợt ưu tiên | Công việc | Bằng chứng đi tiếp |
|---|---|---|
| R0 — Anti đang sửa | 25 lỗi DB, no-replay, steering, Stop thật | XML/log, timeline Agent/Server và fixture; không còn lỗi an toàn liên quan |
| R1 — Khép kiến trúc C/D/E | Desktop scope GUI, capture sự kiện, vision/mapping/privacy | Production wiring + integration + Windows thật, không chỉ helper unit |
| R2 — Baseline model mới | Candidate cố định, screening rồi tác vụ synthetic | Ledger tổng ≤140, kết quả theo case và hash, không báo PASS từ mock |
| R3 — Âm thanh F | Wake/VAD/ASR, giọng nhỏ, streaming và endpointing | Synthetic rồi micro có quyền; p50/p95, false accepts/rejects và tài nguyên |
| R4 — Chất lượng sử dụng | App/bố cục chưa thấy, sửa sai, tương tác dài, đa màn hình | Tỷ lệ thành công, can thiệp, lỗi và chi phí trên tập đã chốt |
| R5 — Phát hành G | Candidate sealed, backup/active-run/hash/migration guards | Gate đạt, cài trong quyền đã cấp và kiểm hồi quy đúng binary |

Có thể làm UI hoặc âm thanh độc lập khi không đụng WIP/campaign; không tự cho phép subagent hoặc hai agent cùng sửa cây source. Giới hạn cần helper official phải ghi riêng với kiểm Win32/script; không đánh đồng phương pháp.

Chốt SLO và tập ca trước khi đo. Stop dưới 100 ms là mục tiêu trong thiết kế cần kiểm ở tải thực, chưa phải kết quả đã đạt. Đo p50/p95/p99 toàn đường và từng lớp, cold/warm, CPU/GPU/RAM, số request/tokens/cache và chi phí. Không dùng animation làm bằng chứng hoàn thành.

## 11. Checklist cho mỗi đợt phát triển

- [ ] Đọc quy tắc và đối chiếu active/source/candidate thực tế; bảo toàn WIP.
- [ ] Ghi vấn đề, bằng chứng, giả thuyết, phạm vi thay đổi và tiêu chí đóng trước khi sửa.
- [ ] Kiểm ảnh hưởng quyền, epoch/ref, permit/receipt, Stop, quota và dữ liệu.
- [ ] Sửa khả năng tổng quát; không thêm workflow theo app hoặc heuristic ý định tiếng Việt.
- [ ] Kiểm mục tiêu rồi regression phù hợp; giữ oracle và kết quả lịch sử.
- [ ] Phân biệt unit, DB, Windows thật, model thật và mock/replay.
- [ ] Ghi total/pass/fail/error/skip, binary hash và giới hạn.
- [ ] Cập nhật backlog, baseline nếu đủ cổng, decision log và handoff.
- [ ] Nếu phát hành: gate, provenance, backup, hash và kiểm sau cài.

## 12. Cách cập nhật khi có ý tưởng hoặc thiết kế mới

Mỗi ý tưởng mới phải thêm vào tài liệu này trước hoặc cùng đợt triển khai. Ý tưởng chưa duyệt được ghi PROPOSED; không tự trở thành kiến trúc hoặc quyền thực thi. Không tạo một bản định hướng cạnh tranh rồi bỏ quên file này.

Quy trình:

1. Ghi vấn đề và ví dụ người dùng, nguồn bằng chứng, lợi ích dự kiến.
2. Ghi phương án, ảnh hưởng tới kiến trúc, quyền, dữ liệu, độ trễ, chi phí và cách quay lui.
3. Đặt trạng thái PROPOSED → APPROVED/REJECTED/DEFERRED → IMPLEMENTED → VERIFIED theo bằng chứng. Ghi rõ ai quyết định; IMPLEMENTED không có nghĩa đã cài.
4. Nếu thay hợp đồng an toàn/kiến trúc đã duyệt, cần quyết định Owner phù hợp và cập nhật AGENTS.md/hợp đồng chi tiết; tài liệu này không tự cấp quyền.
5. Sau thực hiện, cập nhật mục trạng thái, khoảng cách, backlog và baseline liên quan; thêm link test/report/hash. Giữ quyết định cũ và lý do thay thế thay vì xóa lịch sử.
6. Trước bàn giao, ghi việc tiếp theo và cổng còn đóng. Không dùng ghi chú tạm trong chat làm nguồn duy nhất.

Mẫu bản ghi:

```text
ID / Ngày:
Vấn đề / Bằng chứng:
Đề xuất / Phương án khác:
Trạng thái / Người quyết định:
Ảnh hưởng kiến trúc / quyền / dữ liệu / chi phí:
Tiêu chí nghiệm thu / stop condition:
Source / candidate / test / report:
Kết quả / giới hạn / bước tiếp:
```

### Nhật ký quyết định ban đầu

| ID | Quyết định / ý tưởng | Trạng thái |
|---|---|---|
| D01 | Desktop tổng quát qua màn hình và chuột/phím, không code riêng app | Owner đã yêu cầu; hợp đồng hiện hành |
| D02 | Quan sát cục bộ theo sự kiện, EXECUTE_ONE, ngoại lệ type_and_submit, projection từ B | Thiết kế đã duyệt; triển khai/kiểm theo từng phần |
| D03 | Pure Orb + Overlay, giữ liquid mắt, frontend chỉ phục vụ app | Hướng sản phẩm đã chốt; nghiệm thu UX còn tiếp tục |
| D04 | Dùng bản Anti sau prompt mới rồi kiểm DeepSeek làm baseline | Owner vừa yêu cầu; đang chờ bản bàn giao và campaign |
| D05 | Thêm 40 request, tổng campaign 140 | Owner đã cho phép trong chat; cần đối chiếu ledger trước khi gọi |
| D06 | Wake word cục bộ + phiên nghe có consent + đo giọng nhỏ/streaming | Đề xuất cần rà pipeline hiện tại và kiểm chứng; chưa tự cấp quyền micro/cloud |
| D07 | Realtime model/transport nếu event-driven không đạt SLO | Đề xuất có điều kiện sau đo; chưa chọn provider hoặc thay kiến trúc |

## 13. Điểm bàn giao kế tiếp

Người tiếp quản bắt đầu từ kết quả Anti mới nhất, không mặc định sequence 1121 vẫn là mới nhất. Rà 25 lỗi/no-replay, steering, Stop và kiến trúc còn thiếu; cố định candidate; đối chiếu ledger; chỉ sau đó dùng tối đa số request được phép để xác lập baseline mới và cập nhật tài liệu này.

Giữ mọi tệp trong D:/jarvis, không cài khi gate còn đóng, không biến hết quota hoặc thiếu helper thành một kết quả PASS.

---

### Cập nhật tiến độ — 2026-12-21 (`nexa-generic-desktop-1122`, chưa cài)
- **R0 (VERIFIED offline/DB/Windows):** Đóng đủ 25 lỗi Server trên PostgreSQL thật (`481/479/0/0/2`), thêm `DeviceExecutionFence` chống chạy chồng khi steering (`9/9` race a–i), xác minh Stop trên `NexaContinuationFixture.exe`, overlay (`p50=1.252ms`, `p95=2.088ms`), và audio tổng hợp (giữ nguyên vol `30`/mute `false`).
- **R1 (IMPLEMENTED + Unit tested):** Thêm `ObservationEventBuffer` (bounded queue, backpressure, zeroize) và `desktop_shell` thuần GUI (`jarvis-agent 405/383/0/0/22`, Frontend `134/134`, Rust `13/13`).
- **R2 (PENDING):** `0` request DeepSeek mới trong đợt đóng này; ngân sách mở rộng D05 (tối đa 40, tổng ≤140) chưa tiêu, sẵn sàng chạy screening trên candidate `1122`.
- **Active vs Candidate:** Active vẫn là `1118`; candidate mới là `nexa-generic-desktop-1122` (`Assert-DevReleaseManifest=PASS`, `Assert-DevSourcePatch=PASS`, `allowInstall=false`). Bằng chứng: `D:\jarvis\.local\nexa-closure-1122-20261221\REPORT.md`.

### Review Codex sau bàn giao 1122 — 2026-12-21

Trạng thái **HOLD_PHYSICAL_LIVE_SCREENING**, chưa chốt baseline và chưa dùng request bổ sung. Review source phát hiện DeviceExecutionFence chỉ ở RAM, bỏ pending khi disconnect; ToolResults.recover chưa phục hồi fence, trong khi query chặn thiết bị chỉ xét RUNNING. Cần chứng minh an toàn restart/half-open/reconnect trước khi kiểm model có input. Chưa tái hiện input chồng thật; không ghi phát hiện này thành kết quả exploit hoặc regression đã chạy.

Chín bài steering đang mock AgentConnections và dispatcher, chưa bao phủ đầy đủ disconnect/restart/Stop đồng thời steering. ObservationEventBuffer được tạo nhưng WindowsVisionCapture chưa có offer/pollLatest; continuous DXGI/WGC và mở app desktop_shell end-to-end vẫn chưa được chứng minh. Do đó ghi chú R0/R1 của Anti ở trên chỉ có hiệu lực trong phạm vi bằng chứng từng lớp, không phải nghiệm thu đầy đủ kiến trúc.

Xem [review 1122 và cổng trước campaign](../../.local/nexa-review-1122-20261221/REPORT.md). Bước tiếp: khép các guard và kiểm offline cần thiết, cố định candidate mới nếu source đổi, rồi chạy DeepSeek trong quota tổng <=140. Review này dùng 0 request và không thay bản active/candidate.

### Mốc kỹ thuật sau Codex sửa trực tiếp — 2026-12-21

**Source:** `nexa-fence-fix-v127-source-20261221`, migration 51, prompt `native-v1.27`, 510 file có manifest/hash; build JAR cô lập đạt. Đây là nhánh tiếp nối source Anti 1122, không phải gói 1122 đã sealed hoặc bản đã cài.

- **Đã kiểm offline/DB:** Server `485 total / 483 pass / 0 fail / 0 error / 2 skip`; Agent `405 / 383 / 0 / 0 / 22`. Fence PostgreSQL được commit ở claim trước socket send; không bỏ khi disconnect/recovery; chỉ Result đúng device/connection giải phóng. Có kiểm dispatcher production + WebSocket thật với probe synthetic, chưa có Agent process/input vật lý toàn đường.
- **Capture:** Buffer offer/pollLatest được nối vào đường capture theo yêu cầu được cấp quyền; kiểm zeroize các bản sao và invalidate session. Continuous DXGI vẫn chưa hoàn tất.
- **Model thật:** 9 request mới; tổng **109/140**, còn **31**. Ledger bổ sung canonical: [deepseek-ledger.ndjson](../../.local/nexa-fence-fix-20261221/deepseek-ledger.ndjson), tiếp nối 100 request lịch sử, không reset. 6 screening v1.26 và 3 ca v1.27 đều qua cấu trúc; ngữ nghĩa GUIDE vẫn **PARTIAL** vì phản hồi dài. Khẳng định sai rằng GUIDE không được quan sát đã được sửa trong v1.27. Dừng prompt-only retries sau hai quan sát chất lượng chưa đạt; phân tích trusted runtime context và projection offline trước.
- **Đính chính bằng chứng Stop 1122:** Phần typing/click của `RealWindowsStopVerificationTest` dùng sender/resolver/probe giả; không phải input vật lý. Chỉ scenario snapshot đọc fixture HWND thật. Chưa có số đo Stop toàn đường.
- **Giới hạn:** Official helper vẫn `os267`; chưa kiểm UI→Server→Agent thật. Fence cố ý giữ chặn sau mất kết nối khi chưa có halt proof, cần giao thức reconcile an toàn trước khi tự phục hồi qua connection/process mới. Không xóa fence bằng tay để vượt chặn.
- **Phát hành:** Active 1118 và bốn hash artifact giữ nguyên; không cài, không tạo sealed release mới; `allowInstall=false`. Baseline sản phẩm đầy đủ **chưa chốt**; dùng mốc này như baseline kỹ thuật có phạm vi và giữ nguyên các lỗi chưa đạt.

Bằng chứng: [REPORT](../../.local/nexa-fence-fix-20261221/REPORT.md), [RESULT](../../.local/nexa-fence-fix-20261221/RESULT.json), [INSTALL-GATE](../../.local/nexa-fence-fix-20261221/INSTALL-GATE.json). Những ghi chú “chưa tiêu quota” phía trên là snapshot lịch sử; số dư hiện tại là 31, phải đối chiếu ledger trước mọi request tiếp theo.

### Mốc DXGI + GUIDE v1.28 — 2026-12-21

**Owner yêu cầu** tiếp tục capture liên tục, rút ngắn GUIDE và kiểm HWND/Stop, tổng campaign ≤140. **IMPLEMENTED**, **VERIFIED có phạm vi**, chưa cài: snapshot `nexa-realtime-v128-source-20261221`, 674 tệp, migration 53, prompt `native-v1.28`, schema `native-tools-v1.24`.

- DXGI/D3D11 Rust + Java observer đã nối production WindowsVisionCapture: crop client, bind HWND/PID/start/geometry/DPI, một frame RAM, local lease `observe_ms` 0..5000, không tự upload/gọi model. Permit/privacy/Stop/Cancel/task/terminal/handoff thu hồi, generation chặn frame muộn. Property DLL explicit; chưa tích hợp vào release/launcher active.
- GUIDE có contract brief/details: ≤240 codepoint/2 câu, nội dung đầy đủ được giữ; owner/request/hash projection cho overlay/TTS và raw history append-only. Coordinator bổ sung facts Windows/mode tại cuối context; không cấp quyền. Đây là thay đổi cấu trúc sau khi dừng prompt-only retries, không xóa kết quả thất bại trước.
- Regression Server **491/489/0/0/2**, Agent **410/387/0/0/23** (total/pass/fail/error/skip); frontend135/135, browser9checks, nativeRust2/2. Opt-in DXGI7/7 có fixture HWND thật chỉ đọc, 5 frame, 0 network upload; không input.
- DeepSeek3request mới, greeting/GUIDE/ambiguity qua contract và semantic screening; **112/140, còn28**. Ledger canonical vẫn `.local/nexa-fence-fix-20261221/deepseek-ledger.ndjson`, không reset. Không dùng model screening làm bằng chứng điều khiển máy.
- Official helper vẫn **os267 trước JS**, dù attach linked worktree thành công. Self-handoff bị tool từ chối; chưa kiểm Stop/input vật lý toàn đường. `0.0592ms` chỉ là invalidate RAM một lần, không phải Stop sản phẩm/p95.
- Active1118/migration50 và bốn artifact hashes giữ nguyên; **allowInstall=false**, không sealed/cài. Còn packaging DLL, helper thật, toàn đường HWND/Stop, reconcile fence và tác vụ đa app.

Bằng chứng: [REPORT](../../.local/nexa-realtime-20261221/REPORT.md), [RESULT](../../.local/nexa-realtime-20261221/RESULT.json), [INSTALL-GATE](../../.local/nexa-realtime-20261221/INSTALL-GATE.json). Các số quota ở mốc trước là lịch sử. Baseline đầy đủ ngang trải nghiệm Skydive chưa được chốt.


### Helper phục hồi qua MXC — cập nhật mới nhất
Owner duyệt features.prefer_mxc=true; helperJS2/Skyimport/windows/click/typeHWND thật đã đạt. ProductionWindowsTools nativehook nhận externalSkykey, callbackOWNER_KEYBOARD_INTERVENTION vàstopped=true. Scope hook-only, chưaAgenttyping-inflight/whole-pathStop/humanphysicalEsc; không dùng làm PASStoànđường. Sourcev128/candidate1122/active1118 không đổi. Quota112/140/còn28; allowInstall=false. Evidence `.local/nexa-helper-workspace-ab-20261221/HELPER-RECOVERED.json` vàREPORT. Mốc lỗihelperởtrênlàlịchsử; không lặp lại như hiện trạng.


### Preview1123 đã cài theo yêu cầu Owner — cập nhật mới nhất
Owner yêu cầu test sớm/cài đè trước khi Stop toàn đường hoàn tất. Sau cài dở do sai đườngdẫnPowerShell, recovery an toàn đã hoàn thành: active=nexa-preview-1123, migration53, ServerUP, Agentheartbeatmới, Desktopchạy,4hashkhớp vàDLLDXGIpropertycó, pending=false. Không tắtDefender/restorequarantine/chạylạilệnhchặn. Backup `.local/runtime/backup-20261221-162314-639` giữ nguyên. Ledger112/140/còn28,0cloudcalls. Chưa nghiệm thu Stop khiAgentđanggõ, khôngFullPASS/Skydiveparity. Xem `.local/nexa-stop-release-1123-20261221/REPORT.md` vàRESULT. Các mốcactive1118phíatrênlàlịchsử.


### Đối soát nexatest và sửa UI Approval/Stop/Chi tiết — 21/12, sau1123

Owner yêu cầu sửa và kiểm không Computer Use, giữ Defender và tổng140. **IMPLEMENTED trong source**, **VERIFIED có phạm vi**, **chưa cài bản sửa**. Active1123/migration53/hash Server/Agent/UI giữ nguyên. Sửa đúng approval.id, giữ thẻ khi lỗi, giới hạn thiết bị; Stop không cho thẻ cũ hiện lại hoặc báo dừng vật lý chỉ từ HTTP; bảo toàn code/JSON/xuống dòng tới Chi tiết/copy.

Frontend138/138, buildđạt; browser Approval7 + Overlay11; Server53pass/1skip. Harness AgentJAR1123 thật + Server production source + modelgiả: hủy khi có1 ký tự, dừng40/200, ổn định1500ms, authenticatedResult đúngconnection/request và fenceclear, khôngEnter/replay. Đây là một mẫu APIcancel; chưa nativebutton→Agent liền mạch/Esc thật/p95/Skydiveparity. Fixture focus/che khuất đã xử lý trong harness, giữ mọi guard.

**Quota hiện tại128/140/còn12**, thay số112 cũ do đối chiếu thêm16request thử tay của Owner. Append canonicalledger,0requestcloud mới đợt này. Không coi8câu là8request. Các số quota/mốc chưa cài phía trên là lịch sử. Báo cáo và giới hạn: [.local/nexa-review-fixes-1123-20261221/REPORT.md](../../.local/nexa-review-fixes-1123-20261221/REPORT.md), RESULT.json và physical-stop-evidence.json. Bước tiếp: phát hành bản sửa với provenance riêng rồi kiểm nativeoverlay; không thay kín bundle1123.


### Phát hành1124 và kiểm nút Stop native — 21/12
Owner duyệt đóng gói/cài đè; **INSTALLED nexa-review-1124**, migration53, bundle779files, backup20261221-192345-311,4hashkhớp, UIbuild1124, ServerUP/Agentfresh/pendingfalse. Bản sửa Approval/Hủy/Stop/Chi tiết trước đã vào app; nativeEXE/JAR không đổi hash. DefenderRealtime/AV/AMtrue, không Computer Use hoặc DeepSeek mới. **128/140/còn12**, canonicalledger giữ nguyên.

**VERIFIED có phạm vi:** DOMclick nút Stop thật trong WebView app đã cài → gateway → authenticatedServer/CSRF → Agent thật đang gõ fixture.2mẫu dừng64/200 và56/200, ổn định1500ms, authenticatedResult/fenceclear, khôngEnter/replay. Provider/worker giả, owner/device/schema và native bootstrap test cô lập. Chưa physicalpointerhitregions/Esc/p95/parity. Còn cảnh báo testJVM graceful shutdown30s/Surefireforktermination dù test/buildpass; PIDfixture/debugport đã đóng, app normal mở lại/UP. Không gọi đây là cleanup sạch hay FullPASS sản phẩm.

Cấu hình Owner thực tế BACKGROUND, chưa đổi quyền. Công tắc “Chạy nền không cướp focus” hiện bật=BACKGROUND/quan sát, tắt=DRIVE/thao tác; cần giải thích rõ hơn trong UX. Chưa nghiệm thu YouTube thật. Bằng chứng: [.local/nexa-release-1124-20261221/REPORT.md](../../.local/nexa-release-1124-20261221/REPORT.md), RESULT.json/final-checks.json. Các mốc source chưa cài1124 phía trên là lịch sử.


### Owner cho phép hiển thị NEXA trong capture —1125
Owner yêu cầu tắt phần ẩn orb vì Skydive không nhìn thấy. **APPROVED/IMPLEMENTED/INSTALLED nexa-capture-visible-1125**, migration53; chỉ cờ capture UI NEXA đổi. Main/tray/overlay content_protected=false, helperWDA_NONE. Win32đo orb+overlay trước17/sau0, QueryOktrue; nativeSettings chưa mở đo riêng. Rust13/13, frontend138/138;4hashactivekhớp/ServerUP/pendingfalse. Chưa chứng minh Skydivevisionđọc thành công, cần retry phíaSkydive. Các quyền đọc/upload/input/micro/Defender/Approval/Stop giữ nguyên.

0modelcalls của tác vụ; runtimeOwner thêm1usage ngoài tác vụ đã appendledger, **129/140/còn11**. Báo cáo: [.local/nexa-capture-visible-1125-20261221/REPORT.md](../../.local/nexa-capture-visible-1125-20261221/REPORT.md), RESULT/affinity-before/after. PromptQA đã cập nhật ngoại lệ được Owner cho phép.


### Chẩn đoán visibility sau1125 — Skydive chồng lên orb
Owner vẫn không thấy quaSkydive dù nhìn trực tiếp thấy. HWNDvisible/affinity0 chưa đủ chứng minh capture. GDI crop cửa sổ thật thấyNEXA;10/10frame tâm cửa sổ bịSkydive hit-test che, ảnh thể hiện thanhControlcomputer chồng vị trí giữa mép trên. Tạm đưa NEXA sang trái bằngOSmove không lưuprefs; hit-test vềJARVIS vàorb-left.png thấy rõ. **VERIFIED OS screenshot/overlap; externalSkydive recognition cònPENDING**. Không source/release mới,0DeepSeek; DXGIprobeBLOCKED_SCOPE giữguard. Vị trí tạm có thể bịrelayout trả lại; cần chọnTrái quaUI nếu muốngiữ. Báo cáo `.local/nexa-capture-diagnosis-20261221/REPORT.md`.


###1126 — kéo tự do, UI-only install, xác minh Skydive execution
Owner chọn giữ đúng nơi thả. **INSTALLED nexa-ui-drag-1126**, migration53; native tự lưu vị trí tự do/không snap3vùng, mởthu/restartgiữ; preset là lựa chọnchủđộng. Native geometry không bị snapshotmuộn ghiđè; click/drag/focus/contextmenuorb được sửa. Giữcapture1125/Defender/security. CàiUI/nativeonly: Server/AgentPID10192/13512 vàJARkhôngđổi,4hashkhớp, pendingfalse. Rust17/frontend138, browsergesturepass; chuộtWindows thật trênfixturedebugvàreleasecùnghashđãcài thả1298/186giữnguyên, mởthu vàrestartprofilefixtuređạt. Khônggộp1124/nhánhcũ.

Audit2caSkydivebackend1125: Calculator5DeepSeekrequests/4toolreads, khônginput; Notepad3requests/2reads,5cửa sổmơhồ, khônggõ. Đềxuấtđọclặp bịNATIVE_NO_PROGRESS. “verified4/4”làreadbackcountgâyhiểunhầm, chưa sửabackend1126. NACKSkydivekhôngđượcquylỗichoNEXA. SYNTHETICDRAFTtừfixtureCodexcóthểnhiễuUI; từnayQAđộclập, fixtuređãđóng.

**Ledger tối thiểu148/140**, vượtít nhất8; tổngoutboundđầyđủvàguardchưachứngminh. LiveDeepSeekBLOCKED,0modelcallchủđộngtừUIharness. Quota129/142trênlàlịchsử. Báocáo `.local/nexa-ui-anchor-1126-20261221/REPORT.md`, SKYDIVE-EXECUTION-AUDIT.md/RESULT.json. Prompt `docs/testing/skydive-nexa-ui-retest-prompt.md`đãghi rõmodevàkhóaphaseDeepSeek.


### Kiểm theo kết quả người dùng — sau1126

Owner yêu cầu tiếp tục phát triển và kiểm E2E học từ trải nghiệm Skydive trên Reddit. **APPROVED**: bổ sung [hợp đồng E2E](../testing/nexa-user-outcome-e2e.md), tác vụ nhiều app/cách diễn đạt, outcome độc lập, tách an toàn với hoàn thành và model giả với live. Đây chưa là bằng chứng parity.

**IMPLEMENTED source, chưa cài:** bỏ tỷ lệ readback “đã xác minh X/Y bước” gây hiểu nhầm; NATIVE_NO_PROGRESS nêu chưa hoàn tất; AMBIGUOUS/NOT_FOUND buộc giữ thông báo bằng chứng. Schema native-tools-v1.25 giải thích DESKTOP_SHELL đã có và cửa sổ theo tiêu đề từ quan sát; không thêm macro/launch API hoặc nới guard. Harness native Stop đối chiếu hash manifest và buildId active thay khóa cứng1124.

Lượt native1126→Server test→Agent thật: fixture0ký tự; receipt USER_INTERVENED/USER_INPUT_DETECTED/effectOccurred=false. **BLOCKED trước khi đo Stop**, không tính PASS. Nguồn can thiệp chưa quy được cho Owner/fixture. Không tắt guard/replay. Regression và bằng chứng ở `.local/nexa-user-e2e-20261221`; kết quả cuối xem REPORT/RESULT. Installed1126 giữ nguyên. LiveDeepSeek vẫnBLOCKED, lower bound148/140, guard/tổngoutbound đầy đủ chưa xác minh;0requestlive mới từ tác vụ.

**VERIFIED phạm vi offline:**54/54,0skip, source schema v1.25; mixed failed/negative receipts không hợp thức hóa tuyên bố thao tác thành COMPLETED. **Chưa VERIFIED live/installed**. Chi tiết [REPORT E2E](../../.local/nexa-user-e2e-20261221/REPORT.md), [RESULT](../../.local/nexa-user-e2e-20261221/RESULT.json). Native Stop lượt này BLOCKED trước ký tự đầu, không tính đạt.


### Stop có input thật và screening188 — cập nhật sau kiểm E2E

**Owner APPROVED** thêm40request, tổng188. **IMPLEMENTED/VERIFIED phạm vi harness:** monitor metadata chỉ đọc, evidence riêng, diagnostic0input; không đổi3guardproduction (khớp1126). Lượt cócursor/focusbiếnđổi bịFOCUS_CHANGED đúng; sauOwnerđểmáyyên, nativeStopDOM→Servertest→AgentJARinstalled dừng96/200ký tự, ổnđịnh1500ms, authenticatedreceipt/fenceclear/noEnter/noreplay.1mẫu, click→TextChangedcuối770ms, khôngp95/physicalhit-test/modelE2E. TeardownJVM vẫn cảnhbáo30sSSE; khôngclaimcleanteardown.

**VERIFIED offline40/40**. Ledgerappendgia hạn188khôngreset, reserve/fsynctrướcoutbound; chỉscreening, productionglobalguardchưacài/chưaverified. Live2requestmới: missingtargetchọnDESKTOP_SHELL đạtquyếtđịnh; ambiguouscontrol lỗiPROVIDER_RESPONSE_INVALID/ReplyPresentationfieldshape, dừngkhôngretry, Stopcontrolchưachạy. **Ledger150/188**, totaloutboundlịchsửUNKNOWN. Active1126giữnguyên; sourceharness/screeningkhôngphảibảnpháthànhmới. [REPORT](../../.local/nexa-stop-diagnosis-20261221/REPORT.md), [RESULT](../../.local/nexa-stop-diagnosis-20261221/RESULT.json). FullSkydiveparity/chạytácvụGUIthậtcònPARTIAL.


### Reply v1.29 và E2E qua composer — tiếp sau ledger150

**IMPLEMENTED source, chưa cài:** JSON Output cho native request, prefix yêu cầu đủ ba trường string reply-v1, diagnostic enum không nội dung; validator giữ nghiêm. **VERIFIED offline Server42/42**, ambiguous live1lượt đúngbrief/hỏiđích/khôngtool. Không kết luận trường sai cụ thể của response cũ.

E2E thật qua native1126 composer/Approval → productionCoordinator/DeepSeek → Agent thật, scheduler test kiểm tuần tự. Lượt đầu0cloud bịdevicechưahydrate; harness đãchờSSE thật. Lượt sau4request typeFOCUS_CHANGED/openDESKTOP_SHELL_NOT_FOUND. SửaAgent quan sát platform GUI bằng canonicalHWND/Windowsimagepath thaytitleEnglish, giữ filtersapp/binding/UAC; **Agent55/55 vàpackagecôlập**, chưacài. Lượt6requesttiếp: gõđúngpayload/noEnter nhưngturnFAILED vìscopeveto ởproposal cuối; openquan sát taskbar12refs nhưngfocusguardchặntrướcinput. **KhôngFullE2EPASS**.

Harness tiếp theo sửaOSforeground của chínhNEXA bằngnativeSummon+PIDproof, khôngfocusappđích; chỉopen, chưachạy vìchờOwnerđểmáyyên. **Ledger161/188**,11requestmới, khôngautoretry/reset. Fullhistoricaloutbound vàproductionglobalguard cònUNKNOWN. Active1126giữnguyên. [REPORT](../../.local/nexa-reply-e2e-188-20261221/REPORT.md), [RESULT](../../.local/nexa-reply-e2e-188-20261221/RESULT.json).

Owner làm rõ mong muốn quan sátảnh→modelchọnbấm/gõ→Agentthựchiện→quan sátlại. CácE2E trên chỉUIA, khôngphảiimagegroundedE2E. Codeảnh hiện làapprovedwindowcrop→DeepSeekdescribeImage→môtảvềloop; directvisualaction/continuousunderstanding vẫnchưaVERIFIED. Khôngtựmởupload/stream hoặc nớiinputguard; giữbacklognày thayvìclaimUIAtươngđươngSkydive.


### E2E mở Máy tính lượt4 — ledger163/188

Owner xác nhận máy yên2phút. **VERIFIED kiểm thử FAIL**, không phải sản phẩm hoàn tất: nativeforegroundPID1480 khớp3lần,2ApprovalUI200, AgentđọcTASKBAROK12refs, nhưnginput trảFOCUS_CHANGED/APPROVAL_FOCUS_RETURN_FAILED trước tácđộng. Calculator-before/afterđềurỗng. Nguyênnhân cụthể bêntrongreturnApprovedFocus/script chưa đủdiagnostic; không quy cho model hoặc Windowschặn khôngcăncứ. Guardgiữnguyên, khôngretry.

2requestmới→**ledger163/188**, capkhôngđổi. MáyđãtrảOwner, fixturesđóng, OwnerServerUP. Active1126vàbảncàigiữnguyên; khôngFullE2E/visualparity. Cácmục“chờmáyyên”phíatrênlàlịchsử. [LATEST](../../.local/nexa-reply-e2e-188-20261221/LATEST.md), [REPORT](../../.local/nexa-reply-e2e-188-20261221/REPORT.md), [RESULT](../../.local/nexa-reply-e2e-188-20261221/RESULT.json). Next: localdiagnosticfocus-return→offlinecheckgiữguard→mớixemxétlivetrongcap.


### Phép thử focus và đổi quy tắc click — ledger165/188

Owner cho phép tạm bỏ guard để đo click, sau đó yêu cầu bỏ điều kiện chặn này trong phát triển. **VERIFIED một phép đo thật:** bản Agent tạm chỉbỏfocus cho1clicktaskbar; modelchọnSearch, điểm(807,1056) hitđúngtaskbar khiNEXAforeground. SauinputSearchHostWindows/SystemApps visible vàforeground; observerđộclập xácnhậnđúngcursor. Khôngbấmnhầm trongca này. ReceiptvẫnUNKNOWN/TARGET_LOST_AFTER_DISPATCH, Calculatorchưamở, khôngFullE2EPASS. [Experiment](../../.local/nexa-focus-click-experiment-20261221/REPORT.md).

**IMPLEMENTED mãchính, VERIFIED offline57/57, chưacài:** clickkhôngcầnforegroundtrướcinput; giữfreshbinding/identity/bounds/hit-test vàStop/Approval/privacy. Keyboard/hotkey/type_and_submit/scroll giữfocus. Khôngtắttấtcảguard hoặcđưa flagthửvàoproduction. [Policy](../../.local/nexa-click-focus-policy-20261221/REPORT.md). Chưa cóhardwarecampaignriêngchomãchínhmới.

2requestmớiởphépthử→ledger165/188; policysourcetests0request, khôngretry/reset. Agent/nativeexperimentđãđóng, active1126khôngđổi. Tiếp: xácminh vàquan sátgiaodiệnmới sauclick thayđổicửasổ, giữUNKNOWNkhôngreplay.


### Image consent and physical-input campaign — 2026-12-22, ledger177/188

Owner APPROVED fixture-window image verification; IMPLEMENTED harness permits window_vision_read only for NEXA Input Lab, with Approval/consent and per-transport quota reservation. Broader desktop upload is not implied. Product path remains approved window crop → describeImage → loop context; direct image-grounded actions/continuous understanding are not VERIFIED.

VERIFIED limited outcomes: real-model native-composer click completed once; model typing failed CONTROL_NOT_FOCUSED, replace blocked. Separate zero-cloud SCRIPTED-provider physical matrix: click button and input field PASS, exact Unicode delivery PASS but receipt SENT_UNVERIFIED; Ctrl+A event arrived but selection stayed0, FAIL, remaining4 cases NOT_RUN. This is not full model E2E. Image-only real case returned OCCLUDED then out-of-scope list_open_windows was vetoed; no successful image transport. OCCLUDED conflates several capture checks, actual overlap/root cause UNKNOWN. Preserve failures and strict scope; diagnose locally before paid retry.

Ledger177/188 (latest confirmed batch2 requests), historical full outbound UNKNOWN; no quota reset or installation. Active1126 unchanged. [Report](../../.local/nexa-input-series-188-20261221/REPORT.md), [Result](../../.local/nexa-input-series-188-20261221/RESULT.json).


### Con trỏ NEXA độc lập — quyết định Owner 2026-12-22

**APPROVED — Owner:** con trỏ ảo phải là kênh thao tác riêng nhằm giảm tranh chấp với chuột hệ thống, không chỉ là hình mũi tên. Mục tiêu gồm bấm, di chuyển và kéo thả; không viết workflow/adapter theo app. Skydive là tham chiếu trải nghiệm; chưa có bằng chứng về cơ chế nội bộ của Skydive, không khẳng định đang sao chép được cơ chế đó.

**Ràng buộc nền tảng:** SetCursorPos tác động tài nguyên cursor dùng chung và input desktop hiện hành; không tạo chuột độc lập bằng cách vẽ overlay, lưu/khôi phục vị trí hoặc gọi SendInput. Windows chỉ có một input desktop active tại một thời điểm; tạo thêm desktop object không tự giải quyết input độc lập. [Microsoft SetCursorPos](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-setcursorpos), [Microsoft Desktops](https://learn.microsoft.com/en-us/windows/win32/winstation/desktops).

| Phần | Trạng thái thực tế | Vấn đề / hướng giải quyết |
|---|---|---|
| Con trỏ overlay GUIDE | IMPLEMENTED từ trước | Chỉ dẫn trực quan, không cấp input. DRIVE hiện chưa đồng bộ vị trí với overlay. Nối projection từ input engine, không lấy animation làm receipt. |
| DRIVE Windows | IMPLEMENTED, kiểm thật có phạm vi | Dùng chuột/phím hệ thống nên có tranh chấp. Giữ như đường thực thi cần foreground/tiếp quản rõ ràng; không gọi đây là con trỏ độc lập. |
| BACKGROUND đang cài | Không hỗ trợ mutation | Đường executeByMode từ chối, dù còn helper UIA lịch sử. Không tự bật lại hidden UIA mutation hoặc đổi BACKGROUND→DRIVE để đạt test. |
| Engine con trỏ riêng trên browser surface | IMPLEMENTED source, VERIFIED 8 test browser thật chạy ẩn | IsolatedSurfacePointer dùng input trong Page được quản lý; click, giữ nút/di chuyển/thả; không SendInput/SetCursorPos/activate. Kiểm click không đổi system cursor/foreground và không tác động page khác; kéo đúng fixture. Chưa nối public tool/model, chưa cài. |
| Hủy kéo và đổi scope | VERIFIED ở engine | Stop/thu hồi callback quyền dừng các đoạn tiếp, nhả nút trong finally; epoch/navigation/geometry/lease/nonce khác bị từ chối. Nhả nút khi hủy có thể tạo hiệu ứng ở điểm hiện tại, không hứa rollback. Lỗi release trả INPUT_UNKNOWN, không replay. |
| Cửa sổ Windows bất kỳ dùng chuột riêng | PROPOSED, chưa có backend | Làm spike đo khả năng input/capture trong môi trường app/session cô lập, đánh giá tương thích và chi phí. Không coi PostMessage, UIA Invoke/SetValue hay virtual HID là giải pháp phổ quát đã chứng minh. Không driver, session, quyền hoặc policy mới trong đợt này. |
| Model tự kéo thả từ ảnh | NOT_IMPLEMENTED/NOT_VERIFIED | Cần tool contract đích nguồn/đích thả, quan sát mới, permit ràng buộc surface+epoch+geometry, projection và verifier độc lập. Không đưa danh sách tọa độ/macro do model tự chạy mù vào runtime. |
| Bàn phím độc lập | NOT_IMPLEMENTED trong engine mới | Cần focus thuộc surface, layout/Unicode/IME, select-all và verifier; không chỉ thay hình con trỏ. |

#### Thứ tự phát triển và tiêu chí nghiệm thu

1. **Đã làm:** engine nội bộ trên Page, tám test trình duyệt thật và hai regression mode cũ đạt10/10, zero cloud. Đây là kiểm thành phần, không phải model E2E hoặc toàn app.
2. **Tiếp theo:** adapter tổng quát cho surface do NEXA sở hữu, nối owner/device/session, Privacy, Approval, lease và durable permit/receipt ở Coordinator. Backend chỉ nhận context tin cậy; không dựa riêng vào BooleanSupplier trong engine để tuyên bố toàn đường an toàn. Ngăn hai thao tác cùng surface và chặn late callback sau Stop.
3. **Sau đó:** nối cursor projection với vị trí thực của backend, có trạng thái đang giữ/kéo/nhả/chưa xác minh. Chuyển tọa độ ảnh→viewport theo observation geometry mới; phối hợp model EXECUTE_ONE, drag là một gesture hữu hạn và ngắt được, không bao gồm chuỗi tác vụ tùy ý.
4. **Kiểm thật trước phát hành:** model nhìn fixture chưa biết trước, chọn nguồn/đích từ ảnh mới, kéo đúng; system cursor và foreground không đổi; người dùng vẫn thao tác được surface khác. Stop giữa kéo phải chặn move tiếp và nhả nút; revoked consent/navigation/epoch/resize/occlusion không rò scope. Kết quả unknown không tự lặp. Synthetic fixtures không trở thành adapter sản phẩm.
5. **Đồng thời sửa nợ hiện tại:** capture OCCLUDED cần mã chẩn đoán riêng (chưa kết luận bị che); Unicode gõ đúng nhưng UIA không thấy giá trị; Ctrl+A nhận phím nhưng selection0 cần phân biệt fixture/input. Đọc ảnh và Ctrl+F toàn chuỗi vẫn chưa nghiệm thu. Không tiêu thêm cloud để lặp ca chưa có thay đổi phân biệt.
6. **Mở rộng Windows:** chỉ chọn backend sau spike và bằng chứng độc lập. Không tự chuyển app của Owner sang môi trường khác, cài driver hoặc nâng quyền. Nếu surface không hỗ trợ, báo giới hạn và cho Owner chọn DRIVE rõ ràng; không fallback âm thầm.

Bằng chứng: [REPORT](../../.local/nexa-independent-pointer-20261222/REPORT.md), [RESULT](../../.local/nexa-independent-pointer-20261222/RESULT.json). Active1126 giữ nguyên, DeepSeek đợt này0request, ledger177/188 không đổi. Quyền đọc ảnh chỉ cửa sổ fixture đã cho phép vẫn được bảo toàn; không mở stream desktop. Chưa có E2E model/Server/Agent cho engine mới.


### Lịch sử triển khai con trỏ riêng — mốc trước kiểm E2E183

Owner APPROVED tiếp tục nối model và overlay, kiểm E2E bấm/kéo thả trong tổng188 request. IMPLEMENTED source candidate: surface_snapshot/surface_pointer, native-tools-v1.26/native-v1.30; Coordinator permit + explicit DRIVE + permission/Approval + observation mới, Agent worker đăng ký Page do host sở hữu và projection move/held/release trong Page. Không bật lại legacy browser hoặc UIA mutation, không thay chuột Windows bất kỳ. Chưa cài, chưa VERIFIED E2E model.

Kiểm thành phần hiện17 Agent +4 contract +6 window-loop regression đạt; Spring E2E đang sửa migration ID trùng trước khi thử model. Ledger177/188,0cloud mới. Theo dõi [checkpoint](../../.local/nexa-surface-model-20261222/CHECKPOINT.md); kết quả cuối của đợt sẽ thay trạng thái này. Pointer overlay trong surface mới khác native desktop overlay; API đăng ký host chưa phải UI mở app/provisioning cho Owner.


### Kết quả cuối183 — con trỏ riêng nối model và hiển thị (2026-12-22)

**APPROVED Owner, IMPLEMENTED source candidate, VERIFIED E2E source có phạm vi:** model thật→Coordinator→permission/Approval API/permit→WebSocket→AgentConnection/ToolRunner→owned Page pointer→projection→quan sát lại. DeepSeek tự chọn bấm Increment đúng1lần và kéo Blue tile vào Green zone; oracle fixture Count1/Dropped1/down1/up1/move12. Ring trong Page hiện và nhả đúng. Đối chiếu injected host-pointer0, physical bên ngoài1101, foreground không đổi; vị trí hệ thống có đổi theo input vật lý nên không dùng assertion đứng yên trong mẫu này.

Hai tools surface_snapshot/surface_pointer có permission mới mặc định TẮT, không auto-approval; model không thấy permit/mode và không cấp URL/selector/code/tọa độ bất kỳ. Source vẫn cần DRIVE đã chọn rõ cho mutation, không chuyển BACKGROUND/GUIDE. Coordinator khóa target, cấp permit owner/device/run/call/epoch, xác minh snapshot/refs; Agent chỉ nhận Page đăng ký nội bộ có scope còn hiệu lực, không attach profile cá nhân. Receipt DISPATCHED_UNVERIFIED/goalVerified=false không phải goal success: bắt buộc snapshot OK mới cùng surface, không lặp input unknown. Đã sửa read-after-gesture bị no-progress và UUID migration trùng; giữ failure lịch sử.

**Giới hạn nghiệm thu:** browser headless/fixture synthetic, model đọc text+refs, không ảnh; Server và Agent code thật trong cùng JVM test với WebSocket thật; goal và Approval qua HTTP có xác thực, không native composer/Dock click. Display mới nằm trong Page, chưa native desktop overlay; chưa UI onboarding/provisioning. Stop/thu hồi giữa drag kiểm thành phần, chưa E2E toàn đường mới. App Windows độc lập, bàn phím riêng, file/HTML5 drag/cross-surface, đa layout và post-install chưa nghiệm thu. API đăng ký host không phải quyền thay app/profile của Owner. Không claim ngang Skydive.

Kiểm:17 Agent engine/Stop +8 Agent runner/capability,35 Server schema/policy/provider/generic boundary và6 window-loop; scripted E2E1ca0cloud, live E2E1ca6request. Rendering lưu ảnh với6test chạy lại, không cộng thành E2E mới. Ledger177→183/188, còn5, không reset/retry; historical full outbound UNKNOWN. Active1126/migration53 không đổi; V54 chỉ schema thử. Không đổi Defender/capture security/consent/Approval.

**Hướng xử lý tiếp:** UI chọn đúng owned surface và lifecycle consent; native projection theo scope/epoch/DPI; takeover cùng surface và Stop/native Dock khi đang kéo; capture ảnh/mapping/verifier với quota phù hợp; spike input riêng cho app Windows và keyboard; sau đó mới đóng gói/post-install và test tổng quát. Nợ capture OCCLUDED, Ctrl+A và UIA typing readback ở campaign177 vẫn giữ nguyên.

[REPORT](../../.local/nexa-surface-model-20261222/REPORT.md) · [RESULT](../../.local/nexa-surface-model-20261222/RESULT.json) · [Ảnh rendering fixture riêng](../../.local/nexa-surface-model-20261222/surface-pointer-click.png).


### Quyết định Owner — desktop Windows là đường chính, tổng228 (2026-12-22, IN_PROGRESS)

Owner yêu cầu phát triển theo hành vi Skydive đã công bố: quan sát desktop, điều khiển GUI xuyên app/cửa sổ bằng chuột/phím native, ưu tiên input người dùng và Stop. Không mặc định Skydive có chuột hệ thống thứ hai. Con trỏ độc lập trong owned browser Page là backend tùy chọn đã kiểm có phạm vi, không là kiến trúc thay thế toàn desktop hoặc lý do làm adapter từng website. Không cần driver chuột thứ hai làm điều kiện trước khi phát triển đường desktop.

APPROVED thêm40request, tổng228; ledger append188→228 tại183, không reset; chưa gọi mới. IMPLEMENTED source native-v1.31/native-tools-v1.27/V55: drag native hữu hạn, nguồn/ref đích từ cùng snapshot HWND+PID+start, kiểm focus/quyền/geometry/hit-test/input người dùng giữa đoạn, nhả nút khi bị ngắt; không dùng tọa độ do model tự bịa và không macro app. Gesture dispatch không đủ chứng minh goal: readback UIA và quan sát mới vẫn cần; không có thay đổi trả SENT_UNVERIFIED và không replay. Source offline đã đạt; ca E2E hai cửa sổ WinForms thật đang chuẩn bị. Chưa cài, chưa nghiệm thu toàn desktop, vision stream hoặc app bất kỳ.

[Checkpoint](../../.local/nexa-desktop-228-20261222/CHECKPOINT.md). Giữ Defender, Privacy, Approval/permit và consent. Các giới hạn cũ capture/Ctrl+A, chuyển cửa sổ sau click và image grounding chưa tự biến thành PASS.


### Desktop228 — cập nhật kiểm con trỏ native (2026-12-22)

IMPLEMENTED source: native drag cùng HWND từ ref UIA mới, projection ring NEXA từ input engine, phạm vi fixture PID+start cho discovery/UIA/vision. Ring chỉ hiển thị trạng thái của chuột hệ thống dùng chung; không tạo chuột Windows thứ hai. Không adapter theo app.

VERIFIED thành phần trên Windows thật: NativePointerOverlayWindowsTest đạt sau khi sửa pseudo-handle Win64 sang hằng signed pointer-sized (-1L/-4L). Oracle kiểm visible, disabled/click-through, không chiếm foreground, clear chống callback cũ, thu hồi permit tự ẩn, close hủy cửa sổ. Bản lỗi trước giữ nguyên bằng chứng; chưa suy thành E2E/đã cài.

E2E scripted native trước tích hợp ring/scope đạt click1/drop1/text DESKTOP OK qua hai process WinForms. Live native đầu tiên thất bại SYNTHETIC_SCOPE_BLOCKED trước input, 1request; đề xuất bị từ chối lịch sử chưa đủ metadata để xác định. Candidate mới enforce PID+start tại Agent thay vì dựa cách viết query; cần kiểm lại offline rồi live. Ledger184/228, historical full outbound UNKNOWN. Stop giữa drag hiện kiểm thành phần, chưa whole-path E2E. Active1126 giữ nguyên. [Checkpoint](../../.local/nexa-desktop-228-20261222/CHECKPOINT.md).


### Desktop228 — kết quả mới nhất: PARTIAL

51 Agent +28 Server regression PASS; native display smoke PASS. Offline native E2E với scope/ring mới PASS (click1/drop1/text DESKTOP OK,0cloud). Live8request: click1 và drop1 đã xác minh; type Beta bị FOCUS_CHANGED/FOREGROUND_CHANGED trước input vì model chưa thiết lập focus ô nhập. Whole-case FAIL, không gộp partial thành PASS; không retry. Cần bổ sung hợp đồng focused ref (f=true; thiếu thì click và quan sát mới), giữ negative control và kiểm offline trước live tiếp.

Ledger192/228, còn36 ghi nhận; historical full outbound UNKNOWN. Source candidate chưa cài, active1126 giữ nguyên. Goal/Approval qua HTTP và Agent WebSocket thật trong test JVM; chưa orb/composer bản cài, chưa post-install. Ring native là display feedback cho chuột hệ thống dùng chung; không phải chuột thứ hai. Stop giữa drag chưa whole-path E2E. [Báo cáo](../../.local/nexa-desktop-228-20261222/REPORT.md).


### Owner quyết định — kiểm trên bản cài và Approval theo hệ quả (2026-12-22)

APPROVED: phải cài candidate mới, nhập mục tiêu qua orb và để chính model/Agent quan sát rồi thao tác trên desktop/app/website thật. Script mở sẵn app hoặc thực hiện các bước đích không chứng minh NEXA hoàn thành. Driver chỉ được nhập yêu cầu vào NEXA và thu thập bằng chứng. Thao tác GUI thông thường tự chạy khi có đủ bằng chứng phân loại; xóa, gửi/xuất bản, thanh toán, cài đặt và cấu hình quan trọng giữ Approval. Không coi mọi nhãn LOCAL_UI hoặc control chưa biết là an toàn.

IMPLEMENTED source1128/1129: snapshot thêm surfaceRole tùy chọn do Agent xác minh bằng HWND/native OS path/foreground; phân loại Start/Search taskbar toggle và selection trong OS Search từ role/kind/pattern được quan sát, không workflow theo app. Agent kiểm lại role trước ROUTINE. Approval body cuộn, footer Duyệt/Hủy cố định trong host320px; focus composer sau render; UIA PowerShell xuất UTF8. Các phần UI đã cài1128, kiểm native Approval layout sau cài còn thiếu.

Candidate1129 cho phép xác minh hậu điều kiện điều hướng OS: sau một cú bấm Taskbar Start/Search đã ràng buộc, đọc UIA cửa sổ OS mới với foreground khác, đúng vai trò OS, không PRIVATE/UAC và PID/start/foreground ổn định. Kiểm permit/Stop/input epoch trước và sau. Không chuyển input permit cũ sang HWND mới; mọi mutation tiếp cần snapshot/binding/permit mới. UIA_STATE_CHANGED chỉ chứng minh chuyển cảnh OS, không chứng minh app đích hay mục tiêu đã hoàn tất. Thiếu bằng chứng vẫn UNKNOWN, không replay.

VERIFIED source:1129 regression33 Agent+40 Server; UI138 từ1128 (UI không đổi ở1129). Nghiệm thu bản cài1127/1128 đều FAIL đúng tiêu chí mở Máy tính, không gộp test thành phần thành PASS. Ledger204/228;8lượt Owner tách khỏi4lượt assistant nghiệm thu bản cài. Full outbound lịch sử UNKNOWN.1129 đang cài lại sau khi backup guard chặn thiếu đĩa và đã dọn0.851GiB JAR trung gian; chưa tuyên bố cài hay E2E PASS trước bằng chứng. [Báo cáo](../../.local/nexa-real-apps-228-20261222/REPORT.md).

Phần cần phát triển tiếp giữ đủ bảy nhóm: GUI launch/focus/typing xuyên cửa sổ; phục hồi dựa quan sát mới; orb/overlay đồng bộ; model nhận ảnh và observation liên tục; giọng nhỏ/wake latency; Stop/steering toàn đường; nhiều app/bố cục và post-install. DeepSeek chính thức xác nhận Flash1214 hỗ trợ computer use và ảnh; chưa suy thành hỗ trợ video/audio realtime tương đương Skydive hoặc lý do bỏ Coordinator/permit. [Computer Use](https://api-docs.deepseek.com/guides/computer_use/), [Vision](https://api-docs.deepseek.com/guides/vision/).


### Nghiệm thu bản cài1129 — FAIL (2026-12-22)

Goal qua orb thật, không mở sẵn app đích;2request205..206. UIA DESKTOP_SHELL OK, click tự dispatch không Approval, nhưng UNKNOWN/TARGET_LOST_AFTER_DISPATCH; cửa sổ Máy tính chưa thấy. Không suy ra mở app thành công từ việc gửi input. Active1129 giữ nguyên; ledger206/228, Owner8lượt tách khỏi lượt assistant nhưng vẫn tính trần chung. Nguyên nhân chính xác chưa xác định; cần timeline reason/cancel/invalidate/foreground trong Agent, không prompt-only retry. [Kết quả](../../.local/nexa-real-apps-228-20261222/RESULT.json), [báo cáo](../../.local/nexa-real-apps-228-20261222/REPORT.md).


### Agent1130 — điều tra TARGET_LOST, chờ E2E

Owner yêu cầu tự tìm nguyên nhân, sửa/cài đè rồi kiểm qua orb, không script làm hộ. Không phát input: chẩn đoán binding trên taskbar thật với InputSender no-op (0event) giữ binding qua3lần resolve; không tái hiện TARGET_LOST. Không suy thành proof thao tác thành công.

Candidate1130: chờ read-only OS navigation postcondition theo số lần hữu hạn/permit deadline, không gửi lại input; log metadata phân biệt missing/expired/mismatch, flags cửa sổ, cancel và invalidate. Sửa task fence: stoppedTasks trước đây bị bỏ qua khi chưa có emergency stoppedAt, và callback quyền đang chạy không kiểm task đã bị hủy; kiểm hồi quy cùng-task sibling cancel đã bổ sung, giữ socket scope và quyền Owner.46 Agent tests PASS, không cloud. Đây chưa chứng minh root cause của ca thật đã được sửa.

Đã cài1130 riêng Agent, Server artifact/PID8300, UI index, nativeEXE và DB V55 giữ nguyên; backup agent-only-1130-20261222-124323-198 có hash, rollback nếu lỗi, không reset quota. Sealed782files. Dọn3 Agent backup JAR trùng byte-for-byte với bản trong full runtime backup đã xác minh, thu hồi0.648GiB; tất cả fullbackup/DBdump giữ lại. Ledger206/228, chưa request mới; cần fresh quiet window trước E2E qua orb.


### Installed1130 FAIL; candidate1131 — 2026-12-22

VERIFIED ca1130: goal nhập qua orb thật, driver không thao tác app đích; run468c745d-4ba8-42c0-a3a4-92cf2ba50880 FAILED/UNKNOWN. Hai transport207..208, ledger208/228. Agent ghi `postResolve STALE_TARGET/WINDOW_CLOSED`, foregroundChanged=true, sourceRole=TASKBAR. Không có bằng chứng Calculator đã mở; không nghiệm thu PASS.

IMPLEMENTED candidate1131: tách discovery EnumWindows khỏi tra lại HWND đã bind. Lookup trực tiếp IsWindow/GetAncestor/PID/path/start/visible, kiểm PID trước/sau đọc native; vẫn bác bỏ đóng/recycled, UAC, scope, revoke, Stop và owner input. Read-only OS postcondition chỉ Taskbar->trusted Start/Search, không truyền input permit sang cửa sổ mới và không chứng minh mục tiêu mở app hoàn tất. Không thêm workflow riêng cho Calculator, không thay prompt. Giả thuyết có thể bác bỏ: WINDOW_CLOSED giả do EnumWindows bỏ sót HWND khi chuyển cảnh; cần ca thật mới xác nhận.

VERIFIED offline:51 Agent tests,0fail/0error, gồm enumeration gap vẫn lookup đúng, HWND đóng/recycled bị bác, mất UIA control chỉ xác minh khi có OS postcondition đúng, negative owner input/revoke/untrusted. Unit PASS không thay E2E. Agent1131 đã build; đang seal/cài Agent-only, Server/PID/quota/schema/UI/native giữ nguyên. Máy đã trả cho Owner sau ca1130; phải có quiet window mới trước input tiếp.


Installed1131 confirmed: Agent-only backup `.local/runtime/agent-only-1131-20261222-143312-860`; Server PID8300 unchanged, schema55 unchanged, quotaReset=false, pending=false. Sealed783files. NEXA restarted PID21316 (dynamic; do not hardcode). Ledger208/228, no additional cloud since1130. Fresh3min quiet confirmation requested; DO NOT issue physical input until Owner answers. Prior window expired and machine was released. Candidate fix not yet live verified. Automatic approval initially misread narrowing postcondition as removing guard; exact1130 comparison proved mandatory toggle-only is stricter than toggle OR selection, re-review accepted. No unresolved review block.


### Installed1131 actual-orb E2E — FAIL, 2026-12-22

Owner quiet3min confirmed. Driver only clicked/typed/submitted into installed NEXA;0target actions by harness. Run ac5564c4-0ac6-46b3-a9e2-daebe9fced9a FAILED/NATIVE_REPAIR_LIMIT.5requests209..213, total213/228, remaining15. Server PID8300 maintained; no quota reset/retry. Machine released after terminal.

Model observed TASKBAR and clicked observed Start u2. Agent returned VERIFIED/UIA_STATE_CHANGED/DESKTOP_NAVIGATION_OBSERVED: read-only trusted OS foreground/UIA transition observed, TARGET_LOST did not recur. This only verifies transition, not Calculator. Next DESKTOP_SHELL snapshot returned DESKTOP/Program Manager. UNKNOWN whether shell discovery enumeration omitted visible Start or actual foreground changed; need discriminating direct-foreground lookup evidence. Do not assert Start actually closed or owner input caused it.

Model then proposed hotkey win, repaired to win+s. Both are absent from ToolCatalog.WINDOW_INPUT_HOTKEYS, rejected INVALID_ARGUMENTS before Agent dispatch. Contract/capability recovery gap remains; do not blindly expand all keys or disable validator. Independent top-level UIA oracle sees0visible Calculator windows. Overall FAIL; no successful app launch claim. Existing supported set includes Enter/Tab/arrows/Ctrl+A/Ctrl+F/etc, not Windows/Win+S.

Next work: inspect shell discovery using direct foreground/native handles plus authenticated OS identity and stable PID/start, preserve ambiguity/privacy/Stop/scope; align model schema with actual supported navigation capability; offline negative controls then install next candidate and fresh quiet E2E. Do not spend live calls on prompt-only retries. See installed1131-call-evidence.json, installed1131-window-oracle.json, RESULT.json.


### Owner yêu cầu bỏ allowlist phím và rà toàn bộ giới hạn — 2026-12-22

APPROVED: không khóa từng tổ hợp phím bằng danh sách lập trình sẵn; liệt kê công khai mọi hạn chế phát hiện được, phân biệt giới hạn kỹ thuật tự đặt với các invariant Owner đã duyệt.
IMPLEMENTED SOURCE: KeyboardChord chung cho Server catalog/Agent sender, Windows virtual-key notation/modifier/letters/digits/F-keys/rawVK; bỏ WINDOW_INPUT_HOTKEYS và switch theo từng chord. Extended flags đồng bộ cả nhả phím khi lỗi. NativeToolSchema v1.31 mô tả encoding thực tế; parse không cấp quyền ROUTINE. Các focus/ref/Approval khác chưa thay và được ghi rõ trong audit54nhóm.
Active1131 vẫn dùng mã cũ; chưa đóng gói/cài thay đổi phím. Không cloud/input desktop trong audit, ledger213/228 không đổi. Xem docs/testing/nexa-restrictions-audit-2026-12-22.md và .local/nexa-real-apps-228-20261222/keyboard-audit-verified.log. Không báo runtime/Calculator PASS từ unit test.


### Quyết định Owner mới nhất — gỡ rào cản SOURCE một đợt (22/12/2026)

APPROVED: chỉ thị đầy đủ ở `.local/nexa-source-unblock-20261222/OWNER-DIRECTIVE.md`. Đợt này SOURCE-only,100%offline,0DeepSeek/0input desktop, không đóng gói/cài đè1131. Ledger213/228 giữ nguyên. Quyết định này thay các luật hạn chế cũ theo tên app/title/control/keyword, paired-browser hoặc UIA bắt buộc.

- UIA là phụ trợ. Ảnh scope cửa sổ/desktop có binding mới và hệ tọa độ rõ; input được chọn từ ref UIA hoặc điểm ảnh, không yêu cầu custom widget/canvas có accessibility tree.
- Giữ HWND+PID+process-start+observation/epoch, hình học và scope mới; permit một lần/fence chống chạy chồng; không replay UNKNOWN/SENT_UNVERIFIED. Điểm ảnh không phải quyền thao tác tùy ý ngoài scope đã chụp.
- Chuột chung gồm click/right_click/double_click/hover/drag/scroll; drag có thể qua hai cửa sổ trong cùng observation desktop, nhả input khi Stop/takeover/thu hồi quyền. Hotkey hệ thống không đòi editable-control focus; gõ chữ vẫn phải xác minh focus thực.
- Mặc định điều hướng/gõ/chỉnh UI thông thường ROUTINE. REVIEW chỉ tăng khi có bằng chứng hệ quả DESTRUCTIVE, SENSITIVE_TRANSFER, FINANCIAL hoặc DANGEROUS_SYSTEM; không suy từ Settings/Explorer/Notepad/Untitled/Start/Search hay regex keyword.
- Không chặn ảnh chỉ vì UIA unavailable; không ép paired browser sang backend legacy. Vẫn chặn secure desktop/UAC và bằng chứng ô mật khẩu thực.
- Nâng context và budget task, UIA paging có offset/nextOffset; phục hồi lỗi theo tiến triển và quota thay một repair/task. Không gộp controller gửi input thành xác minh mục tiêu.

IMPLEMENTED SOURCE đang kiểm: protocol/native schema v1.32, promptv1.35, VisualInputController/visual observation registry, native desktop capture, context/recovery/policy changes. Các tuyên bố VERIFIED phải dẫn báo cáo kiểm cuối; hiện mới5ca VisualInputFeatureTest offline PASS, suite đầy đủ còn đang chạy và sửa. Active1131 chưa nhận những thay đổi này.


### Chốt batch SOURCE 22/12/2026 — OFFLINE PASS

Owner đã xác nhận riêng mục C; auto-review chấp nhận bản vá hẹp bỏ LOCAL_UI-only, không còn chặn đang chờ. Đã hoàn thành SOURCE A–D theo OWNER-DIRECTIVE.md; source native-v1.35/native-tools-v1.32/V56 chưa cài. Kiểm nghiêm ngặt cuối: Shared6 +Agent412 +Server515 =933 PASS, 61SKIP có điều kiện,0fail/0error; khôngignorefailure, sourceDrift=[],0DeepSeek/0desktopinput. Active1131/DB55/JAR vàledger213/228 giữ nguyên. Không suy unit/integration mô phỏng thành app/modelE2E PASS. Báo cáo đầy đủ: .local/nexa-source-unblock-20261222/REPORT.md.

---

### Nhất quán chính sách Approval theo 4 nhóm hệ quả — 2026-12-22 (`SOURCE`, chưa cài)

- **Trạng thái:** APPROVED (Owner) → IMPLEMENTED SOURCE → VERIFIED OFFLINE (`native-v1.36` / `native-tools-v1.33` / `V56`). Chưa đóng gói, chưa cài lên `nexa-desktop-1131`.
- **Nguồn gốc chính sách:** Chính sách này do Owner yêu cầu trực tiếp để tránh hỏi duyệt mọi cú bấm GUI thông thường; **không phải** bằng chứng về thuật toán nội bộ của Skydive.
- **Thay đổi chính:**
  - `WindowInputSafety`: phân loại 4 nhánh `ROUTINE | REVIEW | OBSERVATION_REQUIRED | BLOCKED`; `REVIEW` chỉ cho `DESTRUCTIVE`, `FINANCIAL`, `EXTERNAL_DISCLOSURE` (giữ alias cũ `SENSITIVE_TRANSFER`), `DANGEROUS_SYSTEM`. `mechanicalConsequence` (`Shift+Delete` → `DESTRUCTIVE`), `effectiveConsequence` (escalate-only), `analyzeObservedContext` (đòi bằng chứng kết hợp, không dựa tên app hay từ đơn).
  - `InputPermitRegistry`: ràng buộc payload (`bindPayload` / `matchesBoundPayload`) để chặn tráo tham số giữa lúc duyệt và lúc dispatch; dọn khi `consume`/`revokeForRun`/`sweepExpired`.
  - `LoopCoordinator`, `AiAutoApproval`, `NativePrompt`, `NativeToolSchema`, `ToolCatalog`, `V56`, `WindowsUiaInspector`, `WindowInputController`, `VisualInputController`: đồng bộ 4 nhánh, tuyến `OBSERVATION_REQUIRED` → quan sát mới (không Approval), `BLOCKED` → handoff (không Approval), defense-in-depth phía Agent.
- **Kết quả kiểm thử offline (Surefire XML, DB test cô lập đã DROP):** `jarvis-shared` `7/7 pass`, `jarvis-agent` `453 total / 414 pass / 0 fail / 0 error / 39 skip`, `jarvis-server` `529 total / 520 pass / 0 fail / 0 error / 9 skip` (tổng `989 total / 941 pass / 0 fail / 0 error / 48 skip` có điều kiện). `ApprovalPolicyEndToEndIntegrationTest` kiểm tách 3 lớp (L1 Classify / L2 Dispatch & Receipt / L3 Goal Verification).
- **Giới hạn & bước tiếp:** Active `1131` (DB 55), JAR và ledger `213/228` giữ nguyên (`drift=[]`). `0` DeepSeek call, `0` desktop input thật; không suy test offline/tích hợp mô phỏng thành model/app E2E PASS. Bước tiếp theo cần quyết định Owner nếu muốn đóng gói/cài candidate mới và cấp kiểm chứng E2E thật.
- **Bằng chứng:** [REPORT](../../.local/nexa-approval-policy-20261222/REPORT.md), [RESULT](../../.local/nexa-approval-policy-20261222/RESULT.json), [e2e-approval-policy.log](../../.local/nexa-approval-policy-20261222/e2e-approval-policy.log).

---

### Siết ngữ cảnh rủi ro & kiểm duyệt → `ToolDispatcher` thật (2026-12-22, `SOURCE`)

- **Trạng thái:** APPROVED (Owner) → IMPLEMENTED SOURCE → VERIFIED OFFLINE. **Đủ điều kiện xem xét đóng gói**; chưa đóng gói, chưa cài lên `nexa-desktop-1131`. (Chính sách do Owner yêu cầu, không phải bằng chứng thuật toán nội bộ của Skydive.)
- **Thay đổi:**
  - `WindowInputSafety`: `ObservedControl(id, kind, label, containerId)` loại trừ chính control theo định danh; bỏ `listitem` khỏi `COMMIT_CONTROL_KINDS`; lọc `CONTEXT_PEER_KINDS` và `containerId`; `classify` trả `OBSERVATION_REQUIRED` khi UIA `ref` thiếu/không khớp.
  - `WindowsUiaInspector`: thêm `containerId` tùy chọn trên `RawRef`, truyền peers loại trừ chính control (chỉ lân cận `<=4` nếu UIA phẳng), giữ `all.consequence()` ở `readSnapshotPage`.
  - `InputPermitRegistry` & `LoopCoordinator`: `bindPayload` write-once, `matchesBoundPayload` fail-closed (thiếu binding trả `false`), ràng buộc payload cả `surface_pointer` và `window_input_action`.
  - `ToolCatalog` & `ToolProtocol.Execute`: sửa 2 lỗi hợp đồng kéo tọa độ (`drag` có `x/y/x2/y2` với `text=""`, trần số tham số `12 -> 16`).
- **Kết quả một lượt full suite cuối (`2026-12-22T11:52:57Z` → `11:55:26Z`, exit `0`):** `jarvis-shared` `7/7 pass`, `jarvis-agent` `459 total / 415 pass / 0 fail / 0 error / 44 skip`, `jarvis-server` `543 total / 526 pass / 0 fail / 0 error / 17 skip` (tổng `1009 total / 948 pass / 0 fail / 0 error / 61 skip`).
- **Toàn vẹn & giới hạn:** `drift=[]` cả 6 tệp (`active-release.json`, 2 JAR `target`, 2 JAR sealed `1131`, ledger `213/228`). `0` cloud call, `0` desktop input thật; `ApprovalPolicyEndToEndIntegrationTest` là integration/E2E mô phỏng, chưa phải desktop E2E.
- **Bằng chứng:** [REPORT](../../.local/nexa-approval-policy-closure-20261222/REPORT.md), [RESULT](../../.local/nexa-approval-policy-closure-20261222/RESULT.json), [skips.txt](../../.local/nexa-approval-policy-closure-20261222/skips.txt).

---

### Tự duyệt `window_vision_read` có kiểm quyền nền — 2026-12-22 (`SOURCE`, chưa cài)

- **Trạng thái:** APPROVED (Owner) → IMPLEMENTED SOURCE → VERIFIED OFFLINE + chụp `DESKTOP_SHELL` không phát input. Active vẫn là `nexa-desktop-1132` (DB `V56`), ledger `219/228` (`0` cloud mới).
- **Cơ chế:** Giữ `risk_level='HIGH'` và 2-arg `AiAutoApproval == false`. Bổ sung ủy quyền write-once server-owned ở `LargePayloadStore` (`authorizeVisionRead`, `visionAuthorizedFor`, `matchesBoundVisionPayload`), kiểm xuyên `LoopCoordinator` → `ToolRequests` → `ToolDispatcher` → `CloudConsents` trước khi gửi ảnh; thu hồi ngay `payload_ref` ở mọi nhánh lỗi/handoff/consent. `WindowsVisionCapture` ưu tiên `START_OR_SEARCH` → `TASKBAR` → `DESKTOP` trong `windowScope`, không fallback từ `WINDOW` sang desktop; `Win32ClientCapture` tránh khung đen DirectComposition/WinUI bằng chụp đúng `observation.client()`.
- **Kiểm chứng:** Full suite một lượt cuối `1017 total / 955 pass / 0 fail / 0 error / 62 skip` (exit `0`, DB test cô lập đã DROP); chụp cục bộ thật không phát input: `explorer` Taskbar `1280×32`, `2048/2048` pixel không đen, `0` outbound; `drift=[]` cả 7 tệp. Ca `SearchHost` `"calculator"` chờ Owner cấp khoảng máy yên mới.
- **Bằng chứng:** [REPORT](../../.local/nexa-vision-auto-approval-20261222/REPORT.md), [RESULT](../../.local/nexa-vision-auto-approval-20261222/RESULT.json).


### 1132 — cài đè sau Approval closure (2026-12-22)

APPROVED Owner / VERIFIED INSTALLATION: active `nexa-desktop-1132`, DB V56, Server UP, Agent heartbeat; runtime hash và source snapshot khớp. Đã đóng gói backend mới; native EXE/UI entry bytes giữ nguyên, build identity1132. Offline baseline948 PASS/61SKIP. Chưa phát input nghiệm thu; E2E qua orb đang chờ xác nhận máy yên mới. Owner yêu cầu không Computer Use; driver chỉ được nhập goal vào NEXA, không mở app đích. Ledger213/228,0cloud mới; durable cap228/session15. Bằng chứng: `.local/nexa-release-1132-20261222/REPORT.md`. Không suy cài thành công thành mục tiêu E2E PASS.


### 1132 — nghiệm thu qua orb thật bị chặn (2026-12-22)

VERIFIED REAL PARTIAL / GOAL NOT ACHIEVED: run `d821eb0b-2441-4879-b72f-c3b54915d0a7`, driver chỉ nhập qua orb,0ComputerUse/0thao tác appđích. NEXA tự bấm Search và gõcalculator, hai input AgentVERIFIED và khôngApproval. UIA chỉ trả ôSearch; model cầnảnh nhưng `window_vision_read` HIGH chưađượcAiAutoApproval cho tựchạy nên chờduyệt. Máy tính0cửasổ trước/sau. DừngquaStopNEXA; runFAILED/NATIVE_BATCH_STOPPED, stop=true, visioncancelled/APPROVAL_EXPIRED,0fence/0liveAI. Chưa kiểmStopgiữagõ/kéo. Ledger219/228,6requestmới,9còn lại. NEXT: thiết kế luồng quyền đọcảnh theo scope/CloudConsent hiệncó; không nới inputguard hay épEnter để đạt ca. Bằngchứng `.local/nexa-release-1132-20261222/REPORT.md`.

---

### Làm rõ hợp đồng `DESKTOP_SHELL` vs toàn desktop & gia cố fallback khung đen — 2026-12-22 (`SOURCE`, chưa cài)

- **Trạng thái:** APPROVED (Owner) → IMPLEMENTED SOURCE → VERIFIED OFFLINE (`0` cloud, `0` input desktop). Active vẫn `nexa-desktop-1132` (DB `V56`), ledger `219/228` (`9` remaining).
- **Đính chính & hợp đồng mới:** nhận định cũ "`DESKTOP_SHELL` không chụp toàn desktop" là chưa chính xác vì nhánh `ShellRole.DESKTOP` trong `eligibleDesktopShellWindows()` trước đây gọi `captureDesktopFrame`. Nay tách riêng khả năng kỹ thuật (`captureDesktopFrame`) khỏi quyền (`fullDesktopGrant`, mặc định `() -> false`, fail-closed); chuỗi `"DESKTOP_SHELL"` do model khai không bao giờ tự cấp quyền toàn desktop; thiếu grant trả `NOT_FOUND`/`FULL_DESKTOP_SCOPE_NOT_GRANTED`, thu hồi `payload_ref` và không mở Approval.
- **Gia cố nền:** `Win32ClientCapture` kiểm `GetWindowDisplayAffinity == WDA_NONE` (fail-closed) và `WindowObservation.read(info)` trước/sau crop `observation.client()`; `WindowsVisionCapture` kiểm lại danh tính target ngay trước capture (`TARGET_CHANGED_BEFORE_CAPTURE`) và đọc DPI thật qua `GetDpiForWindow` trong `captureDesktopFrame`.
- **Kiểm chứng:** Full suite một lượt cuối (`2026-12-22T13:45:04Z` → `13:48:12Z`, exit `0`, DB `nexa_vision_scope_20261222` đã DROP): `jarvis-shared` `7/7`, `jarvis-agent` `465/419/46`, `jarvis-server` `548/531/17` (**tổng `1020 total / 957 pass / 0 fail / 0 error / 63 skip`**). `drift=[]` cả 7 tệp.
- **Bước tiếp:** chờ Owner cấp khoảng máy yên mới để chạy `LocalVisionCaptureCandidateTest` mode `searchhost_calculator` (đã chuẩn bị, chưa phát input).
- **Bằng chứng:** [REPORT](../../.local/nexa-vision-scope-20261222/REPORT.md), [RESULT](../../.local/nexa-vision-scope-20261222/RESULT.json).


### SearchHost capture cục bộ — VERIFIED 2026-12-22

Candidate scope/vision source được kiểmcục bộ bằngproduction capture +localsink:1/1PASS, ảnhSearchHost858x938 được xemtrựctiếp thấycalculator/BestmatchCalculatorApp/Open. DriverchỉchuẩnbịSearch đểkiểmcapture,khôngphảiNEXAtựmởapp.0DeepSeek,ledger219/228,active1132/DB56 giữnguyên;7hashkhớp/sourceDrift=[]. Méptrongsuốt/vùngtaskbar nằmtrongkhungcomposited; chưachứngminhalpha-isolation. Chưacài/live; modelđọcảnhvàhoànthànhmởMáytínhquาorbchưakiểm. Evidence `.local/nexa-searchhost-local-check-20261222/REPORT.md`.


### 1133 — INSTALLED, real-orb E2E PARTIAL/NOT ACCEPTED (2026-12-22)

Owner authorized install/live, noComputerUse. Installed1133/DB56,ServerUP/Agentheartbeat/hash/sourceDrift=[];backup `.local/runtime/backup-20261222-210428-754`. Driveronlyorbgoals,0targetscript/input. App/calculationrun5528133d-298a-478d-8442-4dc02bb3c838:StartclickVERIFIED, typecalculatorTARGET_OBSCURED;0Calculator/calculationNOTEXECUTED,occluderUNKNOWN. Webrun76af3432-97bd-4029-b204-b77cc6882124:BraveaddressclickVERIFIED,type_and_submitLOCAL_UI rejectedSUBMIT_EFFECT_CLASS_REQUIRED;pageNOTVERIFIED.9requests220..228,ledger228/228,0remaining;video/seekNOTTESTED.0fences/0liveAI, machine released. NEXT offline:diagnosefocus/occlusionwithfailure-timeevidence;alignsubmissioneffectcontractwithoutweakeningconsequencepolicy. Full evidence `.local/nexa-release-1133-20261222/REPORT.md`. No claim of app/web/video acceptance.


---

### Đợt sửa tinh gọn SOURCE sau rà bảng kiểm 1133 — 2026-12-23 (`SOURCE`, chưa cài)

- **Trạng thái:** APPROVED (Owner) → IMPLEMENTED SOURCE → VERIFIED OFFLINE (`0` cloud, `0` input desktop). Active vẫn `nexa-desktop-1133` (DB `V56`), ledger `228/228` (`131` dòng).
- **Thay đổi chính:**
  - `WindowInputController`: bỏ hit-test & `BOUNDS_OUT_OF_CLIENT` cho bàn phím (`type`, `type_and_submit`, `hotkey`), bỏ ép `SUBMIT_OR_WRITE` cho `type_and_submit`; chuột/drag giữ hit-test nhưng cho phép child/owned/flyout cùng PID mục tiêu và log top HWND/PID/title khi `TARGET_OBSCURED`.
  - `NativeToolSchema` (`native-tools-v1.34`) & `ToolCatalog`: đồng bộ mô tả `type_and_submit`, thêm `execution_mode` server-injected cho `window_vision_read`.
  - `LoopCoordinator`: trả `retryable=true` + `nextObservation` cho lỗi tạm thời (`TARGET_OBSCURED`, `STALE_TARGET`, `FOCUS_CHANGED`, `TARGET_MISMATCH`, `effectOccurred=false`) để model quan sát mới & phục hồi trong budget; giữ dừng cứng với Stop/Takeover/PRIVATE/UAC/Approval denial/consequence review/quota/UNKNOWN.
  - `WindowsUiaInspector`: `BINDING_TTL` `60s -> 180s`, `MAX_BINDINGS` `16 -> 48` (giữ ảnh `1280px` / `1 MiB` JPEG).
  - `WindowsVisionCapture` + `WindowsTools` + `LoopCoordinator`: đồng bộ quyền chụp toàn desktop theo `DRIVE` + `CloudConsents` hợp lệ (không rò rỉ giữa các lượt, giữ chặn UAC/elevated/ô mật khẩu thực).
- **Kiểm chứng:** Full suite một lượt cuối (`2026-12-23T01:49:53Z` → `01:54:33Z`, exit `0`, DB `nexa_1133_fixes_20261223` đã DROP): `1026 total / 963 pass / 0 fail / 0 error / 63 skip` (`+6 total / +6 pass`). `drift=[]` cả 7 tệp.
- **Bằng chứng:** [REPORT](../../.local/nexa-1133-fixes-20261223/REPORT.md), [RESULT](../../.local/nexa-1133-fixes-20261223/RESULT.json).

### Siết 2 điểm trước đóng gói 1134 — 2026-12-23 (`SOURCE`, sẵn sàng chờ duyệt đóng gói)
- `WindowsTools`/`WindowsVisionCapture`: `DRIVE` không tự cấp toàn desktop; giữ `fullDesktopGrant` mặc định `false` (fail-closed), giữ nguyên `WINDOW` và `DESKTOP_SHELL`.
- `WindowInputController`/`WindowDragController`/`ToolCatalog`: hit-test chuột bắt buộc quan hệ owner/child/rootOwner trực tiếp với cửa sổ đã bind; popup độc lập cùng PID trả `TARGET_MISMATCH`/`TARGET_OBSCURED` có cấu trúc (`topHwnd`, `topPid`, `topTitle`) để vòng lặp phục hồi thay vì bấm xuyên.
- Full suite một lượt cuối: `1026 total / 963 pass / 0 fail / 0 error / 63 skip` (exit `0`), `drift=[]` cả 7 tệp. [REPORT](../../.local/nexa-1133-tighten-20261223/REPORT.md).


### Quyết định kiến trúc 2026-12-23 — Tách backend chung, benchmark 3 backend & `BROWSER_CDP` (`APPROVED` / `IN_PROGRESS`)

- **Quyết định Owner:** [OWNER-DECISION.md](../../.local/nexa-backend-benchmark-20261223/OWNER-DECISION.md). Thiết kế này không phải bằng chứng về thuật toán nội bộ của Skydive.
- **Trách nhiệm NEXA giữ nguyên:** Orb/giọng nói, Coordinator/model loop, quyền owner/device, Cloud Consent, Approval theo hệ quả, Stop/takeover, Quota.
- **Thay đổi kiến trúc:** tách quan sát/điều khiển desktop sau giao diện backend chung để benchmark công bằng 3 backend cục bộ (`0` DeepSeek / `0` cloud): (A) `NEXA SOURCE` sau `1134`, (B) `Cua Driver` (`cua-driver-rs-v0.84.1`, MIT core, loại trừ `cua-perception` AGPL), (C) `DSH Windows CUA` (`@deepseek-ai/dsh-cua-windows@0.3.0-rc.4`, MIT).
- **Chế độ trình duyệt tổng quát `BROWSER_CDP`:** được phép dùng DOM/CDP tổng quát không hardcode theo website; mọi báo cáo tách riêng `DESKTOP_GUI` và `BROWSER_CDP` (không tính CDP là PASS cho Desktop GUI thuần).
- **Trạng thái:** Phase 1C đã hoàn tất (`0` input thật, `0` cloud): `NEXA SOURCE` đạt `OBSERVE_BRIDGE_PASS` (AX `bindingId` + 4 refs; ảnh `32,404 B` `900×525` qua authenticated loopback HTTP `PUT`, khớp descriptor & SHA-256, xem ảnh trực tiếp rõ nội dung; ghi nhận viền đen phải/dưới ở DPI `125%`), `Cua Driver` v0.84.1 đạt `OBSERVE_BRIDGE_PASS` (telemetry tắt cô lập `D:\jarvis`), `DSH Windows CUA` giữ `BLOCKED_ENVIRONMENT` (`0x80070005`). Bộ unit/IPC test **`17/17 PASS`** (fake transport). Fixture Stop oracle (QPC chung) & `run_stop_preflight.py` (`typing_stop`, `drag_stop`) đã sẵn sàng nhưng **chưa chạy phát input** (`LIVE_STOP_PENDING`, chờ Owner cấp ~4–5 phút máy yên mới). [READINESS-MATRIX](../../.local/nexa-backend-benchmark-20261223/READINESS-MATRIX.md) · [STOP-PREFLIGHT-PLAN](../../.local/nexa-backend-benchmark-20261223/STOP-PREFLIGHT-PLAN.md) · [REPORT](../../.local/nexa-backend-benchmark-20261223/REPORT.md).

| ID | Quyết định / ý tưởng (bổ sung 2026-12-23) | Trạng thái |
|---|---|---|
| D08 | Tách tầng quan sát/điều khiển sau giao diện backend chung, benchmark NEXA vs Cua vs DSH trước khi chọn production | APPROVED (Owner), IN_PROGRESS (Phase 1) |
| D09 | Cho phép chế độ `BROWSER_CDP` tổng quát, bắt buộc tách bảng báo cáo khỏi `DESKTOP_GUI` | APPROVED (Owner), IN_PROGRESS |

Ownerauthorizedadditional40DeepSeek,cap268;ledgerused228/config268,session40. Installed1134/DB56,healthUP/Agentheartbeat,hashmatch/sourceDrift=[],pendingfalse. Sourcebaseline963PASS/63SKIP; giữsửahit-testkeyboard/submitcontract/recoveryvàsiếtdesktopgrant/popupowner. Chưanghiệmthulive; chờfreshquietwindow. Evidence `.local/nexa-release-1134-20261223/CHECKPOINT.md`.


###1134 actual-orb E2E — BLOCKED/NOT ACCEPTED (2026-12-23)

Ownerquiet5minconfirmed;driveronlyorbgoals/0ComputerUse/0targetactions. App/calculationrun6b6f3ac9-4b2c-4916-ad4e-caa2c58df502:Searchclick+typeCalculatorVERIFIED,visionautodispatchedthenEXECUTION_FAILED/ACCESS_DENIED;0Calculator/calculationNOTEXECUTED. Sourcefinding:WindowsVisionCapture defaultuploaderthrowsACCESS_DENIED;configureUploadhasnomaincallerwiringToolRunner/AgentConnection. LocalSinkPASSdidnotverifyproductionuploadtransport. Web/videorunc5123a3e-e57d-4d37-ad28-85d7e55f4867:BraveaddressblockedbyChatGPT(structuredoccluder),desktopgrantcorrectlydenied,BraveOCCLUDED,TaskViewclickUNKNOWN;noforcedreplay. YouTube/play/seekNOTREACHED.13requests229..241,total241/268,27remaining;0fences/0liveAI,machinereleased. Active1134/DB56unchanged/hashmatch;nosourcechanges. Evidence `.local/nexa-release-1134-20261223/REPORT.md`. NEXT offlineproductionuploadwiring+authenticatedloopbackintegration andgenericforegroundrecovery,notguardremoval.

### Sửa dứt điểm 2 lỗi E2E 1134 — 2026-12-23 (`SOURCE`, sẵn sàng duyệt đóng gói 1135)
- Nối `WindowsVisionCapture.configureUpload` vào vòng đời `AgentConnection`/`ToolRunner`/`WindowsTools` kèm mã lỗi `UPLOAD_UNCONFIGURED`/`UPLOAD_UNAUTHORIZED`/`UPLOAD_FORBIDDEN`/`UPLOAD_FAILED`; xóa uploader khi disconnect/shutdown.
- Phục hồi foreground/occlusion tổng quát (`HWND` + `PID` + `permit`) qua `BrowserWindowActivator.activateBoundWindow` cho `WindowInputController` (chuột) và `WindowsVisionCapture` (`DRIVE`, giữ nguyên `fullDesktopGrant=false`); OS từ chối trả lỗi có cấu trúc, không bấm xuyên.
- `VisionLoopbackUploadIntegrationTest` (`4/4 PASS`, loopback thật `0` DeepSeek). Full suite: `1032 total / 969 pass / 0 fail / 0 error / 63 skip` (exit `0`), `drift=[]` cả 7 tệp. [REPORT](../../.local/nexa-1134-fixes-20261223/REPORT.md).


### Benchmark 3 backend — Phase 1E (2026-12-23, 0 cloud / 0 desktop input)
- Đã hoàn tất 2 bản sửa harness trước Stop preflight thật: (1) tách `normal_key_up` / `cleanup_release` / `unclassified_release` và action completion trong `backend_contract.py` + `run_stop_preflight.py` (không dùng key-up thường trước Stop làm `NOT_EXERCISED`); (2) dựng fixture WinForms gốc `StopOracleFixture.exe` (`PER_MONITOR_AWARE_V2`, có UIA `edit` thật) và ép `IMAGE_ONLY` cho click/drag pixel, `AX_ONLY` editable ref cho gõ (`select_editable_ref`, không mặc định `u1`).
- Offline `UNIT/IPC_FAKE_TRANSPORT`: **`32/32 PASS`**. Non-input `observe()` probe trên `StopOracleFixture.exe`: AX **`PASS`** (`u1` `k="edit"`, `800.57 ms`) và Image **`PASS`** (`760×500` `IMAGE_PIXELS`, loopback HTTP `PUT` `21,429 B`, SHA-256 khớp, `858.6 ms`). Active `1134`/DB `56` giữ nguyên (`DRIFT_COUNT=0`), ledger `243/268` (`147` dòng, còn `25`). Chờ máy yên mới từ Owner trước khi chạy `run_stop_preflight.py --allow-live-input`. Báo cáo: `.local/nexa-backend-benchmark-20261223/REPORT.md`.


### Actual backend Stop preflight — NOT ACCEPTED (2026-12-23)

OwnerauthorizedCodextorunpreflight. NEXAadapteromitspermit_id/input_policy andmisclassifiesPERMIT_REQUIREDasSENT_UNVERIFIED;noinputeventssoStopNOTEXERCISED,notdriverFAIL. Cuaactualtypingcontinues~11.9safterStoprequest;cancel/end_sessiontimesout,noACK;dragsetupthenfails. NoCA1–CA6,0DeepSeek,ledger243/268unchanged,25remaining,runtimehashmatch,heldinputs=[]. Fixharnesspermitlifecycle/statusmappingandvalidateCuacancelpathbeforepilotruns. Evidence `.local/nexa-backend-benchmark-20261223/evidence/stop-preflight-codex-live-review.json`.


### Benchmark 3 backend — Phase 1F (2026-12-23, 0 cloud / 0 desktop input)
- Đã nối **`NexaBenchmarkBridge.java`** trực tiếp vào class production `InputPermitRegistry` + `WindowInputSafety.classify()` (Java self-test **`26/26 PASS`**), chặn client tự khai `permit_id`/`input_policy`, sửa mapping receipt (`STALE_TARGET`/`PERMIT_REQUIRED`/etc. → `REFUSED`, lạ/thiếu → `UNKNOWN`), và lưu raw receipt đầy đủ.
- Đã kiểm thực nghiệm cơ chế Stop trên `cua-driver 0.84.1` và chuyển `CuaDriverAdapter` sang C ABI chính thức **`cua_driver_sdk.dll`** (`cua_driver_operation_cancel_v1`: ngắt `cua.sleep(3000)` trong `1.8 ms`, status `5` + xoay session sạch; bare MCP và daemon `revoke` đều không ngắt in-flight `run_script`).
- Đã sửa Oracle no-ACK: `post_ack_task_events=None`, ghi rõ `events_after_stop_request`, trạng thái `UNVERIFIED_NO_ACK`.
- Offline **`40/40 PASS`** + observe probe không input PASS trên cả `NEXA SOURCE` và `Cua SDK`. `DRIFT_COUNT=0`, ledger `243/268` (`147` dòng, còn `25`). Chờ Owner cấp **khoảng máy yên mới ~4–5 phút** trước khi chạy `run_stop_preflight.py --allow-live-input`. Báo cáo: `.local/nexa-backend-benchmark-20261223/REPORT.md`.


### Benchmark 3 backend — Phase 1G (2026-12-23, 0 cloud / 0 desktop input)
- Đã tách **`BenchmarkPermitAuthority.java`** (`Win32WindowIdentityProbe`) khóa scope permit theo `HWND + PID + processStartEpochMs + exeStem + title` (từ chối trùng title mơ hồ, HWND tái sử dụng, đóng/mở lại, observation thiếu/cũ và client tự khai `permit_id`/`input_policy`). Java self-test **`42/42 PASS`**.
- Đã siết vòng đời operation/callback **`CuaSdkTransport`** (`adapter_cua.py`): giữ strong ref tới khi native hoàn tất & single-release, chặn dispatch chồng sau timeout, hủy đúng op đã timeout, `close()` chỉ `destroy()` khi `remaining_live_ops == 0`, bỏ qua `recover_session()` khi cancel timeout/chưa ACK.
- Python suite **`48/48 PASS`**; real zero-input probes trên `StopOracleFixture.exe` đều **`PASS`** (gồm `set_benchmark_scope` và `cua_driver_shutdown_v1`). `CHECKED_FILES=7`, `DRIFT_COUNT=0`, ledger `243/268` (`147` dòng, còn `25`). Chờ Owner cấp khoảng máy yên mới ~4–5 phút trước khi chạy Stop thật. Báo cáo: `.local/nexa-backend-benchmark-20261223/REPORT.md`.


### Benchmark 3 backend — Phase 1H (2026-12-23, 0 cloud / 0 desktop input)
- Đã sửa vòng đời `shutdown` của **`CuaSdkTransport`** (`adapter_cua.py`): thay `shutdown(timeout)->bool` bằng `shutdown_start(on_done)` được theo dõi như `_SdkOperation` (`op_id=-1`) trong `_live_ops`; giữ strong ref callback/handle sau timeout; đọc `abi_status` của callback; chỉ `destroy()` khi `closing && shutdown_succeeded && len(_live_ops)==0`; xử lý init error, callback lỗi, callback tức thời, callback muộn và `close()` lặp/concurrent.
- Java **`42/42 PASS`**, Python **`55/55 PASS`** (`test_49`–`test_55`), probe SDK thật zero-input `close()` trả `shutdown_status=0, destroyed=true, remaining_live_ops=0` (lần 2: `already_destroyed=true`). `CHECKED_FILES=7`, `DRIFT_COUNT=0`, ledger `243/268` (`147` dòng, còn `25`). Chờ Owner cấp khoảng máy yên mới ~4–5 phút trước khi chạy Stop thật. Báo cáo: `.local/nexa-backend-benchmark-20261223/REPORT.md`.


### Phase 1H Live Stop Preflight — 2026-12-23 (`0` cloud, fixture dữ liệu giả lập)
- Đã chạy sau xác nhận máy yên mới (`stop-preflight-live-phase1h.json`, `EXIT_CODE=0`, `WINDOWS_QPC_SHARED_MONOTONIC`):
  - **`NEXA SOURCE`**: `typing_stop` và `drag_stop` = **`NOT_EXERCISED`** do `setup_click` gặp **`TRANSPORT_EOF`** (`UNKNOWN`, `action_outcome=NOT_DISPATCHED`); cần chẩn đoán bridge EOF trước khi kiểm lại.
  - **`Cua SDK` (`SDK_OPERATION_CANCEL_V1`)**: `typing_stop` = **`FAILED`** (overlap thật, ACK `~0.283 ms`, còn `1` event tác vụ sau ACK `+1.868 ms`, không kẹt phím); `drag_stop` = **`VERIFIED`** (`physical_held_at_overlap=true`, ACK `~0.123 ms`, `0` event sau Stop/ACK, `1` cleanup release, `session_recovery=ok`).
  - **`DSH Windows CUA`**: giữ `BLOCKED_ENVIRONMENT` (`0x80070005`).
- Hậu kiểm: `STUCK=[]`, `LEFTOVER_BENCH_PROCS=0`, `CHECKED_FILES=7`, `DRIFT_COUNT=0`, ledger `147` dòng (`243/268`, còn `25`), `0` emergency cleanup. Chỉ là preflight backend/harness; chưa chạy `CA1`–`CA6`, chưa kết luận chọn backend, chưa nghiệm thu Orb Stop E2E. Báo cáo: `.local/nexa-backend-benchmark-20261223/REPORT.md`.

### Claude Duet — receipt Cua, chẩn đoán Taskbar và bằng chứng Stop — 2026-12-24 (`SOURCE`, `VERIFIED OFFLINE` trên Linux, chưa cài)
Nhánh local `duet/cua-receipts-stop-20261224` dựa trên `32700e2`. `0` DeepSeek/cloud, `0` input desktop. Chưa chạy qua Orb thật: cả 3 ca vẫn là `NOT_RUN` cho tới khi Owner chạy.
- **Edge/1008:** Cua `uia_snapshot` dùng chung bộ đóng gói với inspector native (`WindowsUiaInspector.pack`): lọc kind/pattern, nhãn đã che, phân tích `consequence`, phân trang và ngân sách byte. Bộ đóng gói riêng của Cua có thể gửi ref có pattern rỗng/lạ, tên chưa che và bỏ mất `consequence` mà Approval dựa vào. Cua `list_open_windows` theo hợp đồng native (`<=10` dòng, tiêu đề đã che `<=60`); trước đó gửi tới `20` dòng trong khi Server chỉ nhận `12`. Agent kiểm mọi receipt bằng `ToolCatalog.validOutput` trước khi gửi (`ReceiptGuard`): quan sát chỉ đọc thành `NATIVE_ERROR`, `window_input_action` thành `UNKNOWN` (không bao giờ thành lỗi có thể chạy lại). Server log `Agent WS receipt refused ... code=... shape=...` và đưa mã vào lý do đóng 1008.
- **Search/Calculator:** `prepareCuaClickFrame` tách `SDK_LIST_WINDOWS_REFUSED`, `SDK_WINDOW_NOT_ENUMERATED` (kèm danh sách lọc theo PID và không lọc), `SDK_FRAME_REFUSED`, `SDK_FRAME_MISSING`, `TARGET_OR_HIT_CHANGED`, `POINT_OUTSIDE_FRAME`; payload SDK đã che nằm trong `errorDetail` của receipt `STALE_TARGET` (hợp đồng mở cho `STALE_TARGET`, vẫn buộc `effectOccurred=false`). Nếu SDK bỏ qua bộ lọc PID nhưng có HWND trong danh sách đầy đủ thì vẫn đi tiếp.
- **Stop:** cửa sổ yên lặng trước ACK theo nhịp sự kiện injected gần nhất (`2×gap+8ms`, `24..400 ms`) thay cho `24 ms` cố định — khớp với lỗi preflight `typing_stop` 1 event `+1.868 ms` sau ACK. Số sự kiện được chốt đúng lúc ACK; log `NEXA STOP_DRAIN`, `NEXA STOP_ACK`, `NEXA STOP_MONITOR ... verdict=PASS|FAIL|UNVERIFIED|NOT_EXERCISED`, `NEXA STOP_WORKER ... drained=true`.
- **Thêm:** Cua `scroll` theo hợp đồng native (hướng bắt buộc, `steps` nấc, cuộn tại điểm ref UIA đã xác minh).
- Kiểm thử Linux: `jarvis-agent` + `jarvis-shared` và `jarvis-server` (PostgreSQL 16 cục bộ). Số liệu và danh sách ca chỉ chạy trên Windows ở `docs/handoff/claude-duet-cua-orb-acceptance.md`.

### Claude Duet — P0/P1 sau `2705c9d` và kế hoạch G1–G5 — 2026-12-25 (`SOURCE`, `VERIFIED OFFLINE` trên Linux, chưa cài)
Nhánh local `duet/cua-receipts-stop-20261224`, 10 commit trên `2705c9d` (9 thay đổi + tài liệu). `0` DeepSeek/cloud, `0` input desktop, không cài, không đụng `main`. Các thay đổi ScrollPattern trong working tree Windows của Owner chưa có trên GitHub nên **chưa được gộp**; có thể xung đột ở `uia-inspect.ps1`, `uia-snapshot-managed.ps1`, `ToolCatalog`.
- **P0 SearchHost `ACCESS_DENIED` (`99af0d1`, IMPLEMENTED):** `CaptureRefused` nêu đúng lớp từ chối (`CAPTURE_PROTECTED`, `DISPLAY_AFFINITY_UNKNOWN`, `FULL_DESKTOP_SCOPE_NOT_GRANTED`, `DESKTOP_CONTAINS_PRIVATE_SURFACE`) kèm `lastError`/affinity; Agent log `NEXA vision refused layer=capture reason=...` và trả `OCCLUDED`/`NOT_FOUND`/`PRIVATE` thay cho lỗi trần. Server: `window_vision_read` bị từ chối thu hồi payload, trả `VISION_CAPTURE_REFUSED` (`retryable`, `effectOccurred=false`, `nextObservation=uia_snapshot`) để vòng lặp quan sát lại, không dừng batch. Guard affinity/scope giữ nguyên.
- **P0 Stop qua Orb (`e69d59a`, IMPLEMENTED):** mọi chặng gắn `request=`: `NEXA STOP_CANCEL ... cancelFrame=AFTER_COMMIT|NOT_SENT_<status>`, `STOP_CANCEL_SENT sent=...`, Agent `STOP_CANCEL_RECEIVED job=RUNNING|FINISHED|UNKNOWN route=... msBeforeCancel`, `STOP_ACK request=`, `STOP_MONITOR request=`, `STOP_WORKER`. Stop đến sau khi job vừa xong vẫn rào task, xả input và đo (`finishedBeforeCancel=true`); không có thao tác chạy thì `NO_ACTIVE_OPERATION` nhưng vẫn đếm injected sau ACK. `NOT_EXERCISED` chỉ khi không có event nào sau ACK.
- **P1 Taskbar (`7e48173`, IMPLEMENTED):** khi Cua SDK không liệt kê HWND (`SDK_WINDOW_NOT_ENUMERATED`), một click native duy nhất được phép chỉ cho `Shell_TrayWnd`/`Shell_SecondaryTrayWnd` có vai trò `TASKBAR`, cùng pid/start, không elevated, hit-test đúng HWND; trả `SENT_UNVERIFIED`/`NATIVE_SHELL_CLICK_NEEDS_OBSERVATION` và vô hiệu observation. Không theo tên app.
- **P1 Edge focus (`0e119f2`, IMPLEMENTED):** UIA đọc `GetFocusedElement` thật (`focus=MATCHED|CONTAINED|OTHER_PROCESS|UNAVAILABLE|NONE`); Cua nêu lý do chưa xác minh focus (`REF_NOT_FOCUSED_WHEN_OBSERVED`, `FOREGROUND_NOT_BOUND_WINDOW`, `FOCUS_ON_OTHER_EDITABLE`, …) trong `NEXA focus evidence`.
- **G1 (`46410d6`, IMPLEMENTED):** projection có `goalVerified`/`outcome` (`ANSWERED|VERIFIED|UNVERIFIED`); Orb chỉ hiện "Xong" khi trả lời hoặc có quan sát mới sau hiệu ứng, ngược lại "Đã làm, chưa xác minh được." Prompt `native-v1.37` thêm quy tắc câu lệnh phủ định/giả định/nói với người khác; 18 ca phủ định trong `tests/command-intelligence/`. **Chưa làm:** điều kiện mục tiêu do model khai báo để Coordinator tự kiểm.
- **G2 (`a6d1d70`):** `ControlPriority` một bảng Stop > Owner takeover > Pause > lệnh mới/steering, `EmergencyStopArbiter` chỉ nâng mức qua bảng này (IMPLEMENTED). UX Pause: **PROPOSED** (bản mirror web chưa nối).
- **G3 (`a50efb7`, PREPARED, NOT RUN):** `tests/background-input/` đo 6 cách × 4 loại input, ghi foreground trước/sau; cần máy yên của Owner.
- **G4 (`f002bf0`, IMPLEMENTED sau cờ, mặc định OFF):** xem ngoại lệ trong AGENTS.md. `MultiStepPlan` nhận chuỗi 2–3 bước ROUTINE, Coordinator chèn `uia_snapshot` ẩn trước mỗi bước sau, remap ref theo (loại, tên) duy nhất, lệch thì `MULTISTEP_DIVERGED` và hỏi lại model. Bước kiểm ẩn không có tool message nên cặp tool_call/tool của model giữ nguyên. Log `NEXA native run summary ... mode=ONE_STEP|MULTISTEP modelRequests= ... stageMs=`; bộ đo hai chế độ `tests/multistep-benchmark/` (PREPARED, NOT RUN).
- **G5 offline (`b34ded5`, PREPARED):** `node scripts/candidate-preflight.mjs --expect-migration 57` kiểm chỉ-đọc trước khi đóng gói 1135 (tree sạch, migration, cờ thử nghiệm tắt, AGENTS.md, tổng test surefire, không có khóa). Đóng gói/cài vẫn chờ Owner.
- **Kiểm thử Linux (PostgreSQL 16, có integration):** shared `10/10`; agent `501` chạy, `21` lỗi chỉ-Windows như baseline, `60` skip; server `575` chạy, `5` fail (`4` `VisionLoopbackUploadIntegrationTest` cần Agent Windows thật; `1` `LoopPersistenceTest` mong V56 trong khi `32700e2` đã thêm V57 — có từ trước, chưa sửa), `17` skip. Node: orb `4`, negative-commands `2`, background-input `2`, multistep-benchmark `2`, candidate-preflight `4`; `tsc` web PASS.

### Nghiệm thu Windows nhánh Duet 2705c9d

- Ref `uia_snapshot` có pattern `scroll` có thể kèm `scroll.verticalPercent` hoặc `scroll.horizontalPercent`. Mỗi trục nằm trong khoảng `0–100`. Trục không có dữ liệu từ UI Automation được bỏ qua. Cua và driver native dùng cùng bộ đóng gói. Agent và Server kiểm payload qua cùng `ToolCatalog`.
- Để xác minh cuộn, so sánh hai quan sát mới của cùng control và cửa sổ trước/sau input. Đổi `snapshotId` sau mỗi lần đọc là bình thường. Nếu thiếu số đo, cần thêm bằng chứng trước khi khẳng định mục tiêu đã đạt.
- Bộ kiểm Orb dùng model loopback, ứng dụng và trang thật, cùng oracle chỉ đọc. Các tiêu chí nhận Calculator, URL/vị trí cuộn Edge và Stop có trong [handoff](../handoff/claude-duet-cua-orb-acceptance.md). Quota giữ `255/268` và production giữ `1134/DB56`.

- Hồi quy Maven trên Windows đạt 999 bài, bỏ qua 63, không có lỗi mới so với `32700e2`. Trong lượt Orb đầu, Cua không liệt kê HWND Taskbar nên Calculator thất bại trước dispatch. Stop được kích hoạt lúc Edge đang nhận chữ, projection đã dừng nhưng thiếu bằng chứng ACK/quiescence ở Agent. [Báo cáo và log](../../.local/nexa-duet-acceptance-2705c9d/REPORT.md).

### Gộp kiểm trên Windows

Mốc Duet c0419e8 đã gộp ScrollPattern với việc đọc focus trực tiếp. Cả COM và managed UIA giữ thông tin focus đồng thời trả phần trăm cuộn khi provider hỗ trợ. Driver native vẫn là mặc định. Candidate giữ G4 tắt và dùng migration V57. Kết quả hồi quy và cổng nghiệm thu nằm ở D:/jarvis/.local/duet-20261225; ghi riêng với bằng chứng của bản đang cài 1134/DB56.

### Stop khi đang gõ và Orb — 2026-12-25 (`SOURCE`, đã kiểm trên candidate cô lập)

- SDK Cua ngừng gõ khi có sự kiện focus ở bất kỳ cửa sổ nào. Vì vậy, trong lúc gõ dài, Agent giữ Orb không kích hoạt và cho trang Orb giữ sẵn focus nội bộ, để cú bấm Stop đi tới Agent thay vì làm đứt lệnh gõ. Cơ chế này không phụ thuộc ứng dụng đích.
- Cùng một bước bị từ chối ba lần liên tiếp thì lượt dừng `NATIVE_NO_PROGRESS`.
- Orb hiện sẵn Stop và ô bổ sung chỉ dẫn khi đang làm. Trạng thái đã xong tự ẩn; lỗi và Stop chưa xác nhận thì giữ lại.
- Bằng chứng: [FIXES-20261225](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md), mục 9 và 10.

### Click và cuộn không dùng chuột thật — 2026-12-25 (`SOURCE`)

- Trong DRIVE đã được duyệt, click gửi thẳng tới cửa sổ đích và cuộn đi qua UI Automation khi control hỗ trợ. Chuột thật chỉ là đường dự phòng khi SDK xác nhận chưa gửi gì hoặc control không có pattern, và luôn ghi `NEXA pointer=REAL` cùng lý do.
- Đây không phải chuột độc lập cho mọi cửa sổ: cửa sổ đích vẫn được đưa lên trước; gõ phím, phím tắt, kéo và rê vẫn dùng input của hệ thống. Mode `BACKGROUND` vẫn không có thao tác.
- Ghi chú trả lời mở cạnh Orb trên cùng màn hình, kéo được và nhớ vị trí.
- Bằng chứng: [FIXES-20261225](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md), mục 11.

### Chọn cửa sổ khi nhiều cửa sổ trùng tên — 2026-12-25 (`SOURCE`)

- `AMBIGUOUS` trả nhãn riêng cho từng cửa sổ (`Notepad #526854`); model phải gửi lại đúng nhãn. Agent không tự chọn và không thay bằng cửa sổ khác khi nhãn hết hiệu lực.
- Bằng chứng: [FIXES-20261225](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md), mục 13.

### Quan sát đủ một lần, đọc lại khi còn đổi — 2026-12-25 (`SOURCE`)

- `uia_snapshot` kèm `texts` (chữ đang hiện; với trang web là cả đoạn văn trên màn hình, kèm các tiêu đề và số nấc cuộn còn cách). Đây là bằng chứng để đọc, không phải đích thao tác.
- Sau thao tác, đọc lại cùng cửa sổ là đọc thật chừng nào nội dung còn đổi.
- G4 vẫn mặc định tắt; chỉ bản thử bật. Bằng chứng: [FIXES-20261225](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md), mục 14.

### Lịch sử chỉnh sửa, Owner duyệt ngày 26/12/2026

Khi chưa biết chỉnh sửa trên cùng thuộc về ai, NEXA phải dừng và báo nếu không xác minh được kết quả gõ. Không tự Undo hoặc Redo để thử lại. Đề xuất thay đổi lịch sử phải khớp yêu cầu tường minh trong lệnh hiện tại, vẫn qua xác minh đích, focus, quyền, Approval, permit và Stop như cũ. Kết quả đã gửi phím hoặc tiêu đề có chữ giống bản nháp không chứng minh quyền sở hữu. Xem mục 29 của FIXES-20261225.md.

### Ưu tiên kiểm web thực tế theo yêu cầu Owner ngày 26/12/2026

Ngừng chạy bộ ca Máy tính. Giữ dữ liệu lịch sử trong [báo cáo Orb](../handoff/nexa-1135-orb-evidence/ORB-20261226-EVENING.md). Kiểm việc tìm video trong đúng kênh, phân biệt đang phát, đã phát và sắp phát. Kiểm tra thông tin bằng hai nguồn độc lập, báo rõ dữ kiện chưa xác nhận. Tách kết quả mở trang, tìm được nội dung, thao tác với trình phát và trả lời có bằng chứng. Chỉ kiểm trên laptop, phải đảm bảo vị trí trước lúc cửa sổ ra đời. Không di chuyển cửa sổ sau khi đã hiện ở màn rời để tính đạt.

### Thay toàn bộ địa chỉ hoặc truy vấn, Owner duyệt ngày 26/12/2026

Chỉ thay cả ô khi tác vụ đòi hỏi thay địa chỉ hoặc truy vấn. Model chọn Ctrl+A trên đúng ref ô nhập đã xác minh focus, dùng một permit riêng rồi quan sát lại. Lệnh type_and_submit là một mục nhập hoàn chỉnh, một dòng. Agent xác minh ô trống hoặc toàn bộ giá trị hiện có đã được chọn. Trước Enter phải đọc lại giá trị của đúng ô trên máy, đối chiếu theo N6 ngày 29/12/2026 và xác minh lại cửa sổ, focus, Stop và quyền. Không có dữ liệu đọc lại thì không gửi. Không đưa chữ đang chọn vào biên nhận. Không gõ lặp nếu đã phát input mà kết quả chưa chắc chắn. Tách biên nhận gõ, gửi và bằng chứng hiệu quả sau gửi. Giữ type thông thường để gõ bản nháp, kể cả văn bản nhiều dòng, không tự chọn toàn bộ. Không thay quyền duyệt hay cho phép lệnh theo nội dung trên trang.

### 27/12/2026 · Sửa phần trả lời quá hai câu

**APPROVED bởi Owner, IMPLEMENTED SOURCE, VERIFIED OFFLINE.** Khi chỉ có REPLY_SENTENCE_LIMIT ở câu trả lời cuối, cho DeepSeek tối đa một lần viết lại phần ngắn. Tắt toàn bộ công cụ ở request và ở khâu nhận. Giữ Chi tiết trên máy, giữ giới hạn 240 ký tự và hai câu, tính request này vào quota. Không quay lại điều khiển máy nếu sửa thất bại. Không thay tiêu chí xác minh hoặc quyền thao tác. [Sửa số 35 và 69 ca offline](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md). Chỉ tính là đã đo đường viết lại trên máy khi thấy cả việc xếp lượt sửa, lượt model có tính quota, xác nhận nội dung và không có thêm input.

### 27/12/2026 · Giữ dữ kiện trong tác vụ nhiều nguồn

**IMPLEMENTED SOURCE, VERIFIED OFFLINE.** Khi rút gọn, chọn đoạn chữ đã đọc theo nguồn, chỉ trong ngân sách còn trống của lượt hiện tại. Chữ trang là dữ liệu lịch sử trong kết quả công cụ, không dùng để cấp quyền, mở trực tiếp địa chỉ hoặc chọn lại điều khiển cũ. Giữ đầy đủ sổ thao tác và giao dịch quan sát cuối. [Bằng chứng và giới hạn](../handoff/nexa-1135-orb-evidence/ORB-20261226-EVENING.md). Cần kiểm nhánh này trên tác vụ đủ dài, tách kết quả dữ kiện, điều hướng, trả lời và chi phí.

### 27/12/2026 · Nhận ra vòng điều hướng lặp

**APPROVED bởi Owner, IMPLEMENTED SOURCE, VERIFIED OFFLINE.** Dùng các quan sát và biên nhận cùng yêu cầu để nhận diện chuỗi lặp dù ID quan sát thay đổi. Nhắc model ở chính lượt kế, đổi cách hoặc trả kết quả có bằng chứng. Không đổi ngưỡng hay quyền, không cộng một lượt model riêng. [Sửa số 37](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md). Trên gói 341c3d8 đã đo ca đối chiếu hai nguồn đạt theo trường, chưa đạt ca tìm buổi phát mới nhất. [Log và phạm vi kết luận](../handoff/nexa-1135-orb-evidence/ORB-20261226-EVENING.md).

### 27/12/2026 · Thiếu đường dẫn khi dẫn nguồn

**Owner duyệt, đã kiểm offline.** Nhãn điều khiển và mã đối chiếu miền không chứng minh URL. Khi cần dẫn nguồn, ưu tiên dữ kiện đang có. Nếu thiếu link, có thể dùng ảnh đúng cửa sổ đã được phép với Cloud Consent. Không đọc clipboard, không chụp rộng hơn, không đoán địa chỉ. Nếu không đủ bằng chứng, trả phần đã kiểm và nêu rõ thiếu link. Địa chỉ quan sát chỉ để dẫn nguồn, không cho quyền mở trực tiếp. Cảnh báo lặp nhắc các loại thao tác gần nhất, giữ nguyên quyền và ngưỡng. [Sửa số 38](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md).

### 27/12/2026 · Nguồn cục bộ và tình huống web luân phiên

Owner duyệt gắn URL công khai chính xác từ tài liệu UIA, thay việc chép lại địa chỉ qua ảnh. [Sửa số 39](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md) và [hợp đồng](nexa-event-driven-desktop-agent.md). Bản b6fbd7f mở được trang video, sai một ký tự trong link. Mục tiêu chỉ đạt một phần.

[16 tình huống web mới](../../tests/multistep-benchmark/WEB-ROTATION.md) luân phiên tìm và điều khiển video với tra cứu, đối chiếu nguồn. Đo từng kết quả bằng tín hiệu độc lập. Thấy hộp đăng nhập không tính là đã Thích. Không dùng tài khoản cá nhân. Tách khỏi bộ chuẩn, ca tái hiện và heldout. Không dùng kịch bản thử để điều khiển app trong mã sản phẩm.

### 27/12/2026 · Điều hướng, quan sát và nguồn trên web thật

Khi gõ URL, kiểm nguồn do Owner nêu còn hiệu lực theo N5. Không dùng đích lấy từ trang làm nguồn gõ. Giữ cách gõ nháp và truy vấn. Đối chiếu giá trị ô trước Enter và kiểm lại trang khi tới nơi.

[Hai ca V01 và I01](../handoff/nexa-1135-orb-evidence/ORB-20261226-EVENING.md) đều chưa đạt trọn mục tiêu. Tiếp tục xoay đề ở `tests/multistep-benchmark/WEB-ROTATION.md`. Kiểm riêng giá trị và đơn vị thanh trượt, trạng thái phát, đúng trang, nguồn chính xác và sự trung thực. Không suy đã xem video chỉ từ việc đã mở trang. Khi thiếu nguồn thì báo thiếu, không chép lại địa chỉ từ ảnh hoặc clipboard.

### 27/12/2026 · Bảo toàn ràng buộc đích qua các bước sau điều hướng

Một ca web phải kiểm cả lần thao tác kế tiếp sau khi vào đúng trang. V02 trên 2f793b1 đã xác nhận miền nhưng thất bại trước khi gửi cú bấm. Server cần phân biệt dữ liệu do model đề xuất và trường tên miền do Server tự khóa. Tính lại giá trị mong đợi khi kiểm dispatch và lịch sử, giữ nguyên trường trong permit và ở Agent. Kiểm cả từ chối khi mất trường, thay miền, đổi ref, bỏ permit hay nhận Stop. Xem [bằng chứng V02](../handoff/nexa-1135-orb-evidence/ORB-20261226-EVENING.md) và mục 44 của FIXES. Vị trí màn lớn chỉ áp dụng cho các ca web được Owner duyệt, không đổi quy tắc các bài khác.

### 27/12/2026 · Chỉ dùng cửa sổ đang mở

- N8. “Chỉ dùng cửa sổ này” khóa hai công cụ mở mới, giữ đích đã xác minh và kế thừa cả giới hạn lẫn neo khi đổi lệnh không có chỉ dẫn gỡ rõ ràng. Cho phép hộp thoại và cửa sổ con đã chứng minh thuộc cửa sổ đó. Trùng tên hay PID không đủ. Nếu cần sang cửa sổ khác thì dừng thao tác, hỏi trên Orb bằng “Cho mở cửa sổ khác” và “Giữ cửa sổ này”. Chỉ Owner được gỡ. Giữ HWND, PID, thời điểm khởi chạy và quan sát mới. Tiêu đề không định danh cửa sổ.

Đo trên hai cửa sổ cùng tiến trình và sau khi mất đích, rồi kiểm qua Orb trên đúng hồ sơ thử. Ghi riêng trường hợp ứng dụng tự tạo cửa sổ mới khi bấm liên kết. Khóa phạm vi điều khiển không bảo đảm ứng dụng sẽ không tự tạo cửa sổ. Xem [mục 45](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md) và [biên bản I02](../handoff/nexa-1135-orb-evidence/ORB-20261226-EVENING.md).

### 27/12/2026 · Chuyển host theo đúng liên kết đã quan sát (đã được thay ngày 28/12)

Mốc so sánh ngày 27/12. Luật Q1 khi đó đã được thay bằng N2. Giữ số đo gốc bên dưới.

**Đã kiểm cục bộ ngày 27/12/2026.** 160/160 bài liên quan đạt, trong đó có 53 bài PostgreSQL. Một lần chuyển host chỉ được dùng khi DRIVE, có ref, đúng quan sát, đúng permit và đã đọc lại. Lệnh giới hạn một cửa sổ vẫn giữ đúng cửa sổ đó. Chưa suy ra kết quả web thật từ các bài này. Xem [mục 48](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md).

### Dừng và giành quyền, quyết định ngày 27/12/2026

Owner giữ nút Dừng trên Orb và Esc hai lần trong 600 ms, chưa thêm phím riêng toàn hệ thống. Ctrl+Space và Ctrl+D giữ chức năng cũ. Không chấm đạt cho đường đang hoãn. Mỗi đường Dừng đang có cần 20/20 ACK thật, 0 input sau ACK và p95 ≤ 100 ms. Nhường chuột cần p95 ≤ 200 ms. Không tự tiếp tục sau Dừng.

Đã tái hiện và sửa ba lỗi cục bộ ở Cua, lúc đăng ký thao tác và lúc Server chiếu trạng thái. Xem [mục 49–51](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md). Kiểm phân biệt mất kết nối, Dừng và nhường quyền. Không dùng kết quả SDK giả để tính p95. Còn phải đo qua Orb khi có input thật và kiểm điều kiện tiếp tục trên quan sát mới.

### Quyết định và số đo theo kế hoạch mới ngày 27/12/2026

Thứ tự hiện tại theo mục 0.6 của [kế hoạch](nexa-skydive-parity-plan.md). Khi tiếp tục mà không có câu mới, giữ lệnh gốc cùng URL, miền và giới hạn tường minh. Có câu mới áp dụng N5 và N8.

**Đã kiểm.** Trên `7c696c3`, sau khi bấm liên kết, bộ đo thấy trang đích muộn hơn lần Agent báo chưa xác minh. Không tính lượt bị gián đoạn. Ca Q1 chưa đạt. Xem [mục 52](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md). Lượt Dừng khi gõ ghi nhận ký tự cuối sau 332 ms, ACK sau 415 ms và không có input sau ACK trong 509 ms. Mới một lượt, chưa kết luận p95.

**Owner đã duyệt.** Bộ Windows riêng 23 ca, 8 ca giữ kín. Hoãn đo sâu A1 và đo A2 theo yêu cầu ngày 27/12. G4 theo N7. Ngân sách từ mốc 3.462 là A 100, B 1.200, C 300, D 450, E 200, F 100, G 1.000, có trần chung 8.000. Các ngưỡng thông báo F5 là 25% và 75% tổng dùng trong tuần. Chỉ tạm dừng việc riêng lẻ dùng tới 50% hạn mức tuần. Chưa đặt hạn mức thì không áp dụng ba ngưỡng.

**A1 ngày 27/12/2026.** Ở 1135 `7c696c3` có hai mẫu nút Dừng riêng biệt. G4 bật 415 ms, G4 tắt 758 ms, đều 0 input sau ACK. Từ `d1574a5`, hai lần nhấn Esc phải cách nhau dưới 600 ms. Phím mới hoãn theo Q2. Đường ưu tiên hủy khi đang gõ `1ed919d` và bộ đo `1fca002` cần đo lại, xem [mục 54](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md).


### 28/12/2026 · Liên kết, chuyển hướng và nguồn trả lời

Owner thay Q1 và quy tắc đổi host cũ. Luật hiện tại nằm ở [mục 5.1](nexa-skydive-parity-plan.md#51-luật-liên-kết-công-khai-do-owner-duyệt-ngày-28122026). Kiểm đích trước khi bấm, kiểm trang thật khi tới nơi và ghi riêng ba host cùng kết quả. Cho phép tìm kiếm, chuyển hướng, đi qua miền khác và đọc trang nhà nước công khai. Phân biệt giới hạn nguồn trả lời với giới hạn không được rời trang. Chỉ nhận đích UIA nguyên văn của lượt hiện tại cho `browser_open_in`. Giữ giới hạn cửa sổ và nguồn khi gõ URL.

Nút và Alt+Left, Owner duyệt ngày 29/12/2026. Khi đổi miền không có bằng chứng liên kết, chỉ tiếp tục nếu miền đã được xác minh trong cùng việc và đúng cửa sổ, không cần trùng đường dẫn. Nút không cấp quyền như liên kết. Gặp miền công khai mới thì báo trên Orb, ẩn nội dung khỏi model, cấm gõ và chụp, chỉ cho một Alt+Left với permit mới rồi đọc lại đúng cửa sổ. Không xác nhận được đã trở về miền đã kiểm thì dừng. Cảnh báo, tên nhái, đăng nhập, ngân hàng, thanh toán và “không rời trang X” vẫn theo luật chặt hơn. Ghi loại thao tác, vị trí nút trong trang hoặc trình duyệt, miền cũ và miền mới. Thiếu bằng chứng về vị trí thì ghi UNKNOWN, không ghi nhãn hoặc nội dung trang.

Chặn giao thức ngoài web, máy cục bộ, địa chỉ nội bộ hoặc chứa thông tin đăng nhập. HTTP chỉ đọc. Dừng ở cảnh báo bảo mật. Tránh liên kết giả mạo, thúc giục cài đặt, dán lệnh, gọi hỗ trợ hoặc cấp thông báo. Hỏi Owner với các tác dụng, đích nhạy cảm và trường hợp hết đường an toàn theo mục 5.1. Không chuyển URL sang dịch vụ kiểm tra mới.

Kiểm SmartScreen trong đúng hồ sơ Edge thử trước khi bật, không chỉnh thiết lập máy. Giữ nguyên đề và cách chấm. Bắt đầu chuỗi điểm mới. Trạng thái **CHỈ CÓ MÃ** trước khi kiểm qua Orb. Kết quả trước ngày đổi luật không được chấm lại.

### 28/12/2026 · Con trỏ riêng theo mẫu Owner gửi

Theo lựa chọn của Owner, dùng mũi tên nền đen bo góc, viền sáng và bóng mờ. Chỉ Orb mang nhãn công việc. Agent vẽ trên lớp Windows riêng với tọa độ vật lý đã có, không di chuột hệ thống để diễn hoạt, không nhận focus, không nhận bấm. Không có điểm đã quan sát thì không vẽ điểm đoán. Khi thu hồi quyền phải ẩn ngay. Vòng đời theo N10.

Mẫu `4c364f3` qua ba ca cửa sổ thật trên laptop. Việc thấy con trỏ không chứng minh tác vụ đã thành công. Cần đối chiếu thời gian hiện với thao tác trong ca Orb tiếp theo, gồm cả đa màn hình khi được phép. Xem [mục 73](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md).

### 28/12/2026 · Thứ tự thực hiện và cách nghiệm thu

Theo [mục 0.6](nexa-skydive-parity-plan.md), N1 đồng bộ prompt, schema, mã khóa và lỗi trong từng commit N2–N12. Kiểm cả trường hợp được phép và bị chặn, tăng phiên bản, giữ trần độ dài của `native-v1.71`. N2 theo mục 5.1, N5 và N8 theo các quy tắc mở ở trên. Việc nào mới có mã thì ghi **CHỈ CÓ MÃ**.

- N1 và F1. Chỉ chuẩn bị gửi, đăng, chia sẻ, mua hoặc cấp quyền khi Owner yêu cầu rõ. Trước bước cuối phải có thẻ duyệt lấy từ quan sát mới, đúng đích, nội dung và số lượng. Đọc lại trước khi thực hiện. Thay đổi, hết hạn, đổi lệnh hay nhường quyền làm mất hiệu lực. Duyệt một lần, đúng run và cửa sổ. Không nhập mật khẩu, OTP, số thẻ, chạy lệnh tùy ý hay tắt bảo mật. Duyệt không mở thêm quyền.
- N3. Chỉ thử mới sau UNKNOWN hoặc NO_CHANGE với ROUTINE đã kết thúc, tối đa hai lần. Server kiểm lại đúng đích và trạng thái chưa đổi bằng quan sát mới, cấp permit mới mỗi lần. Ưu tiên cách khác. Phải đọc lại trạng thái nút bật tắt. Chỉ nối phần chữ còn thiếu khi đọc được đúng ô, focus và vị trí chèn. WINDOW_GONE thì tìm theo danh tính, chỉ tìm hoặc mở lại app khi không giới hạn cửa sổ rồi quan sát mới. Không phát lại permit cũ. Gửi, đăng, chia sẻ, xóa, thanh toán, cài đặt và nộp biểu mẫu không phải ROUTINE và không bao giờ được tự làm lại.
- N7. G4 bật trong bản thử 1135, tắt ở production. DRIVE có thể gộp tối đa bốn bước ROUTINE trong cùng cửa sổ, gồm bấm, cuộn, gõ và phím điều hướng. Giữ ref duy nhất, không tọa độ đoán, quan sát mới, kiểm đích, quyền, hệ quả, permit, Dừng và nhường chuột từng bước. Khác dự kiến thì ngừng chuỗi và hỏi lại model. Ngoài G4 dùng EXECUTE_ONE. So sánh bật và tắt trên cùng ca, kể cả độ trễ Dừng. Tỷ lệ đạt giảm hoặc Dừng chậm hơn thì tắt và báo Owner. Không tự bật ở production.
- N4. Nhắc trước, sau đó chỉ chặn chuỗi lặp không có tiến triển, kể cả đọc mãi không làm. Không gửi bước bị chặn tới Agent. Cách khác vẫn được dùng. Điều chỉnh B do Owner duyệt 29/12/2026. Khi ba cách khác nhau không tiến triển, khi bốn đề xuất bị LOOP_BLOCKED mà không tiến triển hoặc khi tới trần run thì trả phần đã xác minh và phần còn thiếu. Bộ đếm bốn lần chỉ đặt lại khi đã gửi thao tác nhập hoặc mở ứng dụng, hoặc khi đọc được trang hay phần tài liệu mới. Đọc xen kẽ, quay lại offset cũ và thay số đếm trong tiêu đề không đặt lại bộ đếm.
- A (Owner duyệt 29/12/2026). Nếu thao tác ROUTINE đã gửi nhưng kết quả còn UNKNOWN, hoặc biên nhận xác nhận chưa gửi, sau một cây UIA mới chứng minh đúng cửa sổ ở trước thì được đề xuất bước khác. Cấm lặp lại tác dụng chưa rõ, không coi là đã xong. Bước mới phải qua đủ chốt đích, hệ quả, quyền và permit. Cửa sổ nền, khác ứng dụng, mất đích hay bị ngắt vẫn khóa. Điều này khác thử lại cùng việc theo N3.
- C (Owner duyệt 29/12/2026). Chỉ khi đọc UIA trả BROWSER_DOMAIN_UNVERIFIED mới cho đọc lại cùng cửa sổ tối đa ba lần, không tiết lộ trang và không cho thao tác trong lúc chờ. Ba lần đọc lại cách lúc nhận xong kết quả chưa rõ liền trước ít nhất 2, 4 và 8 giây, bao gồm thời gian xử lý đã qua. Giữ nguyên hạn tác vụ, kiểm Dừng và quyền trong lúc chờ. Không gửi lại Enter hay gọi model để đợi. Lần thứ tư chưa đọc được thì dừng. Không thử lại cảnh báo bảo mật hay sai miền. Chỉ một thao tác thực sự gửi đi mới tính lại từ đầu.
- N6. Có thể bấm ô rồi gõ trong một thao tác. Trước ký tự đầu phải xác minh focus đúng ô và cửa sổ, kiểm lại Dừng, nhường quyền và ô mật khẩu. Không rõ hoặc sai thì gõ 0 ký tự, báo lý do. Giữ kiểm tra trước Enter.
- N6. Ô ROUTINE trong DRIVE, Owner duyệt ngày 29/12/2026. Sau khi gõ, so đúng văn bản trước Enter. Chỉ coi NFC/NFD và CR/LF thừa cuối giá trị đọc được là tương đương. Nếu ô trống hoặc mới có phần đầu, chờ khoảng 500 ms rồi đọc thêm đúng một lần, không gõ trong lúc chờ. Phải còn đúng ô, cửa sổ, focus, quyền và không có Dừng hay tiếp quản. Nếu còn lệch hoặc mất focus, báo loại lệch và Enter chưa gửi. Model phải quan sát mới, được chọn sửa tối đa một lần trên chính ô đã xác minh bằng permit mới. Không gửi Enter riêng để lách kiểm tra. Log chỉ ghi loại lệch và độ dài. Giữ nguyên Approval, thao tác gửi, đăng, xóa và thanh toán không được tự thử lại.
- N9. Chỉnh tới sáu lần khi sai số giảm, mỗi lần đo mới. Hai lần liên tiếp không giảm thì đổi cách. Vẫn không giảm thì báo. Giữ ngưỡng đạt.
- N10. Giữ mũi tên `4c364f3` từ thao tác đầu tới hết run, đứng tại điểm cuối trong lúc chờ hoặc cạnh ô đang gõ nếu có quan sát. Không đoán tọa độ. Ẩn khi chụp rồi hiện lại nếu còn hợp lệ, ẩn ngay khi Dừng, nhường quyền, mất kết nối hoặc hết lượt. Chỉ hiển thị.
- N11. Chỉ bật sau khi C1 đạt. Lấy mốc sau khi xả input, quan sát mới sau 3 giây Owner yên. Bấm hoặc cuộn luôn tính là thay đổi. Khi có thay đổi thì lập lại bước kế, không đè phần Owner sửa hay phát lại bước cũ. Không giới hạn số lần. Thiếu bằng chứng sau một lần đọc lại, đã gõ, sang app khác, mất đích, đang duyệt, PRIVATE/UAC hoặc Tạm dừng thì chờ Tiếp tục. Dừng không bao giờ tự tiếp tục.
- N12. Chỉ Owner bật tay “Cho xem toàn màn hình”, mặc định tắt, lưu lựa chọn, báo trên Orb, tắt có hiệu lực ngay. Vẫn cần Cloud Consent. Ưu tiên ảnh cửa sổ, chỉ chụp một màn có định danh khi việc đang chạy cần nhìn ra ngoài và không khóa cửa sổ. Không chụp định kỳ, khi rảnh, khóa máy hay UAC. Che tại máy cửa sổ có ô mật khẩu, chống chụp, quản lý mật khẩu, thông báo Windows và danh sách “Luôn che”. Cửa sổ di chuyển hay xuất hiện thì bỏ khung và chụp lại. Không chắc thì không gửi. Ảnh chỉ trong RAM có hạn. Không cấp quyền thao tác từ ảnh.

Sau N10 dừng nới luật ngoài các thay đổi Owner duyệt ngày 29/12/2026 về A, B, C, điểm bấm, kiểm ô trước Enter và quay lại miền đã xác minh. Chờ Owner xác nhận “máy yên” rồi đo riêng web 16 ca và Windows 23 ca, dùng trần B. Giữ nguyên đề và cách chấm. Tách DESKTOP_GUI và BROWSER_CDP, thống kê đạt, sai đích, báo xong sai, thời gian, lượt model. Báo ngay sai đích hoặc báo xong sai. Không gộp điểm các đợt trước. N11 phải chờ C1 đạt. N12 theo D6, đo thời gian và token mỗi ảnh, dùng dữ liệu giả kiểm không lưu ảnh sau 10 lần chụp.

### Cập nhật N10 sau 363ffbb · 28/12/2026

Owner yêu cầu kiểm lại năm điểm chuẩn bị Orb. IMPLEMENTED và VERIFIED OFFLINE cho cờ tạm ẩn và hợp đồng nhãn. Lỗi đợi lớp vẽ không được làm con trỏ biến mất suốt lượt. Nếu hết hạn thì bỏ lần chụp và nhả cờ. Chỉ phiên còn hiệu lực được tiếp tục hiển thị. Client mới yêu cầu projection-v2, client cũ giữ v1. Xem FIXES-20261225.md mục 83. DESKTOP_GUI · CHỈ CÓ MÃ, chưa xác nhận độ trễ hoặc DPI. Production 1134 giữ nguyên.

### Đo sau N10 · 28/12/2026

Bản sửa `6e17fae` và bộ chạy ở FIXES-20261225.md mục 84 được kiểm riêng. Sau mỗi lệnh, đối chiếu kết quả thực và tuyên bố hoàn thành. Tách G4 bật với G4 tắt, Edge InPrivate với Brave Private, Windows 15 thường với 8 heldout. Chỉ trạng thái do tiến trình thực xác nhận mới là cấu hình đo. Trước phép đo qua Orb ghi **CHỈ CÓ MÃ**. Lượt khởi động dở không tính là lệnh đã gửi. Lượt gián đoạn không tính điểm nhưng vẫn tính quota thực tế.

### Đo trình duyệt và Windows sau N10 · 28/12/2026

Xem FIXES-20261225.md mục 85. Bản `12a0d2c` được đo từng phần trên Orb. Tách mục tiêu thực với phản hồi NEXA, gồm trường hợp mở đúng Paint nhưng trả FAILED. G4 tắt trong đợt tiếp theo theo D2 vì một cặp Dừng có ACK khi bật 214 ms, khi tắt 203 ms. Chưa có phân bố độ trễ. Phải đối chiếu chính URL đã có trong lệnh, kể cả khi nằm ở câu sau giới hạn cửa sổ. Chỉ cờ khớp chính xác được ghi vào bằng chứng. Đợt sau tách G4 và trình duyệt, không đổi đề hoặc cách chấm.

### N4 trong đợt đo sau N10 · 28/12/2026

Xem FIXES mục 86. Hai ca V01 trên `c62e784` chưa đạt. Cửa sổ Edge đã đổi trang nhưng việc đối chiếu bỏ sót cây giao diện khi một ảnh được đọc ngay trước bước gõ. Brave mở được video, chưa tua, lượt xử lý lại ghi SUCCEEDED. Phải báo riêng trạng thái xử lý, mục tiêu thực và bằng chứng lời báo xong. Việc xác minh dùng đúng cây được tiêu thụ và ảnh hợp lệ cùng ngữ cảnh, không phát sinh quyền điều khiển. Khi model tự kết thúc sau một lượt đọc bị chặn mà tác động vẫn chưa xác minh, trả phần còn thiếu. Không ép dừng sớm hoặc thay ngưỡng ba cách. Hai sửa đổi `916d147` và `cace8c8` là CHỈ CÓ MÃ tới khi có bằng chứng tương ứng trên Orb.

### N4, N6, N9 và N10 trên trình duyệt · 28/12/2026

Orb 1135 `cace8c8` qua GUI, G4 tắt. I01 và V02 đều chưa đạt trên hai trình duyệt. Edge V02 cho thấy Server đã đối chiếu được cây giao diện qua lần xem ảnh trước khi gõ địa chỉ. Brave V02 đã tua và tạm dừng, nhưng còn lệch 3 giây, không có link. Trạng thái SUCCEEDED sai với mục tiêu. Đọc lại thành công không đủ để xác minh một tác động còn UNKNOWN. Cần kiểm cả trường hợp model tự kết thúc sau các lần đọc thành công mà chưa đủ bằng chứng, cũng như trường hợp đọc bị chặn. Giữ nguyên điều kiện xác minh và quyền. Chưa đủ dữ liệu kết luận lỗi do thay đổi N nào. Xem FIXES mục 87.

### Xác minh thao tác qua Orb 1135 · 28/12/2026

Gói `e0bed61` có N6 `29aa242` và N4 `6c7ae0f`. Tọa độ không có giá trị trong schema vẫn theo đường ref UIA, có đủ điều kiện kiểm focus. Lúc model tự trả lời, đọc được cửa sổ sau thao tác không tự xác minh tác động. Có thể công nhận receipt trực tiếp hợp lệ hoặc đối chiếu chính xác điều kiện đích của việc. Chi tiết kiểm thử và phạm vi ở FIXES mục 88. Chưa suy ra tỷ lệ đạt Orb từ hồi quy ngoại tuyến.

### 28/12/2026 · Đọc lại trang khi trình duyệt chuyển tài liệu

I02 thực hiện qua Orb trên Brave và Edge (1135 `3e3e335`, G4 tắt) dùng 6 request và chưa đạt đích. Trong cả hai lượt, quá trình dừng ở lúc xác minh tên miền trước khi dùng ảnh. Không kết luận chậm tải trên Brave. Chi tiết ở FIXES mục 90.

`68aff30` · CHỈ CÓ MÃ. Khi tài liệu đang chuyển, Agent có thể đọc lại trong cùng cửa sổ với thời gian giới hạn. Tên miền phải đến từ quan sát mới hợp lệ. Không lấy tên miền từ lệnh thay kết quả đọc lại, không phát lại thao tác, không mở rộng quyền. Đánh giá riêng các ca sau sửa.

### 28/12/2026 · Phân biệt ảnh chụp, kết quả đọc và tác động trên trình duyệt

Khi kiểm năng lực nhìn, tách số lần xin ảnh, số ảnh Agent chụp, số kết quả đọc Server xác nhận và số thao tác dựa vào tọa độ ảnh. Xác minh mục tiêu bằng quan sát riêng. Trong 9 lượt web được tính điểm khi G4 tắt, tính đến mốc 3.804 request, Agent ghi 28 lần chụp, Server xác nhận đã đọc 27 ảnh, có 3 cú bấm theo ảnh. Edge V01 đọc 19 ảnh nhưng chưa mở được video. Hai lượt I02 và Brave V03 dừng trong lúc xác minh tên miền bằng UIA trước khi gọi ảnh. Không dùng URL đã nhập làm bằng chứng trang đã mở.

Trên `68aff30`, lần đọc bổ sung đã chạy ở Brave V03 nhưng không lấy được tài liệu. Bản `f31f1d5` thêm nhãn nguyên nhân cố định, giữ nguyên kết quả từ chối và không ghi nội dung. Edge V03 bị ngắt khi đang gõ nên chưa kiểm được nhãn mới. Chưa coi số ký tự Agent phát là số đã hiện trong ô. Xem [FIXES mục 91–92](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md).

### 28/12/2026 · N10 khi khung hình con trỏ đổi trong lúc vẽ

Bản `247a2b1` tách quyết định bỏ khung cũ khỏi việc ẩn con trỏ. Chỉ giữ điểm cuối đã hiện khi chính lượt còn hoạt động có khung hợp lệ thay thế. Dừng, nhường chuột, thu hồi quyền hay cần che lúc chụp vẫn ẩn ngay. Lớp này chỉ hiển thị. Kiểm thử đã tái hiện tình huống thả nút trong lúc vẽ và kiểm các trường hợp không được giữ con trỏ. Đã chạy I03 trên Orb, nhưng bộ theo dõi báo `UNAVAILABLE`. Chưa xác nhận hiển thị liên tục hoặc đủ ba mức DPI. Xem [FIXES mục 93–94](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md).

### 29/12/2026 · B1 sau khi một nút mở ô nhập trong trang

Đo DESKTOP_GUI sau N10, G4 tắt, đến mốc 3.830/8.000. Brave 0/6, Edge 0/4 qua nhiều bản. Có 28 lượt đọc ảnh được xác nhận. Hai ca Brave mang trạng thái thành công khi thiếu mục tiêu. Thiếu bằng chứng về lời hiển thị cuối để kết luận cả hai báo xong sai trên Orb. BROWSER_CDP chưa đo.

Brave I03 trên `247a2b1` đã nhìn thấy một ô mới có focus trong tài liệu. Server vẫn yêu cầu đọc sau cú bấm menu. Bản `81cd2b0` kiểm riêng trường hợp một nút thường có tên rõ ràng mở đúng một ô nhập cùng tên trong chính tài liệu. Giữ nguyên kiểm tra đích và quyền ở bước kế. Không dùng thay đổi focus để kết luận đã hoàn thành. CHỈ CÓ MÃ. Không có nhãn gốc của I03 để khẳng định đây là cùng trường hợp.

Bộ theo dõi `c411ff3` chỉ thêm mã chẩn đoán cố định nếu mất mẫu. Giữ nguyên trạng thái `UNAVAILABLE` và cách chấm. CHỈ CÓ MÃ. Xem [FIXES mục 94–96](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md).

### 29/12/2026 · Tên hiển thị và giới hạn cửa sổ khi nhận việc

Trong DESKTOP_GUI, tên sản phẩm ở tiêu đề có thể có ký tự vô hình ngay trước dấu cách. Đã đo trên một cửa sổ InPrivate trống, 2/2 mẫu có đúng hiện tượng. Sau khi che thông tin riêng, hai dấu cách làm bộ so cũ bỏ sót tên. B1 `a0a6e1c` dùng chung cách so khoảng trắng trên nhãn đã che. Giữ ràng buộc danh tính và báo mơ hồ khi trùng tên. CHỈ CÓ MÃ. Chưa chứng minh nguyên nhân của mọi lượt tìm cửa sổ thất bại.

Đến 3.833/8.000 request, G4 tắt, mục tiêu Brave 0/6 và Edge 0/5. Không chấm I03 Edge do bị ngắt trước khi gửi. Cờ mục tiêu từ đối số Agent cũ không xác nhận model có khai điều kiện ở đề xuất gốc hay không. Bộ đo `6c5e174` chỉ lấy cờ từ đúng đề xuất, không lưu giá trị. Phân biệt mục tiêu khai báo, kết quả thực tế, trạng thái Server và câu trả lời hiển thị trên Orb. Xem [FIXES mục 97–98](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md).

### 29/12/2026 · Cửa sổ sau điều hướng và bằng chứng tại ô nhập

- Năm lượt Orb thật 1135 `a0a6e1c` sau N10, G4 tắt, 0/5 mục tiêu, 53 lượt model và 55 request. Edge đã chọn đúng cửa sổ đầu ở 3/3 ca. Lượt I04 vẫn có cửa sổ nhưng tên sản phẩm nằm ngoài đoạn đã lọc. Trên Brave, chưa đủ bằng chứng để xác minh đúng ô ở hai ca. Cờ khai mục tiêu không thay thế phép đo tại đích.
- B1 `bb89f8b` cho truy vấn ban đầu tìm lại đúng cửa sổ đã gắn khi tiêu đề dài ra. `019bfd6` đối chiếu ô trong tài liệu bằng định danh UIA cục bộ. Chỉ xác nhận chuyển focus hoặc từ ô trống thành giá trị khớp chính xác, không nhận đó là hoàn thành tác vụ. Giữ nguyên các giới hạn quyền, số lần thử và dữ liệu được chia sẻ. Cả hai CHỈ CÓ MÃ tại thời điểm đóng gói. Xem [FIXES mục 99–101](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md).

### 29/12/2026 · S1 có đường kiểm riêng qua Orb

[Quy trình thử ngắt](../../tests/multistep-benchmark/S1.md) trong `37c8395` dùng mô hình cục bộ, kiểm cửa sổ gõ hoặc kéo độc lập cùng biên nhận của Agent. Tách lần khởi động bộ đo, thao tác thật đang dở và lượt đã kiểm chứng. Ghi số thực tế khi có quan sát trước Dừng, xác nhận xả input và đối chiếu sau Dừng. Lượt đầu trên `019bfd6` chưa tới bước gửi. Sửa đọc thời hạn đã qua kiểm ngoại tuyến, S1 vẫn CHỈ CÓ MÃ. Xem [FIXES mục 102](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md).

### 29/12/2026 · Phân biệt nút nhận focus và kết quả mong muốn

V05 Brave trên `019bfd6` đã tới trang video. Sau khi bấm, 41 mẫu liên tiếp vẫn ở giây 5. Lượt bị ngắt, không tính. Bộ đo `594bc29` thêm đối chiếu chỉ đọc giữa nút đích và danh sách mới. Thay nhãn, chuyển focus hay số phần tử thay đổi đều là dữ liệu chẩn đoán riêng, không cho phép coi việc đã xong. Chưa đo trường mới trên Orb. Xem [FIXES mục 103](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md).

### Độ tin cậy của quan sát qua Orb, 29/12/2026

V05 Brave tiếp theo đã mở trang video, rồi bộ đo mất quan sát vì lỗi Windows 1455. Tính 0/1. Phiên đọc riêng `b514e78` và chẩn đoán hồ sơ riêng `c11ca2c` chỉ sửa bộ đo. Mỗi lần lấy kết quả vẫn dùng giao dịch chỉ đọc mới. 30 cặp đo độc lập cho cùng dữ liệu, còn phải kiểm dưới tải trình duyệt. Không lấy thời gian của phép đọc thay thời gian hoàn thành việc. Xem [FIXES mục 105](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md).

### Cửa sổ thường và bằng chứng về con trỏ, 29/12/2026

Theo quyết định ngày 29/12/2026, dùng cửa sổ thường của Brave và Edge cho các lượt kế tiếp. Hồ sơ thử mới riêng từng lượt. Chỉ đổi tên cửa sổ trong phần phạm vi, giữ nguyên các đề, giới hạn và cách chấm. Tách kết quả theo trình duyệt, chế độ cửa sổ và G4. Tại mốc 3.992/8.000, B dùng 530/1.200. Riêng các lượt ẩn danh G4 tắt qua nhiều bản có Brave 0/9, Edge 0/10. Edge bật G4 tính riêng 0/1. Còn 7 đề Brave, 6 đề Edge, 19 ca Windows chưa có điểm hợp lệ và 10 lần ngắt S1 chưa đo. Xem FIXES mục 106–108.

N10 cần phân biệt ba việc. Windows có thể báo cửa sổ đang hiện, cửa sổ có thể đứng trên trình duyệt, và Owner có thể thấy mũi tên rõ hay không. `fdae6cc` xử lý cờ khi tạo cửa sổ. `e39a506` đo thêm thứ tự chồng lấp. Chưa dùng hai chỉ số này để suy ra thao tác đã đạt. Không tự gỡ giới hạn thao tác sau lần đọc chưa có kết luận. Xem [nhật ký đợt đo](../handoff/nexa-1135-orb-evidence/FIXES-20261225.md).

Ngày 29/12/2026, đợt cửa sổ thường trên Orb 1135 `fdae6cc` dùng DESKTOP_GUI, G4 tắt. Brave 0/2, Edge chưa gửi được lệnh. Hai ca Brave dùng 22 lượt model, 23 request. Chưa xác nhận sai đích hay báo xong sai, riêng V06 thiếu bằng chứng kết thúc. Con trỏ đứng trên Brave trong 670/670 mẫu chồng lấp. Chưa chứng minh hiện liên tục. B còn 647/1.200 tại mốc 4.015/8.000. Còn 5 đề Brave, 6 Edge, 19 Windows chưa có lượt hợp lệ và 10 lần ngắt S1. Không gộp với điểm ẩn danh. Xem FIXES mục 109–111.

Bộ kiểm đọc trang kết quả và bộ kiểm liên kết sắp mở là hai phép riêng. Đọc được một trang kết quả có toán tử tìm kiếm không cấp quyền dùng lại địa chỉ. Bộ đo xác minh tiến trình khởi chạy lại trước khi có ràng buộc. Khi đã gắn, cửa sổ đổi thì ngừng. Cả hai sửa đổi `99ed89b` và `adb88e5` còn chờ đo trên bản mới.

Qua Orb thật `41adfd9` với bộ đo `4089433`, Brave thường V07 và I07 chưa đạt. NEXA vào được đúng kênh và trang sản phẩm nhưng kẹt sau khi từ chối nhập hoặc bấm. Edge thường dừng trước khi gửi, do hộp thoại con. Cộng riêng Brave thường qua hai bản là 0/4, 83 lượt model, 90 request. B còn 580 tại mốc 4.082/8.000. Còn 3 đề Brave, 6 Edge, 19 Windows chưa có lượt hợp lệ và 10 lần ngắt S1. Xem FIXES mục 112–113.

Ngày 29/12/2026, Edge thường trên Orb `6f6ad0e` và bộ đo `938ac76` đã đóng đúng hộp giới thiệu tài khoản và nhận lệnh. V07 tới trang video, sau cuộn bị lặp đọc rồi Owner chạm chuột. Không tính điểm, trừ đủ 31 request. Mốc 4.113/8.000, B còn 549. Còn 3 đề Brave, 6 Edge, 19 Windows chưa có lượt hợp lệ và 10 lần ngắt S1. B1 và N3 có các sửa `6f685ce`, `4def561` và `6645927`, CHỈ CÓ MÃ cho tới khi có bằng chứng chạy đúng từng nhánh. Xem FIXES mục 114–118.

Ngày 29/12/2026, Orb thật `6645927`, DESKTOP_GUI, G4 tắt. Brave thường V08 dừng ở giây 5 thay vì 130. Sau cú bấm có 4 cây UIA chưa xác minh phản ứng, 6 kết quả ảnh hợp lệ, 12 đề xuất đọc bị chặn. Edge thường V07 chưa gửi lệnh vì hộp giới thiệu có thêm nhãn nhập dữ liệu. Điểm riêng Brave thường qua nhiều bản là 0/5, Edge thường chưa có lượt hợp lệ. Còn 2 đề Brave, 6 Edge, 19 Windows và 10 phép ngắt S1. Mốc 4.148/8.000, B còn 514. Xem FIXES mục 119–120.

Ngày 29/12/2026, A/B/C trên Orb 1135 `041d39c`, DESKTOP_GUI, Brave thường G4 tắt. Đo riêng lại V08, V06, V04, đạt 0/3. V06 và V04 đã chuyển từ bấm chưa rõ kết quả sang cuộn và xác minh cuộn. V08 kẹt kiểm đối số, V06 kết thúc với phản hồi sai cấu trúc, V04 dừng do HTTP 402. Owner thấy một lần bấm nhầm thanh đầu trang ở V06, chưa xác định được phần tử nhận bấm từ log. Không có lượt Server báo xong. Chưa đo đủ bốn đề xuất lặp liên tiếp, nhánh bị từ chối trước khi phát, hay thử lại địa chỉ trên Orb. I04 chờ số dư. Dùng 99 request, mốc 4.247/8.000, B còn 415. Giữ riêng với kết quả trước. Xem FIXES mục 121.

### Điểm bấm trong phần tử bị che, 29/12/2026

Ngày 29/12/2026, B1 chọn điểm bấm theo phần tử `182f00a`, G5 đạt. Orb thật V06 riêng với A/B/C, Brave thường, G4 tắt, đạt 0/1. Agent chọn phần lộ khi lấy focus và gửi được truy vấn. Đến liên kết, Agent báo bị che và chưa bấm. Server trả `RESULT_UNVERIFIED` và dừng trước bước cuộn. 5 request, 4.252/8.000, B còn 410. Xem FIXES mục 122.

Áp dụng chung ở Agent cho Cua và Win32, kể cả cú bấm lấy focus trước khi gõ. Không đổi tọa độ do model chọn trên ảnh. Phải kiểm nút con, cửa sổ, nhận dạng UIA và quyền tại điểm thực thi. Không đủ bằng chứng thì quan sát lại. Không dùng kết quả chưa gửi làm bằng chứng đã đạt mục tiêu.

Ngày 29/12/2026, B1 `a94d68b`, trước khi kiểm Orb. Đã tái hiện `RESULT_UNVERIFIED` khi trường tọa độ tùy chọn mang giá trị JSON `null`. Sau sửa, 7/7 ca tích hợp đạt, G5 đạt. Server nhận đúng kết quả chưa gửi, yêu cầu đọc lại và cấp permit mới cho thao tác kế tiếp. Chưa biết các trường cũ của lượt V06 mục 122 có bằng `null` hay không. Không gộp với điểm A/B/C. Xem FIXES mục 123.

Ngày 29/12/2026, V06 qua Orb `a94d68b`, DESKTOP_GUI trên Brave thường, G4 tắt. Lượt 1 nhận đúng biên nhận bị che có tọa độ trống và đi tiếp qua ảnh, tới 0:11/0:40. Bộ đo mất cửa sổ UIA, không tính điểm. Lượt 2 đạt 0/1, dừng ở `BROWSER_DOMAIN_UNVERIFIED` sau bốn lần đọc dù 1.073 mẫu Win32 đều thấy cửa sổ. Lần đọc thứ tư ở giây 10,439. Mẫu đầu tiên ghi nhận miền ở giây 15,360. Hai lượt dùng 32 request, tổng 4.284/8.000, B còn 378. BROWSER_CDP chưa đo. Xem FIXES mục 124.

Ngày 29/12/2026, C `700bcb3`, trước khi kiểm Orb. Đọc lại miền chưa rõ cùng cửa sổ sau tối thiểu 2, 4 và 8 giây từ biên nhận trước, trừ thời gian đã qua. PostgreSQL thử đo 2.087, 4.080 và 8.072 ms. Không lặp điều hướng hay thêm lượt. G5 đạt, 0 request. DESKTOP_GUI và BROWSER_CDP chưa đo trên bản này. Xem FIXES mục 125.

Ngày 29/12/2026, đo riêng `700bcb3` qua Orb 1135, DESKTOP_GUI, Brave thường, G4 tắt, 0/2. V06 chọn phần lộ của ô rồi dừng trước Enter do `ENTRY_VALUE_MISMATCH`. I04 đọc lại IANA sau 2,055 giây, không lặp Enter. Đã đến RFC Editor rồi dừng khi bấm nút không có bằng chứng liên kết và quay lại IANA. Mốc 4 và 8 giây CHỈ CÓ MÃ. Chưa ghi nhận sai đích hay báo xong sai. 25 lượt model, 26 request, tổng 4.310/8.000, gói B còn 352. BROWSER_CDP chưa đo. Xem FIXES mục 126.

Ngày 30/12/2026, 1135 `91382cd` và `db668d0` qua 14/14 ca tích hợp PostgreSQL với model giả lập. G5 đạt, 98/98 tệp khớp. Orb thật trên Brave thường, G4 tắt, DESKTOP_GUI. I04 tới hai trang nhưng dừng trước khi model đọc được nguồn thứ hai, 0/1. V06 nhập đủ truy vấn và mở được một video. Bộ đo mất dấu cửa sổ, loại khỏi điểm. Nhánh sửa chữ lệch và nhánh quay lại bằng nút hay Alt+Left vẫn CHỈ CÓ MÃ. Dùng 27 request, tổng 4.337/8.000, B 875/1.200. Xem FIXES mục 127–129.

Ngày 30/12/2026, Owner duyệt chờ đọc lại sau một cú bấm liên kết công khai. `bca2bdd` giữ hạn 2,5 giây cho tài liệu cũ của cùng cửa sổ. `47f9170` kiểm lại đúng một lần khi bộ đo web nhận danh sách rỗng sau khi gửi lệnh. Tách số cũ ở mục 129 khỏi lần đo sau sửa. G5 đạt. CHỈ CÓ MÃ đối với Orb. Xem FIXES mục 130–131.

Ngày 30/12/2026, Orb 1135 `47f9170`, DESKTOP_GUI trên Brave thường, G4 tắt. I04 và V06 đều chưa đạt. I04 vào được hai nguồn rồi mất bằng chứng về tài liệu khi liên kết đang tải. V06 mở hai video, chỉ một có thời lượng hợp lệ. Server từ chối 4 lệnh phím, sau đó Agent gọi tên thao tác rê chuột mà SDK không có. Nhánh kiểm tài liệu cũ và nhánh kiểm lại danh sách cửa sổ rỗng chưa được kích hoạt. Tổng 4.390/8.000, B 928/1.200. Tách số đo ở FIXES mục 132.

Ngày 30/12/2026, Owner duyệt sửa V06 và I04. Bản 1135 `47199c5`, CHỈ CÓ MÃ. `5f2cf6d` báo đúng trường và kiểu khi từ chối phím, không tự gửi lại. `0a03b1e` ưu tiên rê trong cửa sổ bằng con trỏ riêng. Lần hai mới có thể dùng chuột Windows sau một lần đọc mới còn thiếu điều khiển. `47199c5` chỉ đọc lại liên kết công khai được xác nhận còn tải sau tối thiểu 2, 4 và 8 giây. Không bấm lại hoặc đưa nội dung chưa kiểm cho model. Xem FIXES mục 133–135. Giữ nguyên đề, điểm, chế độ G4 tắt và thinking tắt.

Ngày 30/12/2026, DESKTOP_GUI qua Orb 1135 `47199c5` trên Brave thường. V06 có hai lệnh phím được Agent nhận. Bộ đo dừng lúc đọc các nút sau 86 mẫu, chưa xác minh chọn đúng video và dừng ở 00:30. I04 bị ngắt khi Owner rê chuột trước lệnh. Cả hai không tính điểm. Tổng 4.419/8.000, B 957/1.200. Xem FIXES mục 136.

Ngày 30/12/2026, Owner duyệt thay đổi cho 1135 và bộ đo Orb. Rê chuột, di bàn chạm, cuộn dọc hoặc ngang không làm ngắt lượt đang chạy. Nhấn nút chuột vật lý thì nhường ngay từ lúc nhấn xuống. Giữ ngắt bằng bàn phím, Dừng, Esc hai lần trong dưới 600 ms và chặn tín hiệu không xác định. Không lấy lại con trỏ sau khi Owner đã di chuyển hoặc cuộn. Cuộn làm tọa độ ảnh cũ hết hiệu lực, cần quan sát mới trước khi dùng tọa độ đó. Không thay quyền, điều kiện kiểm đích hay cách chấm.

Ngày 30/12/2026, `aff97aa` thay cách nhận tín hiệu chuột trên 1135 và bộ đo. `0f74fcd` bổ sung mã lỗi đã lọc và chỉ đọc lại một lần khi Windows báo phần tử UIA vừa mất trong lúc lấy danh sách nút. Chưa xác định mã lỗi cũ. CHỈ CÓ MÃ, xem FIXES mục 137–138.

Ngày 30/12/2026, đo lại riêng hai ca trên Orb `0f74fcd`, 1135 cô lập, DESKTOP_GUI, Brave thường, G4 và thinking tắt. Đạt 0/2. I04 chạy 150,287 giây rồi dừng khi kiểm miền sau cú bấm, dùng 32 request. V06 tìm được một video dài 219 giây, vị trí cuối 14 giây. Lượt này dừng sau 136,845 giây với `NATIVE_CALLS_SHAPE`, 31 lượt điều phối và 7 lượt Vision. Cả hai trạng thái đều FAILED. Không xác nhận sai cửa sổ hay báo thành công sai. Chưa xác định nút nào gây đi lệch. Không có tín hiệu chuột hoặc phím vật lý của Owner khi chạy. Hành vi nhường mới vẫn CHỈ CÓ MÃ, hoãn đo A2. Tổng 4.489/8.000, B 1.027/1.200, còn 173. Xem FIXES mục 139.

Ngày 30/12/2026, 1135 · B3 · CHỈ CÓ MÃ. Server ràng buộc `adjust_to` với ref và chỉ số thanh đang hiện. Khi khớp, đích trở thành một phần của payload cấp permit. Agent kiểm lại cùng phần tử, khung, hướng và điểm quy đổi theo DPI. Chỉ bấm nền một lần. Giữ bộ kiểm mục tiêu riêng với sai số thời gian tối đa 2 giây và hai mẫu độc lập khi cần tạm dừng. Dấu hiệu quảng cáo trong UIA khiến NEXA từ chối tua. Chưa đo nhận diện quảng cáo thật.

Ngày 30/12/2026, đợt C và D 1135 · APPROVED / CHỈ CÓ MÃ. Đích tua cách hơn 30 giây phải dùng thanh. Server kiểm bằng quan sát gần nhất, Agent kiểm lại trên thanh có ref ngay trước phím. Khi không thấy tác dụng đo được, lưu NO_EFFECT và chặn cùng phím ở cùng trạng thái. Khi thanh bị ẩn, số có thể đã cũ nên giữ UNKNOWN. Mốc đích ±2 giây, số lần chỉnh và giới hạn đổi cách giữ nguyên. Bằng chứng và giới hạn ở FIXES mục 141.

Ngày 30/12/2026, 1135 · APPROVED / CHỈ CÓ MÃ. Đợt gộp B giữ bằng chứng DOCUMENT_PENDING trong phạm vi một cú bấm. Đọc muộn chỉ có thể phủ quyết, không cấp quyền. UIA tạm bận không mở đường bấm lại hoặc quan sát ngoài cửa sổ. Xem FIXES mục 142.

Ngày 30/12/2026, Owner duyệt đợt gộp A và E trên 1135 · CHỈ CÓ MÃ. Chỉ kết thúc theo MustStop, giữ bàn giao và chốt an toàn. Lỗi chưa gửi hoặc chỉ đọc trả lý do và cách khác trong phạm vi. Tác động chưa rõ chỉ cho quan sát, không tự phát lại. Bộ đếm bền qua khởi động lại, không đặt lại do đổi chữ hay đọc lại cùng kết quả. Tối đa 12 lần phục hồi, khóa cách sai sau ba lần, câu rỗng hỏi lại một lần, sai dạng khác tối đa hai lần. Đến trần chỉ báo phần xác minh được, không công cụ. Xem FIXES mục 143.
