# Bàn giao NEXA cho Codex

Viết ngày 26/12/2026, bản đầu khoảng 14:00, **cập nhật khoảng 22:15** giờ Việt Nam. Codex đã làm tiếp từ bản đầu, phiên Claude nhận lại một đoạn ngắn, và người dùng nay giao lại toàn bộ cho Codex. Yêu cầu của người dùng vẫn là: "viết rõ hướng phát triển là gì cần làm gì không được để codex tự suy đoán gây sai lệch".

File này thay `HANDOFF-20261226.md`. Trạng thái dưới đây đúng lúc viết: kiểm lại nhánh, tiến trình, DB và nhật ký request trước khi làm.

**Quy tắc đọc file này**
- "ĐÃ KIỂM" là đã chạy thật và có số. "CHỈ TEST" là mới qua test tự động. "CHƯA CÓ" là chưa có trong mã. "CHƯA BIẾT" là chưa ai kiểm: phải đo, không được điền bằng suy luận.
- Việc nào cần đổi model, nới quy tắc an toàn, hoặc không có câu trả lời trong file này, trong `AGENTS.md` hay trong kế hoạch: hỏi người dùng, không tự chọn.

## 1. Hướng phát triển

NEXA là trợ lý điều khiển Windows bằng tiếng Việt, mục tiêu là trải nghiệm gần Skydive của OpenAI: người dùng nói hoặc gõ một câu ngắn, NEXA tự nhìn màn hình, tự thao tác, tự kiểm kết quả, và dừng ngay khi người dùng muốn.

Thứ tự ưu tiên, không đảo:
1. Đúng và trung thực: không thao tác sai đích, không báo Xong khi chưa xác minh.
2. Người dùng luôn thắng: Stop và chuột/phím của người dùng đi trước mọi thứ.
3. Nhanh và ít lượt model.
4. Người dùng làm việc khác được trong lúc NEXA làm.
5. Giọng nói, rồi hoàn thiện sản phẩm và phát hành.

Cách đi đã chọn: model là DeepSeek, không nhận video hay audio. Vì vậy việc theo dõi màn hình liên tục phải do Agent làm trên máy, và chỉ hỏi model khi cần. NEXA dùng khả năng chung (cây UIA, chữ, ảnh, thao tác trên cửa sổ), **không** có kịch bản riêng theo từng app hay từng câu lệnh.

Tài liệu, theo thứ tự ưu tiên khi mâu thuẫn:
1. Lời người dùng mới nhất.
2. `AGENTS.md`.
3. File này.
4. `docs/architecture/nexa-plan-8-phases.md`: kế hoạch 8 giai đoạn đầy đủ, có ngưỡng và lý do. Đây là kế hoạch đang làm.
5. `docs/architecture/nexa-development-framework.md`: kiến trúc và hợp đồng an toàn.
6. `FIXES-20261225.md` cùng thư mục: lịch sử lỗi, cách sửa, số đo (mục 1 đến 28).

`D:/jarvis/docs/architecture/nexa-roadmap-to-skydive.md` (lộ trình 5 chặng, chưa commit, nằm ở checkout chính) là bản cũ hơn: chỉ tham khảo. Số đo trong đó đã lỗi thời, và câu cấm launcher của nó không còn đúng cho hai công cụ mở trực tiếp ở mục 3.

## 2. Trạng thái

**Cập nhật sau mốc 22:15.** Xem [các lượt đo buổi tối và phần bị loại](ORB-20261226-EVENING.md) trước khi bật bản thử. Phần dưới ghi lại mốc trước các lượt đó. Không dùng lại các tab Notepad đang có để đo.

- Worktree để làm việc: `D:/jarvis/.local/duet-20261225/windows-integration`, nhánh `duet/windows-integration-20261225`, remote `https://github.com/hiuzz24/Jarvis.git`.
- Commit mã mới nhất: `2c74ad9`; `81c00f2` chỉ thêm bộ đo Stop. Trên `81c00f2`: Maven 1098 đạt, 0 lỗi, 63 bỏ qua (1161); node 99; frontend 141; Rust 17; G5 đạt; `ROUND_READY 81c00f2`, **gói chạy thử đã có sẵn, chưa bật lần nào**. Commit sau đó chỉ sửa file này. RAM trống xuống còn khoảng 400 MB lúc chạy hồi quy: đừng chạy thêm việc nặng song song.
- Bản đang cài trên máy (production) là 1134, DB `jarvis`, migration 56. Không đụng.
- Không còn bản thử nào đang chạy; các DB thử đã xóa.
- DeepSeek: đã dùng 2944 request, trần 6000 (nâng từ 3000 ngày 26/12, theo lời người dùng "dùng bao nhiêu request deepseek cũng được").

Từ `4c751aa` đến giờ:

| Commit | Ai | Nội dung | Mức chắc |
| --- | --- | --- | --- |
| `ee800ab` | Claude | Model quá giờ, quá tải hoặc không kết nối được thì hỏi lại, tối đa 2 lần mỗi lượt chạy (mục 24) | CHỈ TEST |
| `0f30dc0` | Codex | Orb nhận lần xác minh nằm trong chính thao tác mở app (mục 25) | Codex ghi ĐÃ KIỂM qua Orb trên `3264cb6` |
| `3264cb6` | Codex | Giới hạn mở trang theo lệnh hiện tại của người dùng, so tên miền trước khi gửi input (mục 26) | CHỈ TEST. Ca web qua Orb không tính vì cửa sổ có thể đã hiện ở màn rời |
| `8482580` | Codex | Kết quả công cụ của lệnh cũ không còn làm mất "lượt đầu" (mục 27) | CHỈ TEST. Claude đã đọc mã, chạy đủ hồi quy và G5 |
| `2c74ad9` | Claude | `x.org` và `www.x.org` là một trang; câu hỏi model chưa trả lời không tính là một lượt (mục 28) | CHỈ TEST |
| `81c00f2` | Claude | Bộ đo Stop dùng cửa sổ riêng `stop-probe.cs` thay trang Edge | **WIP**: chỉ `selftest` đạt và phần gắn vào bản thử đã kiểm trên bản sao; chưa đo lần nào với Orb thật |

Số đo gần nhất qua Orb thật:

| Bản | Kết quả |
| --- | --- |
| `abc15dc`, tối 25/12 | 43/44 lần đạt trên 16 ca. Mở app 4–5 giây, 2 lượt model. Phép tính 29–33 giây, 10–11 lượt. Máy tính rồi Notepad 39–56 giây. Web rồi Notepad 38–46 giây. Ô di động khoảng 3,2 giây mỗi lần (Skydive: 0,28 giây). 0 lần dùng chuột thật |
| `3264cb6`, tối 26/12, Codex đo | Câu hỏi thường 1,68 giây, 1 lượt; mở Máy tính 4,10 giây, 2 lượt. 6 ca app đầu đạt: phép cộng 33,1 giây/10 lượt, phép nhân 33,6 giây/11 lượt, gõ Notepad 11,4 giây/4 lượt. Dừng ở ca web. **Chưa đủ 16 ca, chưa đủ 3 lượt** |
| `4c751aa`, trưa 26/12 | 4 câu: mở Paint đạt (37 giây, 2 lượt); câu nói về quá khứ thì NEXA hỏi lại, không hành động; mở Notepad hỏng `PROVIDER_TIMEOUT` dù app đã mở; câu hỏi thường hỏng `PROVIDER_TIMEOUT` |

DeepSeek trưa 26/12 trả lời 10 đến hơn 30 giây mỗi lượt (tối hôm trước 1–2 giây), trong khi kết nối mạng vẫn nhanh. Trước khi kết luận NEXA chậm đi, so thời gian model riêng.

## 3. Điều đã chốt, không bàn lại

| Điểm | Quyết định |
| --- | --- |
| Model | Giữ DeepSeek. Đổi model phải hỏi người dùng |
| Nhiều thao tác mỗi lượt (G4) | Mặc định TẮT trong source. Chỉ đề xuất bật khi bộ đo cho thấy giảm ít nhất 25% lượt model, tỷ lệ đạt không giảm, Stop không kém đi |
| Việc hệ trọng (gửi, xóa…) | Giữ nút duyệt, không đổi sang đếm ngược. Hiện rõ sẽ gửi hoặc xóa gì |
| Sau khi người dùng giành chuột | Tự làm tiếp sau khoảng 3 giây người dùng ngừng, chỉ khi cửa sổ, focus và màn hình không đổi. Có đổi thì chờ người dùng bấm Tiếp tục. Stop luôn thắng |
| Gõ nền bằng UIA SetValue | Chỉ cho loại ô đã đo thấy an toàn, luôn đọc lại sau khi gõ |
| Mở app và web | Được mở trực tiếp: `open_application` chỉ app đã cài, `browser_open_in` chỉ địa chỉ công khai theo luật ở dòng dưới. KHÔNG được: hộp Run, lệnh, tham số hay đường dẫn tùy ý |
| Mở web lấy địa chỉ từ đâu | URL hoặc tên miền người dùng ghi rõ trong lệnh hiện tại. Chỉ ở lượt đầu mới được suy trang chủ `https` từ tên trang, khi loại trang rõ ràng và tên miền khớp nguyên tên. Không lấy từ trang web, tài liệu, trí nhớ hay kết quả công cụ. Sau khi mở, tên miền đổi hoặc không đọc được thì dừng; riêng `www.` được coi là cùng trang |
| Ngưỡng từng giai đoạn | Như trong kế hoạch |

## 4. Luật bắt buộc

Từ người dùng:
- Chỉ commit và push nhánh `duet/windows-integration-20261225`. Không merge main, không force-push, không cài hay đụng production 1134 và DB `jarvis`.
- Checkout chính `D:/jarvis` có thay đổi chưa commit: để nguyên.
- **Mọi cửa sổ thử phải nằm ở màn laptop** (`DISPLAY1`, x từ −1920 đến 0). Không để gì hiện ở màn rời (x từ 0 trở lên, là màn hình chính, nơi người dùng đang làm việc), kể cả lóe lên.
- NEXA không dùng chuột thật khi đang có con trỏ riêng. Đo xong thì đóng các cửa sổ đã mở.
- Có lỗi thì tự tìm nguyên nhân và sửa, không chờ ra lệnh. Sau mỗi vòng tóm tắt ngắn bằng tiếng Việt: đạt gì, hỏng gì, commit nào, cái gì đã kiểm và cái gì là suy luận, đã dùng bao nhiêu request DeepSeek.
- "Có tính năng nào hay thì cứ làm, xong báo cáo lại. Đổi model hoặc nới quy tắc an toàn thì hỏi trước."

Từ dự án:
- Không nới chốt an toàn để ca đo đạt. Giữ Approval, Tool Policy, Cloud Consent, CSRF, phạm vi owner/device, DPAPI, permit một lần, chống phát lại, chặn UAC và ô mật khẩu.
- Không viết nhánh theo tên app, câu lệnh, selector hay tọa độ trong mã sản phẩm. Tên app chỉ nằm trong `tests/`.
- 10 ca `heldout` chỉ để báo cáo. Không xem kết quả của chúng để chọn cách sửa.
- Đổi prompt hoặc schema công cụ thì tăng version trong `NativePrompt` (`native-v1.53`), `NativeToolSchema` (`native-tools-v1.41`) và `NativeProviderTest`.
- Mỗi lỗi đã sửa ghi thêm một mục vào `FIXES-20261225.md`.
- Không in khóa, mật khẩu, token. Không đụng `D:/Nexa`, các container ZBS, và hai DB `nexa_cua_candidate_20261223_live`, `nexa_unblock_offline_20261222`.
- Không chạy build hay test nặng trong lúc đang đo.

## 5. Việc phải làm, theo thứ tự

> Từ 27/12/2026, thực hiện theo [kế hoạch phát triển NEXA theo Skydive](../../architecture/nexa-skydive-parity-plan.md) và các quyết định mới nhất của Owner.

### Bước 1. Khép phần đang dở
1. Bật bản thử đã đóng gói `81c00f2` (mục 6). Chưa bản nào có `8482580` và `2c74ad9` từng chạy qua Orb.
2. Đo lại các ca **không phải web**, 3 lượt, để có mốc mới. Hình Orb khi trả lời và khi mở app: Codex đã kiểm ở mục 27, chỉ cần xem lại nếu sửa phần đó.
3. **Ca web đang hoãn.** Bộ đo từng ghi hai cửa sổ Edge ngoài vùng laptop. Codex đã hỏi người dùng có được tạm chuyển Windows sang chỉ màn laptop khi đo không; người dùng **chưa trả lời câu đó**, chỉ nhắc "khi test chỉ tạo test ở bên màn laptop không tạo ở màn rời". Vì vậy: không đổi thiết lập màn hình, không mở Edge để dò, không mở ở màn rời rồi kéo sang. Muốn đo web thì hỏi lại người dùng hoặc tìm được cách bảo đảm vị trí từ lúc cửa sổ sinh ra.
   - Đầu mối, CHƯA BIẾT đúng hay không: bộ đo gán x = −1 cho khung trống và tính mọi x > −400 là ngoài laptop, nên có thể có báo nhầm. Tối 25/12 cùng loại ca này không bị ghi lần nào.

### Bước 2. Giai đoạn 2: Stop và giành quyền
Xong khi: mỗi đường Stop đạt 20/20 lần có ACK và 0 input sau ACK; ACK p95 ≤ 100 ms; người dùng di chuột thì NEXA ngừng phát input trong ≤ 200 ms p95; Pause/Resume giữ nguyên bản nháp.

Trạng thái mã:
- CÓ: nút Stop trên Orb; Esc hai lần trong 600 ms (`EmergencyStopArbiter`). Agent in `NEXA STOP_ACK` (có `ackNs`) và `NEXA STOP_MONITOR` (có `injectedEventsAfterAck`, `verdict`) ở `WindowsTools.observeStopAck`.
- CÓ: khi NEXA đang điều khiển, chuột người dùng lệch quá 8 px, bấm, cuộn hoặc gõ thì sinh `OWNER_YIELD`; server chiếu thành `PAUSED_OWNER` với `canResume` (`CoordinatorProjection`).
- CHƯA CÓ: phím tắt Stop riêng. Ctrl+Space chỉ ẩn/hiện Orb, Ctrl+D chỉ mở ô gõ. Ngưỡng "phím tắt" trong kế hoạch vì thế chưa đo được. Hỏi người dùng muốn phím nào trước khi thêm; không tự chọn.
- CHƯA CÓ: nút Tạm dừng/Tiếp tục trên Orb. Web đọc `canResume` nhưng không có gì dùng nó. Chưa có phần tự làm tiếp sau 3 giây.
- CHƯA BIẾT: độ trễ thật của mọi đường Stop và của việc nhường chuột qua Orb thật.

Làm lần lượt:
1. Chạy `stop-bench.py`, đường nút Orb. Nó dùng model giả trên máy (không tốn request), mở một cửa sổ riêng (`stop-probe.cs`) đặt ở laptop từ lúc tạo, cho NEXA gõ 640 ký tự, bấm Stop khi chữ đầu tiên hiện ra, rồi chấm bằng thời điểm ký tự cuối do chính cửa sổ đó ghi. Cửa sổ đo tự từ chối mở nếu tọa độ rơi vào màn hình chính. Lần đầu có thể phải sửa bộ đo: nó chưa từng chạy thật; điều cần xem trước tiên là `uia_snapshot` có tìm thấy cửa sổ theo tên `StopProbe` không. Bộ đo bấm Orb bằng chuột thật (đóng vai người dùng) rồi trả chuột về chỗ cũ; báo người dùng và **chờ họ nói máy đang yên** trước mỗi đợt, vì chuột sẽ nhảy.
2. Thêm hai đường cùng kiểu: Esc hai lần, và di chuột lúc NEXA đang gõ. Lưu ý arbiter phân biệt phím thật với phím mô phỏng; đọc `EmergencyStopArbiter` và `EmergencyStopArbiterTest` trước. Không nới bộ lọc đó để bộ đo chạy được; nếu không mô phỏng được thì nhờ người dùng tự bấm.
3. Sửa chỗ không đạt, thêm test hồi quy, đo lại đủ 20 lần mỗi đường.
4. Làm Pause/Resume: nút trên Orb, giữ bản nháp trong ô gõ, và tự làm tiếp theo đúng quyết định ở mục 3. Tiếp tục luôn phải quan sát lại màn hình trước; không phát lại thao tác cũ.

### Bước 3. Đóng nốt giai đoạn 0 và 1
- Settings, Clock, Files, Maps, Weather, Photos đang `laptop: false` trong `windows-cases.json` nên bị bỏ qua. Chúng tự mở ở màn hình lần dùng trước, có thể là màn rời. Tìm cách bảo đảm mở ở laptop trước; **không mở thử để xem**.
- Sau đó chạy đủ 30 ca, 3 lượt, gồm 10 ca `--heldout`. Giai đoạn 1 chỉ xong khi: ≥ 90% ca mở app hoặc 1 bước, ≥ 70% ca nhiều bước, 0 thao tác sai đích, 0 lần báo Xong sai, 100% câu phủ định không hành động.
- Chưa có: chạy hằng đêm không cần người.

### Bước 4. Giai đoạn 3: nhanh
Xong khi: mở app trung vị ≤ 10 giây và ≤ 3 lượt; tác vụ 3–5 bước ≤ 45 giây; REAL-04 ≤ 90 giây; token mỗi ca giảm ≥ 50%; tỷ lệ đạt không giảm.
- Mở app đã đạt ngưỡng khi DeepSeek nhanh (4–5 giây, 2 lượt).
- Bắt đầu từ chỗ tốn nhất đã đo: phép tính bấm từng phím (10–11 lượt), và ô di động 3,2 giây mỗi lần. Đo từng chặng (quan sát, model, gửi thao tác, xác minh) trước khi sửa.
- Rồi: Agent theo dõi thay đổi màn hình trên máy, ưu tiên chữ UIA, chỉ gửi ảnh khi cần; đo G4 để có số cho quyết định ở mục 3.

### Bước 5. Giai đoạn 4 đến 7
Làm theo `nexa-plan-8-phases.md`, bảng "Lộ trình" và mục "Việc chính từng giai đoạn". Điểm khởi đầu:
- Giai đoạn 4: chạy `tests/background-input/` để biết ô nào gõ nền được. Phần đo `sendinput` của nó dùng chuột thật: cần người dùng cho một khoảng trống. `screen_annotate` đã có, chưa kiểm qua Orb.
- Giai đoạn 5: đo wake word (Sherpa) và nhận giọng nói (Groq) hiện có trước khi thay gì. Cần người dùng nói thật.
- Giai đoạn 6: riêng "xác nhận có đếm ngược" trong kế hoạch đã bị bỏ (mục 3).
- Giai đoạn 7: đóng gói theo G5. Cài lên máy chỉ khi người dùng duyệt đúng lần đó.

### Việc nhỏ còn mở
- Notepad mở lại các tab cũ, trong đó có tab thử `NX…` chưa lưu.
- Câu "Dừng chưa hoàn tất…" trên Orb dễ gây hiểu nhầm.

## 6. Cách chạy (chỉ trên máy Windows của người dùng)

B = `D:/jarvis/.local/duet-20261225/1135-fixes`, W = worktree ở mục 2, T = 7 ký tự đầu của commit, R = `$B/$T/live`. Lệnh dưới là Git Bash. Bộ công cụ B không nằm trong repo.

- Git: thêm `-c safe.directory=D:/jarvis/.local/duet-20261225/windows-integration -c safe.directory=D:/jarvis` vào từng lệnh. Không đặt global, không dùng `*`, không `git stash` trần.
- Docker phải chạy, có container `jarvis-postgres-1`. Nếu Docker tự tắt ngay khi mở: xem mục 7.
- Hồi quy và đóng gói (cây phải sạch): `cd $B; PYTHONIOENCODING=utf-8 python tools/round.py </dev/null`. Đạt khi dòng cuối là `ROUND_READY <commit>`. Khoảng 4 đến 6 phút. Exit code vẫn có thể là 0 khi hỏng: đọc dòng cuối, không nhìn exit code.
- Test không cần DB: `$B/tools/unit.ps1 'TestA,TestB'`, kết quả ở `$B/tools/unit.log`.
- Test cần DB: `powershell -NoProfile -ExecutionPolicy Bypass -File $B/tools/dbtest.ps1 'TestA,TestB'`, kết quả ở `$B/tools/dbtest.log`. Lớp test mới dùng DB phải thêm vào `$B/84eaf6f/exclude-lane2.txt`, nếu không `round.py` báo `AssertionError`.
- Chuẩn bị driver cho ca dài, làm một lần cho mỗi bản:
  `sed 's/<170:/<600:/;s#driver/watch.ps1#driver/watch-real.ps1#' $R/driver/case.py > $R/driver/case-real.py`
  `sed 's/MaxSeconds=170/MaxSeconds=600/' $R/driver/watch.ps1 > $R/driver/watch-real.ps1`
- Bật: `bash $B/tools/live.sh $T` (sẵn sàng sau khoảng 30 giây, tự tắt sau 30 phút). Tắt: `touch $R/runtime/stop.request`, tự xóa DB thử.
- Đo ca thường: `cd W/tests/multistep-benchmark; python -u windows-bench.py run --live $R --db nexa_cua_candidate_duet_1135_$T --runs 1 [--only a,b] [--heldout] --out $B/$T/after.jsonl`. Một lượt 16 ca khoảng 6 phút, khoảng 85 request.
- Đo Stop: `python stop-bench.py patch --live $R` **trước khi bật** bản thử, rồi bật, rồi `python -u stop-bench.py run --live $R --runs 5 --out $B/$T/stop.jsonl`. Bản đã `patch` chỉ nói chuyện với model giả; muốn đo với DeepSeek thì dùng bộ `live` chưa patch.
- Nhật ký request: `D:/jarvis/.local/nexa-fence-fix-20261221/deepseek-ledger.ndjson`. Trần nằm ở dòng `authorization_extension` cuối và trong `$R/runtime/start-1135.ps1` (`round.py` tự thay thành 6000); hai nơi phải khớp. Chỉ thêm dòng, không sửa dòng cũ.
- Lúc đang đo, đừng gõ vào cửa sổ khác: cửa sổ đó giành focus và ca bị tính hỏng.

## 7. Đã thử, đừng lặp lại

- Docker không lên sau khi khởi động lại máy vì còn socket cũ (đã gặp hai lần trong ngày). Cách đã dùng: đổi tên cùng lúc `%LOCALAPPDATA%/Docker/run` và `%LOCALAPPDATA%/docker-secrets-engine` thành `*.stale-<giờ>` (không xóa), mở lại Docker, rồi `docker start jarvis-postgres-1`. Đổi tên từng file socket không được. Các thư mục `.stale-*` vẫn còn đó.
- Tạo hoặc sửa file trong worktree khi `round.py` đang chạy: G5 báo "clean tree" hỏng.
- Lớp test không dùng DB cũng phải nằm trong `exclude-lane2.txt`, nếu không cả hai nhóm Java cùng chạy nó và `round.py` dừng (đã thêm `OwnerWebLaunchTest`).
- Gõ vào Orb bằng PostMessage hoặc ValuePattern: không dùng được.
- Tìm app qua Search của Windows: cây UIA có lúc rỗng. Mở trực tiếp tránh được.
- Chỉ nhắc model bằng chữ rằng app chưa mở: model vẫn đọc 42 lần. Phải chặn bằng bộ đếm ở server (`readsWhileClosed`).
- `round.py` báo `AssertionError`: do lớp test mới chưa xếp vào `exclude-lane2.txt`, không phải do báo cáo cũ.

## 8. Lịch tắt máy

Người dùng từng yêu cầu tắt máy khi quota 5 giờ của Claude đạt 98%. Lịch đó đã xóa khi phiên Claude dừng. Codex không tạo lại trừ khi người dùng yêu cầu.
