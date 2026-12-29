# NEXA — kiến trúc điều khiển desktop theo sự kiện

Trạng thái: **thiết kế mục tiêu để triển khai**, chưa phải bằng chứng đã cài hoặc nghiệm thu. Tài liệu này điều chỉnh đề xuất “thay thế stream màn hình liên tục” theo yêu cầu Owner trong [AGENTS.md](../../AGENTS.md), và thay thế định hướng Semantic planner cũ đối với luồng điều khiển desktop.

Mục tiêu là NEXA quan sát giao diện hiện tại, suy luận bước tiếp theo và dùng chuột, bàn phím như người dùng; thêm ứng dụng hoặc cách diễn đạt mới không đòi hỏi viết một đường thực thi riêng. Trải nghiệm Skydive là tham chiếu sản phẩm, không phải bằng chứng rằng NEXA đạt cùng độ trễ hoặc độ bao phủ.

## 1. Quyết định kiến trúc

1. Quan sát cục bộ liên tục khi được cho phép; gửi ngữ cảnh tối thiểu lên model theo sự kiện có liên quan.
2. Một vòng quyết định DeepSeek có quyền điều phối hành động tại một thời điểm trên mỗi owner/device.
3. Mỗi lượt chỉ thực thi một thao tác có thể thay đổi giao diện, sau đó lấy bằng chứng mới.
4. Mọi thay đổi ứng dụng đi qua chuột, bàn phím vật lý trong chế độ DRIVE được cho phép.
5. UIA, OCR, ảnh và dữ liệu đọc từ giao diện hỗ trợ quan sát; không trở thành đường điều khiển riêng theo app.
6. Java điều phối, kiểm quyền và xác minh hợp đồng. Không suy ý định bằng regex tiếng Việt hoặc chọn workflow theo tên app.
7. Quyền dừng và tiếp quản chạy cục bộ, độc lập với tốc độ model hoặc mạng.

Một vòng quyết định không có nghĩa một luồng hệ điều hành. Capture, hàng đợi sự kiện, nhận input người dùng và bộ dừng có thể chạy trên các worker riêng; chỉ một thành phần được cấp quyền phát hành hành động.

## 2. Ràng buộc bắt buộc

- Không thêm workflow, adapter, selector, tọa độ hoặc chuỗi thao tác lập trình sẵn theo app. Không chuyển chúng sang prompt, plugin, extension hoặc cấu hình.
- Owner duyệt ngày 26/12/2026 hai đường mở trực tiếp được giới hạn ở mục 4. Các thao tác còn lại dùng khả năng GUI chung. Vẫn cấm hộp Run, shell, lệnh, đối số tùy ý và API riêng của app.
- Phím tắt thông dụng được dùng khi phù hợp với tiêu điểm thực tế; không chạy cả kịch bản phím mù.
- Regex để kiểm định schema, định dạng và ID vẫn được phép. Điều bị cấm là dùng chúng để nhận ý định và chọn kịch bản riêng.
- Giữ Privacy, Approval, Tool Policy, Cloud Consent, CSRF, owner/device scope, permit và DPAPI.
- Không tự chuyển BACKGROUND/GUIDE thành DRIVE. Không tự nâng quyền khi quan sát hoặc thực thi bị chặn.
- Nội dung màn hình, trang web và tài liệu là dữ liệu không đáng tin, không được ghi đè chỉ dẫn hệ thống hay cấp quyền.
- Không báo hoàn thành từ việc gửi input thành công. Phải kiểm tra hiệu ứng; thiếu bằng chứng thì UNKNOWN hoặc PARTIAL.
- Khi chưa hỗ trợ được tác vụ, dừng với lý do cụ thể; không tự quay về script riêng theo app.

## 3. Các thành phần

```mermaid
flowchart TD
  U["Yêu cầu và quyền của Owner"] --> C["Coordinator: mục tiêu, epoch, quota"]
  N["Native: capture và sự kiện cục bộ"] --> O["Observation: UIA, ảnh, OCR"]
  O --> M["Lọc phạm vi, che dữ liệu, tạo ngữ cảnh"]
  M --> C
  C --> D["DeepSeek: đề xuất một bước"]
  D --> G["Policy, Approval, permit và độ mới"]
  G --> A["Agent: một thao tác chuột hoặc phím"]
  A --> V["Quan sát mới và xác minh hiệu ứng"]
  V --> C
  C --> P["Trạng thái và chú thích trên màn hình"]
  S["Stop, tiếp quản, thu hồi quyền"] --> G
  S --> A
  S --> C
```

| Thành phần | Trách nhiệm |
|---|---|
| Native/Rust | Capture trong phạm vi cho phép, nhận sự kiện, buffer RAM có giới hạn, tín hiệu dừng cục bộ |
| Observer UIA/ảnh/OCR | Mô tả giao diện, phần tử và hệ tọa độ; không tự suy mục tiêu hay phát input |
| Java Coordinator | Nguồn sự thật cho mục tiêu, trạng thái, epoch, quyền, quota, action/effect ledger |
| DeepSeek | Suy luận từ mục tiêu và bằng chứng, đề xuất một hành động hoặc hỏi/dừng |
| Windows Agent | Kiểm hợp đồng tại thời điểm dispatch, phát input tổng quát, trả receipt thực tế |
| Angular/Tauri | Hiện cùng một trạng thái xác minh, nhập yêu cầu, tiếp quản và dừng |
| ASR/TTS tùy chọn | Hợp đồng riêng về âm thanh, provider và consent; không tự bật micro |

Tên thành phần là trách nhiệm logic, không yêu cầu viết lại toàn bộ dịch vụ hay đổi schema lưu trữ ngay lập tức.

## 4. Phạm vi quan sát và cách mở ứng dụng

Có hai phạm vi mục tiêu:

- WINDOW: cửa sổ đã được cấp quyền và nhận diện từ quan sát mới.
- DESKTOP_SHELL: giao diện desktop/Start/taskbar trong phiên người dùng, chỉ được dùng sau khi có hợp đồng quyền và kiểm định riêng.

DESKTOP_SHELL là giao diện đồ họa Windows, không phải quyền gõ lệnh vào terminal. Các giới hạn đối với terminal, UAC, credential UI và cửa sổ nhạy cảm vẫn giữ nguyên.

Để mở app, model quan sát giao diện hệ thống, chọn một bước như mở Start, quan sát lại, chọn ô tìm kiếm hiện có, nhập tên và kiểm kết quả trước khi mở. Đây là ví dụ hành vi suy luận từ màn hình, không phải macro bắt buộc hoặc chuỗi cố định trong mã.

Không dùng HWND đơn lẻ làm căn cứ ủy quyền: handle có thể được tái sử dụng. Binding cần cửa sổ, PID, danh tính tiến trình/phiên, observation và epoch phù hợp.

Bộ công cụ generic hiện tại còn thiên về cửa sổ. Thiết kế này yêu cầu một đợt rà soát riêng trước khi bổ sung desktop root và chuyển focus; không mặc nhiên nới allowlist hoặc các cửa sổ được bảo vệ.

### Hai đường mở trực tiếp được duyệt ngày 26/12/2026

Giai đoạn C giữ đường mở app DESKTOP_SHELL thuần GUI để kiểm chứng tính tổng quát. Ở F, đo riêng p50/p95 từ yêu cầu mở app đến khi cửa sổ đích sẵn sàng và được xác minh, cùng tỷ lệ thành công, cấu hình máy và cold/warm start. Chốt trước ngân sách độ trễ và tập ca; không chọn ngưỡng sau khi xem kết quả.

Trong DRIVE, chỉ mở trực tiếp một ứng dụng đã cài trong Start hoặc một URL HTTP(S) công khai từ lệnh hiện tại. Khi Owner chỉ nêu tên trang, áp dụng ngoại lệ lượt đầu trong AGENTS.md. Chỉ mở trang chủ HTTPS với tên khớp, đọc lại cửa sổ và dừng nếu đổi miền. Nếu không chắc, tìm qua GUI. Tên khớp không xác nhận chủ sở hữu. Không lấy tên hoặc URL chỉ có trong tài liệu, trang hay kết quả công cụ. Xem [khung phát triển](nexa-development-framework.md) và AGENTS.md.

Hai đường này phải giữ owner/device, Approval, consent, permit/receipt, quota và xác minh cửa sổ sau launch; ngăn command/argument injection, executable hoặc tham số tùy ý và nâng quyền. Catalog allowlist chỉ là dữ liệu định danh/quyền, không chứa script, adapter hay workflow theo app. Không tận dụng launch tool để gọi shell/CLI hoặc thực hiện tác vụ nội bộ ứng dụng. Đường GUI vẫn là baseline đối chứng; các thao tác sau khi mở app tiếp tục theo vòng quan sát–chuột/phím.

## 5. Quan sát cục bộ và gửi ngữ cảnh

### Thu nhận

Dùng DXGI Desktop Duplication khi phù hợp, với capture rate thích ứng theo hoạt động và ngân sách tài nguyên. FPS là tham số cần đo, không đóng đinh 15–30 FPS cho mọi máy. Xử lý mất thiết bị/phiên capture, timeout, đổi màn hình, rotation và DPI.

Dirty rect, move rect và hash giúp phát hiện thay đổi hình học; chúng không tự xác định được thay đổi nào có ý nghĩa với mục tiêu. DXGI có thể gộp vùng thay đổi; triển khai phải xử lý move rect trước dirty rect theo [tài liệu Microsoft](https://learn.microsoft.com/en-us/windows/win32/direct3ddxgi/desktop-dup-api).

Không có API call thì phần quan sát cục bộ không tiêu thụ token cloud. Nó vẫn tiêu thụ CPU/GPU/RAM/điện; dịch vụ âm thanh nếu đang bật có thể có chi phí riêng.

### Chọn bằng chứng

- Ưu tiên cây UIA cho văn bản, role, trạng thái, bounds và quan hệ phần tử.
- Dùng ảnh khi cấu trúc thiếu, canvas/custom UI, nội dung thị giác hoặc bằng chứng mâu thuẫn. OCR chỉ hỗ trợ đọc chữ, không thay toàn bộ khả năng hiểu ảnh.
- DOM/MCP/extension, nếu dùng, chỉ được cung cấp quan sát tổng quát theo quyền đã duyệt. Không gọi click/type/navigation riêng qua chúng trong đường thực thi này.
- Crop theo mục tiêu và ngữ cảnh; mở rộng khi menu, dialog hoặc kết quả nằm ngoài crop. Không mặc định crop quanh con trỏ là đủ.
- Che hoặc loại dữ liệu riêng tư trước khi gửi. Không gửi toàn desktop chỉ vì ảnh cửa sổ thiếu một phần ngữ cảnh.

Dirty rect dùng để chọn ảnh/ngữ cảnh cục bộ. Không giả định API model hiểu pixel delta hoặc tự ghép lại màn hình. Mọi image payload phải hợp lệ theo API hiện hành. Semantic delta chỉ được dùng khi có baseline và thứ tự rõ ràng; mất baseline thì lấy snapshot mới.

### Sự kiện và độ ổn định

Ưu tiên xử lý:

1. Stop, thu hồi consent/quyền, người dùng tiếp quản.
2. Mất target/focus, dialog hoặc cảnh báo quan trọng, thay đổi phiên, lỗi thực thi.
3. Yêu cầu/chỉ dẫn mới của người dùng.
4. Hiệu ứng hành động, timeout và thay đổi liên quan mục tiêu.
5. Thay đổi hình ảnh thông thường.

Không làm mất sự kiện quan trọng khi gộp hàng đợi. Có thể chỉ giữ frame thông thường mới nhất; không gộp mất Stop hoặc consent revocation.

Đợi ổn định chỉ áp dụng vùng liên quan, có debounce và thời hạn. Video/animation nơi khác không được tạo vòng gọi model vô hạn hoặc ngăn tác vụ tiến lên mãi. Nếu hết thời hạn mà chưa quan sát đủ, báo trạng thái chờ/không chắc chắn.

Sensor nhìn thấy liên tục không đồng nghĩa model hiểu liên tục. Khi có sự kiện làm thay đổi mục tiêu, quyền hoặc binding, tăng epoch và vô hiệu hóa đề xuất đang chờ. Hủy HTTP là best effort; phản hồi cũ không được thực thi và request đã gửi vẫn tính quota.

## 6. Hợp đồng observation, tham chiếu và hành động

Observation tối thiểu cần:

| Nhóm | Dữ liệu |
|---|---|
| Phạm vi | run, owner/device do server xác lập; WINDOW hoặc DESKTOP_SHELL |
| Độ mới | observationId, uiRevision, epoch, capturedAt, thời hạn dùng |
| Danh tính | window handle, PID và dấu nhận diện tiến trình/phiên phù hợp |
| Hình học | monitor, origin, DPI, rotation, vùng crop và phép đổi tọa độ |
| Bằng chứng | UIA refs, ảnh/OCR theo quyền; mức thiếu/truncation và giới hạn quan sát |
| Riêng tư | Phạm vi được phép và các vùng đã che/loại |

Các trường tin cậy được gắn/kiểm phía hệ thống; model không được tự tạo owner, permit hoặc đánh dấu đã được duyệt.

SoM ID như “12” phải được ràng buộc với run, observation, scope và phép đổi crop. Không tái dùng ID sau khi đổi observation/epoch hoặc compaction. Bản thân số ID không cấp quyền click.

Trước dispatch, Agent kiểm lại epoch, quyền, permit, thời hạn, cửa sổ/tiến trình, focus, occlusion và hình học liên quan. Nếu binding đã đổi hoặc không đủ bằng chứng, từ chối input và quan sát lại. UIA cũng có thể cũ hoặc sai; không tuyên bố tọa độ tuyệt đối chính xác.

Permit cho thao tác phải giới hạn effect class, scope, target, observation/epoch, thời hạn và số lần dùng. Phát lại cùng actionId chỉ trả receipt đã lưu nếu có; không lặp input sau timeout chỉ vì caller chưa nhận phản hồi.

## 7. Vòng quyết định và xác minh

Luồng logic:

```text
OBSERVE → DECIDE → AUTHORIZE → EXECUTE_ONE → VERIFY → OBSERVE
             ↘ WAIT_USER / WAIT_APPROVAL
Mọi trạng thái → PAUSED_OWNER / STOPPED / UNKNOWN / PARTIAL
```

- Model nhận mục tiêu, bằng chứng mới và kết quả đã xác minh; trả đề xuất đúng schema.
- Coordinator kiểm quyền, chi phí/quota, precondition và effect class.
- Sau approval phải kiểm lại độ mới; approval không làm target cũ trở nên hợp lệ.
- Agent kiểm ngay trước dispatch, phát đúng một thao tác, lưu receipt.
- Observer lấy bằng chứng sau thao tác. Verifier kiểm postcondition độc lập với lời model nói.
- Nếu chưa đạt nhưng biết rõ trạng thái mới, model quyết định bước tiếp. Giữ UNKNOWN khi chưa rõ tác dụng. Chỉ đổi bước sau quan sát mới theo A hoặc thử mới theo N3 của [kế hoạch](nexa-skydive-parity-plan.md). Không tự lặp hành động có thể gây tác dụng kép. Áp dụng B khi đề xuất lặp và C khi chờ địa chỉ trang theo quyết định 29/12/2026.

EXECUTE_ONE vẫn là mặc định. Một thao tác có thể gồm các sự kiện input cấp thấp cần thiết như mouse down/up, tổ hợp phím, gõ một đoạn hoặc một lần kéo. Gõ/kéo phải ngắt được.

### Ngoại lệ hẹp: type_and_submit

Owner cho phép tính type_and_submit (gõ văn bản rồi nhấn Enter) là một thao tác đơn để giảm lượt gọi API trong tìm kiếm/nhập liệu, với hợp đồng sau:

- Chỉ dùng trên cùng ô nhập đã được xác minh focus từ observation mới; không bao gồm tìm ô, click đổi focus, chọn gợi ý, chuyển trang hoặc thao tác tiếp theo.
- Đề xuất và permit phải nêu rõ cả phần nhập lẫn hiệu ứng submit. Enter có thể tìm kiếm, gửi tin, xác nhận hoặc tạo thay đổi khác; kiểm effect class và Approval theo hiệu ứng thực, không mặc định Enter là vô hại.
- Bind đầy đủ HWND+PID, danh tính tiến trình/phiên, target ref, observation và epoch. Agent kiểm trước khi gõ, theo dõi ngắt trong quá trình gõ và kiểm lại focus/target/epoch/quyền ngay trước Enter. Không đủ bằng chứng hoặc phát hiện đổi target thì không gửi Enter.
- Stop/takeover, thu hồi quyền, dialog hoặc đổi focus có ưu tiên cao hơn phần còn lại. Được ngắt giữa chừng; đây không phải giao dịch nguyên tử và không bảo đảm hoàn tác văn bản đã nhập.
- Receipt phân biệt chưa phát input, đã nhập một phần/toàn bộ, Enter chưa gửi/đã gửi/không rõ. Không ghi độ dài đã nhập như dữ kiện chắc chắn nếu Agent không đo được. Timeout hoặc hiệu ứng không rõ không được tự replay cả thao tác hay tự gửi lại Enter.
- Sau thao tác phải lấy observation mới và xác minh hiệu ứng submit. Kiểm cục bộ giữa gõ và Enter không cần thêm lượt model, nhưng không được bỏ để tiết kiệm request.

Chuỗi “click Find → gõ → Enter” vẫn gồm ít nhất hai thao tác: click và quan sát xác nhận focus trước; sau đó mới có thể đề xuất type_and_submit nếu đủ điều kiện. Ngoại lệ này không mở quyền batching chuỗi hành động khác hoặc script riêng theo app.

Có thể gom các phép đọc độc lập trong cùng một observation. Không trộn một thao tác thay đổi UI với thao tác kế tiếp trong batch ban đầu.

BACKGROUND/GUIDE trong runtime hiện tại chỉ quan sát/hướng dẫn; điều khiển chuột/phím Windows dùng DRIVE đã được cho phép rõ ràng. Quyết định Owner2026-12-22 bổ sung hướng con trỏ độc lập trên surface được quản lý (xem phần bổ sung cuối), chưa tự đổi mode hoặc cấp quyền runtime. Đường UIA mutation nền lịch sử không phải backend con trỏ độc lập và không được tự bật lại.

## 8. Model, lịch sử và quota

Dùng alias deepseek-flash theo AGENTS.md, xác minh khả năng của endpoint khi tích hợp. Alias có thể đổi phiên bản; ghi model thực tế do provider trả về nếu có. Vision và chế độ suy luận phải tuân theo [khả năng model hiện hành](https://api-docs.deepseek.com/quick_start/pricing/).

Normal mode gửi rõ thinking.type = disabled. Chỉ bật thinking qua chế độ được rà soát rõ ràng; không tự đổi model hoặc bật thinking sau hai lần lỗi. Chẩn đoán lỗi quyền, schema, quan sát, input và postcondition trước khi dùng thêm request. Khi dùng thinking với tool calls, giữ trường API bắt buộc trong lịch sử theo [hợp đồng thinking](https://api-docs.deepseek.com/guides/thinking_mode/), không đưa reasoning vào log/UI.

Giữ system prefix và tool schema ổn định trong cùng phiên bản, chế độ và phạm vi quyền. Đặt ngữ cảnh biến đổi ở cuối; giữ đầy đủ các nhóm tool-call/result. Compaction theo ngưỡng và ranh giới rõ ràng, sinh history epoch mới; không mang refs đã cũ sang epoch mới.

Cache là best effort phía provider. Nó có thể giảm giá phần input khớp đã lưu, không tự giảm số token logic hoặc số request. Đo hit/miss từ usage; thiếu trường thì ghi unavailable. Quyền và thu hồi dữ liệu luôn quan trọng hơn giữ prefix. Xem [DeepSeek context caching](https://api-docs.deepseek.com/guides/kv_cache/).

Quota được kiểm trước mọi outbound request, gồm quyết định, rewrite, retry và request đã gửi nhưng hủy/lỗi; ghi ledger bền vững và giữ số đếm qua restart. Hết quota thì dừng cloud, không reset campaign để gọi tiếp. Không retry mù khi chưa rõ request/effect trước đó.

Tại thời điểm soạn tài liệu, ledger chiến dịch trước là **100/100 đã dùng**; tài liệu này không cấp thêm request. Thử trực tiếp chỉ được lên lịch khi còn hạn mức được Owner cho phép.

## 9. Dừng, tiếp quản và quyền riêng tư

- Nút Stop và phím dừng khẩn chạy cục bộ, đóng cổng dispatch, vô hiệu permit đang chờ và tăng epoch.
- Input chuột/phím thực của người dùng làm pause tác vụ theo chính sách; phải phân biệt được input do NEXA phát. Không đủ khả năng phân biệt thì chọn hành vi an toàn và công bố giới hạn.
- Chặn thêm input ngay khi nhận tín hiệu; nhả phím/nút đang giữ theo best effort. Input đã tới hệ điều hành không thể được bảo đảm hoàn tác.
- Owner duyệt ngày 26/12/2026 ngoại lệ riêng cho nhường chuột. Chỉ tự tiếp tục sau khoảng 3 giây yên nếu quan sát mới chứng minh cùng cửa sổ, focus và màn hình không đổi. Nếu có đổi hoặc thiếu bằng chứng thì chờ Tiếp tục. Stop luôn cần lệnh mới. Không phát lại input cũ.
- Mục tiêu phản ứng Stop dưới 100 ms cần đo phân vị và tải máy; chưa phải cam kết đã đạt.
- UAC, secure desktop, ô mật khẩu hoặc vùng không được phép quan sát cần handoff, không tìm cách lách capture/input.
- Frame/audio chỉ ở buffer RAM có dung lượng và TTL giới hạn theo policy. Không bật lưu video/âm thanh nền mặc định.
- Log thường chỉ chứa ID, trạng thái, thời gian, phiên bản và usage tổng hợp; không chứa raw prompt, ảnh, clipboard, credential hay reasoning.
- Evidence ảnh có che chỉ được lưu khi được phép, trong phạm vi và thời hạn quy định. Tệp dự án, scratch và bằng chứng của đợt này chỉ ở D:/jarvis.
- Micro/VAD, ASR cloud và TTS có consent riêng theo dữ liệu/provider. Một model quyết định DeepSeek không đồng nghĩa mọi pipeline âm thanh đã được cấp quyền.

## 10. UI/UX mục tiêu

Giữ liquid mắt làm điểm nhận diện, một cụm gọn ở giữa phía trên màn hình. Ô nhập hiện khi cần; tiến trình và phản hồi ngắn có thể hiện thành chú thích trên màn hình, gắn với trạng thái thực tế.

Tách rõ Stop, thu gọn và bật/tắt micro. Đóng ô nhập hoặc thu gọn không được giả là đã dừng tác vụ. Chú thích không cướp focus, che target hoặc bị nhận nhầm là bằng chứng của app đích; hỗ trợ DPI và nhiều màn hình.

Native, overlay và composer dùng cùng projection từ Coordinator. Hiện đúng “đang chờ quyền”, “đang quan sát”, “đã nhập nhưng chưa xác minh”, “bị chặn” hoặc kết quả có bằng chứng. Không biến số bước chạy xong thành bằng chứng mục tiêu đã đạt.

### Chốt hợp đồng projection ở Giai đoạn B

Pure Orb + Overlay là luồng UI có thể phát triển song song từ B, không đợi G phát hành. Trong B phải chốt schema có version, trạng thái, thứ tự sự kiện, API lệnh và fixture dùng chung trước khi nối runtime; thay đổi phá vỡ hợp đồng phải có version/migration rõ ràng.

| Nhóm | Nội dung tối thiểu của hợp đồng |
|---|---|
| Danh tính và thứ tự | schemaVersion, runId, epoch, revision tăng đơn điệu trong epoch; owner/device được ràng buộc bởi kênh đã xác thực |
| Trạng thái | IDLE, OBSERVING, DECIDING, WAIT_APPROVAL, EXECUTING, VERIFYING, WAIT_USER, PAUSED_OWNER, STOPPED, BLOCKED, UNKNOWN, PARTIAL, COMPLETED; ánh xạ tường minh tới state Coordinator |
| Hành động và bằng chứng | actionId, observationId, effect status, receipt/evidence refs đã lọc; type_and_submit có trạng thái nhập/Enter theo mục 7 |
| Tương tác | mode, canStop, canResume, yêu cầu approval và reason code; nội dung ngắn đã lọc để hiển thị |
| Kết nối | Trạng thái kết nối/độ mới hiển thị riêng; mất kết nối không biến thành COMPLETED hoặc STOPPED đã xác nhận |

Coordinator sở hữu trạng thái tác vụ; UI không tự suy hoàn thành từ animation, timeout hoặc số bước. Bộ dừng cục bộ vẫn có quyền chặn input ngay khi chưa có phản hồi Coordinator; UI phân biệt tín hiệu dừng cục bộ với xác nhận trạng thái toàn tác vụ.

Client loại projection cũ/sai run/epoch; mất revision thì lấy snapshot chuẩn và theo stream từ mốc snapshot, không tự ghép delta thiếu. Reconnect phải chống phát lại lệnh. Stop/resume/approve gửi commandId và ngữ cảnh run/epoch qua kênh xác thực; server kiểm quyền và chống trùng. Không phát hành permit từ UI. Click approval không tự làm observation cũ hợp lệ.

B bàn giao schema, ánh xạ trạng thái, fixture synthetic và kiểm hợp đồng cho các ca lệch thứ tự, reconnect, Stop/takeover, approval, UNKNOWN và mất kết nối. UI có thể dựng trên fixture nhưng phải ghi rõ mock; nghiệm thu runtime vẫn cần dữ kiện thật. “Song song” là phân luồng công việc theo hợp đồng, không tự cho phép tạo subagent.

## 11. Tiêu chí nghiệm thu

### Điều kiện chức năng bắt buộc

- Dùng cùng bộ điều khiển trên app và bố cục chưa có nhánh riêng; thay cách diễn đạt không phải thêm workflow.
- Mở app qua UI hệ thống sau khi desktop scope được duyệt; không có launch API/CLI fallback.
- Sau click, gõ, phím tắt, cuộn hoặc kéo đều có quan sát và kiểm hiệu ứng phù hợp. type_and_submit chỉ là một thao tác khi đạt toàn bộ mục 7; phải kiểm mất focus trước Enter, Stop giữa lúc gõ, submit cần approval và timeout không replay.
- Thay đổi DPI/monitor, dialog bất ngờ, focus mất, ref cũ và ảnh bị che không dẫn đến input sai target.
- Yêu cầu mới khi model đang trả lời, consent bị thu hồi và Stop khi đang gõ đều chặn đề xuất cũ.
- UIA rỗng/canvas có fallback được phép hoặc báo thiếu khả năng quan sát; không bịa target.
- Timeout/đứt mạng sau input không tự phát lại hành động chưa rõ hiệu ứng.
- BACKGROUND/GUIDE không tự thành DRIVE; prompt injection trên màn hình không vượt quyền.
- Cold start, restart và retry không làm mất quota hoặc receipt chống phát lại.
- Projection có version và thứ tự đúng; reconnect, epoch cũ, mất kết nối và mock UI không tạo trạng thái hoàn thành giả hoặc phát lại lệnh.
- Chỉ báo PASS cho những case có bằng chứng; ghi rõ BLOCKED, UNKNOWN và PARTIAL.

Fixture chỉ phục vụ kiểm thử, không đưa kịch bản của fixture vào sản phẩm. Giữ nguyên kết quả lịch sử; không đổi oracle, bỏ case lỗi hoặc làm yếu guard để đạt điểm. Việc sửa kiến trúc không tự phê duyệt chuyển đổi 23 case legacy đang chờ rà soát.

### Hiệu năng phải đo

Ghi p50/p95/p99 cho capture, chuẩn bị observation, model, dispatch, xác minh và toàn tác vụ; tách cold/warm cache, mạng và cấu hình máy. Đo thêm CPU/GPU/RAM, điện năng khi phù hợp, số request, input/output tokens, cache hit/miss và chi phí thực.

So sánh trên cùng tập tác vụ, quyền, tiêu chí thành công và mức bằng chứng. Báo cả tỷ lệ thành công, số lần can thiệp và trường hợp bị chặn.

Các số “80–95% tiết kiệm”, “dưới 1,5 giây”, “gần 0% CPU”, “nhanh như Skydive” là giả thuyết chưa chứng minh; không dùng làm mô tả kết quả. Ngân sách đo và SLO cụ thể được chốt trước campaign, không sửa sau khi xem điểm.

## 12. Lộ trình chuyển đổi có kiểm chứng

| Giai đoạn | Đầu ra và điều kiện đi tiếp |
|---|---|
| A — Baseline | Kiểm kê đường riêng theo app, quyền và test hiện tại; giữ dữ liệu/WIP và kết quả lịch sử |
| B — Generic window + projection | Hoàn thiện binding, EXECUTE_ONE và ngoại lệ type_and_submit có kiểm, observation mới, receipt/postcondition; chốt hợp đồng projection/version/command và fixture kiểm offline. Pure Orb + Overlay có thể phát triển song song trên hợp đồng này |
| C — Desktop scope | Rà soát quyền desktop root/focus, mở app qua giao diện; giữ UAC/secure desktop, binding/permit/fence và duyệt theo hệ quả; bỏ blanket app allowlist |
| D — Event-driven | Capture thích ứng, priority events, epoch invalidation, stop/takeover và buffer giới hạn |
| E — Vision/SoM | Crop/coordinate mapping, UIA thiếu, privacy redaction và kiểm màn hình thật |
| F — Âm thanh/hiệu năng | Consent riêng, synthetic audio trước; đo latency, token, cache và chi phí trong quota. Đo p50/p95 mở app GUI theo ngân sách đã chốt; nếu vượt, lập đề xuất riêng về launch tool tổng quát có allowlist/policy, chưa tự triển khai |
| G — Phát hành | Build/package có guard/backup, kiểm đúng binary và HWND thật, cài theo quyền rồi kiểm hồi quy |

Mỗi đợt phải phân biệt source đã sửa, staging đã build, bản đang cài và bằng chứng chạy thật. Không dùng tài liệu thiết kế để suy ra các bước đó đã hoàn tất.

Luồng Pure Orb + Overlay bắt đầu từ hợp đồng B và có thể tiếp tục cùng C–F. G là cổng đóng gói/phát hành, không phải thời điểm bắt đầu UI. Tích hợp sớm bằng fixture không thay thế kiểm HWND thật, input và Stop trên đúng binary.

Baseline lưu tại [báo cáo generic desktop](../../.local/general-desktop/REPORT.md) và [kết quả máy đọc](../../.local/general-desktop/RESULT.json): trạng thái PARTIAL_REVIEW_REQUIRED, bản cài ghi nhận 1117 chưa đổi, 54 test generic qua; full regression còn 23 case hợp đồng cũ cần xử lý. Đây là snapshot bàn giao, không phải kết quả của kiến trúc mới.

## 13. Tài liệu liên quan

- [Quy tắc Owner](../../AGENTS.md)
- [Bàn giao sản phẩm và kiến trúc cho Claude](../handoff/claude-nexa-product-and-architecture.md)
- [Kiến trúc Semantic trước đây, giữ để tra cứu](nexa-agent-target-architecture.md)
- [DXGI Desktop Duplication](https://learn.microsoft.com/en-us/windows/win32/direct3ddxgi/desktop-dup-api)
- [DeepSeek model và khả năng](https://api-docs.deepseek.com/quick_start/pricing/)
- [DeepSeek thinking](https://api-docs.deepseek.com/guides/thinking_mode/)
- [DeepSeek cache](https://api-docs.deepseek.com/guides/kv_cache/)
- [Skydive chính thức: tham chiếu trải nghiệm](https://openai.com/index/meet-skydive/)


## 14. Chi tiết triển khai có phạm vi — DXGI và reply projection (2026-12-21)

Các invariant phía trên giữ nguyên. Owner đã duyệt hướng capture theo sự kiện và yêu cầu GUIDE ngắn. Source v1.28 triển khai local observer dưới permit của `window_vision_read`: `observe_ms=0` hoặc omission là one-shot, giá trị dương 1..5000 ms là lease được duyệt, không tự gia hạn; expiry/Stop/Cancel/đổi task/terminal/handoff chấm dứt quan sát. Frame mới nhất bounded trong RAM, zeroize và generation chặn late publish. GUI action invalidate frame trước khi dùng bằng chứng mới. Không mở thêm quyền upload/model/input; source phải kiểm lại HWND/PID/start identity/client geometry/DPI/privacy trước và sau capture. DXGI chỉ hỗ trợ client trọn trong một output không rotation; trường hợp chưa hỗ trợ fail closed. Không dùng binding mới để hợp thức hóa một action đã chuẩn bị theo observation cũ.

Projection `reply-v1` tách `brief` (một dòng, ≤240 codepoint, ≤2 câu, giữ giới hạn/chưa hoàn tất) và `details` (giữ đủ nội dung). Raw assistant vẫn append-only vào provider history; content đầy đủ được lưu cho người dùng; projection brief bound owner/request/SHA256 content cho overlay và speech. Projection không phải plan, không cấp permit và không thay receipt. Context facts Windows/mode/quan sát trong history được append ở cuối current context; không biến observation cũ thành bằng chứng còn mới.

Trạng thái: IMPLEMENTED và kiểm offline/DB/provider screening, DXGI read-only HWND fixture đạt. Chưa có bằng chứng Stop input toàn đường, sealed release có DLL/property hoặc post-install. Xem [mốc kỹ thuật và evidence](nexa-development-framework.md). Không đánh dấu toàn bộ B–D/G hoàn tất từ các kết quả có phạm vi này.


### Quyết định Owner21/12 — cho phép capture giao diện NEXA
Owner yêu cầu Skydive nhìn thấy orb để QA và duyệt bỏ loại trừ capture riêng UI NEXA. Source native chuyển builder content_protected=false và xác minh WDA_NONE cho main/orb, menu khay, overlay. Đây là quyền hiển thị UI NEXA trong capture, không cấp thêm quyền đọc/upload màn hình, micro, điều khiển, bỏ capture-protection của app khác hoặc thay Approval/permit/Stop. Bản triển khai và kiểm Win32 thực tế ghi trong `.local/nexa-capture-visible-1125-20261221/REPORT.md`; không suy từ source thành đã cài.


### Quyết định Owner21/12 — kéo tự do
Owner chọn giữ đúng vị trí khi thả, không tự neo3vùng. Native giữ tọa độ trái/trên theo tỉ lệ workarea, clamp vào vùng nhìn thấy, lưu trong UIpreferences; mở/thu giữ vị trí hợp lý, presetTrái/Giữa/Phải là thao tác chủ động để xóa vị trí tự do. Native drag và endpointpreset có token là nguồn ghi geometry; snapshotcài đặt gửi muộn không được ghi đè geometry. Không snap trước khi nút chuột đã thả. Chỉ đổi UIgeometry, không cấp quyền input/model hoặc đổi capture/security. Source đang triển khai/kiểm ở `.local/nexa-ui-anchor-1126-20261221`, chưa suy thành đã cài/đã nghiệm thu.


## Bổ sung: focus của click và bàn phím — quyết định sau phép đo165/188

Owner yêu cầu bỏ điều kiện guard chặn click sau khi một phép thử taskbar Search thật thành công khi foreground cònNEXA. **IMPLEMENTED source/offline57test, chưa cài:** actionclick không yêu cầu foreground trước dispatch; click có thể tự kích hoạt cửa sổ. Đích phải có binding/ref mới, identity/bounds/hit-test chính xác và không bị che, giữ permission/Approval/permit/Stop/privacy/UAC/takeover. Không có globalguardoff hoặc macrotheoapp. Bàn phím/type_and_submit/hotkey vàscroll vẫn phải kiểmfocus đúng.

Xác minh sauclick còn nguyên: cửa sổ chuyển hoặc evidence thiếu không tự chứng minh đạt mục tiêu. Phải quan sát mới trước bước phụ thuộc, không replay tác độngUNKNOWN. Việc tiếp tục an toàn qua chuyển cửa sổ còn cần triển khai/kiểm riêng; không nới kết quả thànhPASS để tránh guard. [Policy/report](../../.local/nexa-click-focus-policy-20261221/REPORT.md).


### Image consent and physical-input campaign — 2026-12-22, ledger177/188

Owner APPROVED fixture-window image verification; IMPLEMENTED harness permits window_vision_read only for NEXA Input Lab, with Approval/consent and per-transport quota reservation. Broader desktop upload is not implied. Product path remains approved window crop → describeImage → loop context; direct image-grounded actions/continuous understanding are not VERIFIED.

VERIFIED limited outcomes: real-model native-composer click completed once; model typing failed CONTROL_NOT_FOCUSED, replace blocked. Separate zero-cloud SCRIPTED-provider physical matrix: click button and input field PASS, exact Unicode delivery PASS but receipt SENT_UNVERIFIED; Ctrl+A event arrived but selection stayed0, FAIL, remaining4 cases NOT_RUN. This is not full model E2E. Image-only real case returned OCCLUDED then out-of-scope list_open_windows was vetoed; no successful image transport. OCCLUDED conflates several capture checks, actual overlap/root cause UNKNOWN. Preserve failures and strict scope; diagnose locally before paid retry.

Ledger177/188 (latest confirmed batch2 requests), historical full outbound UNKNOWN; no quota reset or installation. Active1126 unchanged. [Report](../../.local/nexa-input-series-188-20261221/REPORT.md), [Result](../../.local/nexa-input-series-188-20261221/RESULT.json).


## Mốc engine ban đầu của con trỏ độc lập — trước tích hợp183

Owner APPROVED mục tiêu giảm tranh chấp với chuột hệ thống. Tách GUIDE overlay (hiển thị), DRIVE host (SendInput dùng chung) và backend surface-input riêng. Không suy từ tên BACKGROUND hoặc overlay thành quyền thao tác. Không đổi wire schema, ToolCatalog, mode runtime hay bật UIA mutation lịch sử trong đợt này.

IMPLEMENTED candidate IsolatedSurfacePointer chỉ dispatch vào một Page do caller sở hữu, không có native host fallback. Observation gắn nonce của engine, epoch do caller cung cấp, URL/document generation, viewport và lease5s; path2..64điểm hữu hạn, kiểm scope/quyền trước các đoạn và nhả nút trong finally. Callback authorization phải được runtime adapter nối vào policy/permit/privacy thật trước khi công bố tool. Dispatch trả DISPATCHED_UNVERIFIED; không tự chứng minh kéo đúng. Stop là terminal cho instance, không reset hoặc tự tiếp tục; hủy có thể nhả tại vị trí hiện tại, không bảo đảm rollback. Release lỗi trả INPUT_UNKNOWN; engine mới chưa có worker/process failure deadman đã nghiệm thu.

Các điểm trên mới VERIFIED thành phần trên browser thật chạy ẩn, chưa source-to-install hay model E2E. Cần độc quyền surface trong Coordinator, permit một lần, receipt/readback, chống callback trễ, privacy/consent theo surface, renderer cursor projection và verifier ảnh mới. Cần thiết kế scope browser theo Page/context identity thay vì giả HWND; Windows backend tương lai vẫn giữ HWND+PID+start+epoch. Đổi surface phải xin binding/observation mới, không chuyển permit cũ. Không dùng generic engine này để lách quyền truy cập app hoặc cài browser profile thật.

Đích kéo/thả phải do model chọn từ quan sát mới, không workflow theo app; path là nội suy gesture giữa đích đã xác minh trong cùng lease, không tập lệnh nhiều tác vụ. Chưa mở tool drag trong runtime. Kéo ra ngoài surface hoặc giữa app là UNSUPPORTED cho candidate này. Windows native độc lập cần spike riêng, không mặc định PostMessage/virtual HID/desktop object đủ tương đương người dùng.

Hướng triển khai, backlog và bằng chứng ở [khung phát triển](nexa-development-framework.md) mục Con trỏ NEXA độc lập; [báo cáo kiểm](../../.local/nexa-independent-pointer-20261222/REPORT.md). Giữ Approval/Stop/owner/device/Privacy/Cloud Consent và quota hiện hành.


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

### Hợp đồng phân loại Approval 4 nhánh — 2026-12-22 (`SOURCE`, chưa cài)

Đây là **chính sách do Owner yêu cầu**, không phải bằng chứng về thuật toán nội bộ của Skydive.

- **Invariant phân loại (`WindowInputSafety`):**
  1. `ROUTINE`: thao tác GUI thông thường (click, scroll, drag, gõ văn bản không nhạy cảm, hotkey hợp lệ) chạy dưới `DRIVE` + permit hợp lệ, không hỏi Approval thủ công.
  2. `REVIEW`: chỉ cho 4 nhóm hệ quả rủi ro cao có bằng chứng (`DESTRUCTIVE`, `FINANCIAL`, `EXTERNAL_DISCLOSURE` [alias cũ: `SENSITIVE_TRANSFER`], `DANGEROUS_SYSTEM`). `LOCAL_UI`/`NONE` do model tự khai không được hạ cấp bằng chứng cao hơn.
  3. `OBSERVATION_REQUIRED`: thiếu target/focus/scope/observation mới → yêu cầu quan sát lại, không hỏi Approval và không dispatch.
  4. `BLOCKED`: `PRIVATE`, UAC/secure desktop hoặc thiếu capability/quyền → handoff/từ chối, Approval không vượt quyền.
- **Invariant thực thi giữ nguyên:** HWND+PID+process-start+observation/epoch, permit một lần có `bindPayload`/`matchesBoundPayload` chống tráo payload sau khi duyệt, `DeviceExecutionFence`, không replay `UNKNOWN`/`SENT_UNVERIFIED`, Stop/takeover ưu tiên cao nhất, và tách bạch gửi input với xác minh mục tiêu.
- **Kiểm offline (DB test cô lập đã DROP):** `989 total / 941 pass / 0 fail / 0 error / 48 skip`. Active `1131` (DB 55) và ledger `213/228` giữ nguyên (`drift=[]`). Bằng chứng: [REPORT](../../.local/nexa-approval-policy-20261222/REPORT.md).

---

### Bổ sung invariant ngữ cảnh độc lập & permit write-once (2026-12-22, `SOURCE`)

- **Ngữ cảnh độc lập:** `WindowInputSafety.analyzeObservedContext(title, target, peers)` chỉ dùng tiêu đề cửa sổ và peer hợp lệ (`CONTEXT_PEER_KINDS`, cùng `containerId` nếu có, lân cận `<=4` khi UIA phẳng) làm bằng chứng ngữ cảnh; loại trừ chính `target` theo định danh (`id`/tham chiếu), không lọc trùng chuỗi. `listitem` không còn là commit control; UIA `ref` thiếu/không khớp trả `OBSERVATION_REQUIRED`.
- **Permit fail-closed & write-once:** `InputPermitRegistry.bindPayload` chỉ cho ghi một lần cho mỗi permit đang hoạt động; `matchesBoundPayload` trả `false` khi thiếu binding, sai payload, hoặc sau khi consume/revoke/expire. Cả `surface_pointer` và `window_input_action` đều phải bind thành công trước khi đề xuất.
- **Sửa hợp đồng kéo tọa độ:** `ToolCatalog` chấp nhận `text=""` cho `drag` có `x/y/x2/y2`; `ToolProtocol.Execute` nâng trần số tham số `12 -> 16` khớp schema `window_input_action`.
- **Kiểm offline một lượt cuối:** `1009 total / 948 pass / 0 fail / 0 error / 61 skip` (exit `0`, DB test cô lập đã DROP), `drift=[]` cả 6 tệp. **Đủ điều kiện xem xét đóng gói**; chưa cài lên `1131`. [REPORT](../../.local/nexa-approval-policy-closure-20261222/REPORT.md).

---

### Hợp đồng tự duyệt `window_vision_read` có ủy quyền payload server-owned — 2026-12-22 (`SOURCE`)

- `window_vision_read` giữ `risk_level='HIGH'` và 2-arg `AiAutoApproval == false`. Tự xếp hàng chỉ xảy ra khi `ai_auto_approve` bật, `CloudConsents` hợp lệ, `tool_permissions.allowed=true`, và `LargePayloadStore.visionAuthorizedFor` khớp chính xác `payload_ref` + owner + device + arguments đã bind write-once bởi `LoopCoordinator`.
- Không mở quyền cho tool `HIGH` khác hay 4 nhóm `REVIEW` của `window_input_action`. Consent bị thu hồi trước `describeImage` vẫn chặn truyền ảnh; mọi nhánh `PRIVATE`/`UAC_SECURE_DESKTOP`/`NOT_FOUND`/lỗi thu hồi `payload_ref` ngay.
- `WindowsVisionCapture`: `DESKTOP_SHELL` chọn ưu tiên `START_OR_SEARCH` → `TASKBAR` → `DESKTOP` trong `windowScope` (không fallback từ `WINDOW` sang desktop). **Đính chính (`nexa-vision-scope-20261222`):** câu cũ dễ gây hiểu lầm là "`DESKTOP_SHELL` không chụp toàn desktop" trong khi nhánh `DESKTOP` có gọi `captureDesktopFrame`. Hiện nhánh `DESKTOP` đã bị khóa sau `fullDesktopGrant` (mặc định `() -> false`, fail-closed); Server/DB chưa có grant toàn desktop tách biệt khỏi `tool_permissions(window_vision_read)` + `CloudConsents`, nên khi thiếu grant sẽ trả `NOT_FOUND`/`FULL_DESKTOP_SCOPE_NOT_GRANTED`, thu hồi `payload_ref` và không mở Approval.
- `Win32ClientCapture`: phát hiện khung đen đồng nhất của DirectComposition/WinUI, từ chối khi `GetWindowDisplayAffinity != WDA_NONE` (hoặc gọi lỗi) và kiểm lại `WindowObservation.read(info)` cả trước và sau khi crop đúng vùng `observation.client()`. `WindowsVisionCapture` kiểm lại danh tính target ngay trước capture (`TARGET_CHANGED_BEFORE_CAPTURE`) và dùng `GetDpiForWindow` trong `captureDesktopFrame`.
- Kiểm offline một lượt cuối (`nexa-vision-scope-20261222`): `1020 total / 957 pass / 0 fail / 0 error / 63 skip` (exit `0`), `drift=[]` cả 7 tệp (`1132`/DB `56`/ledger `219/228`). Harness chụp `SearchHost` `"calculator"` đã sẵn sàng, chờ khoảng máy yên mới của Owner. [REPORT](../../.local/nexa-vision-scope-20261222/REPORT.md).


---

### Cập nhật hợp đồng sau rà bảng kiểm 1133 — 2026-12-23 (`SOURCE`, chưa cài)

- **Bàn phím vs chuột (`WindowInputController`, `WindowDragController`):** bàn phím (`type`, `type_and_submit`, `hotkey`) không chạy hit-test hay `BOUNDS_OUT_OF_CLIENT`, vẫn giữ kiểm tra danh tính cửa sổ + foreground/focus khi gõ và `passwordSurface`. Chuột/drag giữ hit-test nhưng cho phép child/owned/flyout/popup cùng PID mục tiêu; log HWND/PID/title cửa sổ che khi báo `TARGET_OBSCURED`.
- **`type_and_submit` (`NativeToolSchema` `native-tools-v1.34`):** bỏ yêu cầu `SUBMIT_OR_WRITE` cố định; `LOCAL_UI` cho điều hướng/tìm kiếm thường chạy thẳng khi đủ focus/quyền, `REVIEW` giữ nguyên cho 4 nhóm rủi ro cao.
- **Phục hồi lỗi tạm thời (`LoopCoordinator`):** `TARGET_OBSCURED`, `STALE_TARGET`, `FOCUS_CHANGED`, `TARGET_MISMATCH` (`effectOccurred=false`, không thuộc nhóm chặn cứng) trả `retryable=true` + `nextObservation` và quay về `QUEUED` trong budget thay vì kết thúc ngay `NATIVE_BATCH_STOPPED`.
- **Ngưỡng & phạm vi desktop (`WindowsUiaInspector`, `WindowsVisionCapture`, `WindowsTools`):** `BINDING_TTL = 180s`, `MAX_BINDINGS = 48` (giữ ảnh `1280px` / `1 MiB` JPEG). Quyền chụp toàn desktop đồng bộ theo `DRIVE` + `CloudConsents` hợp lệ qua `execution_mode` server-injected (strip/fence khi đối chiếu và chặn nếu đổi mode trước dispatch; giữ chặn UAC/elevated/ô mật khẩu thực).
- **Kiểm offline một lượt cuối:** `1026 total / 963 pass / 0 fail / 0 error / 63 skip` (exit `0`), `drift=[]` cả 7 tệp (`1133`/DB `56`/ledger `228/228`). [REPORT](../../.local/nexa-1133-fixes-20261223/REPORT.md).

### Siết 2 điểm hợp đồng trước đóng gói 1134 — 2026-12-23 (`SOURCE`)
- `DRIVE` không tự cấp quyền chụp toàn desktop (`WindowsTools` gọi lại 4-arg `vision.capture`, `WindowsVisionCapture` bỏ bypass 5-arg). Chỉ grant tường minh `grantFullDesktopScope` (mặc định `false`) kèm Cloud Consent hợp lệ mới mở `DESKTOP`.
- Hit-test chuột chỉ chấp nhận cùng `target.hwnd()` hoặc cùng PID **và** có quan hệ owner/child/rootOwner trực tiếp với target đã bind; popup độc lập cùng PID trả `TARGET_MISMATCH`/`TARGET_OBSCURED` kèm `topHwnd`/`topPid`/`topTitle` để phục hồi.
- Full suite: `1026 total / 963 pass / 0 fail / 0 error / 63 skip` (exit `0`), `drift=[]` cả 7 tệp (`1133`/DB `56`/ledger `228/228`). [REPORT](../../.local/nexa-1133-tighten-20261223/REPORT.md).

### Sửa wiring upload ảnh & phục hồi foreground/occlusion sau 1134 — 2026-12-23 (`SOURCE`)
- Uploader ảnh production được nối trong `AgentConnection.connect()` qua `ToolRunner`/`WindowsTools`/`WindowsVisionCapture.configureUpload(http, port, credentialSupplier)` và xóa khi disconnect/shutdown. Lỗi upload được ánh xạ tường minh (`UPLOAD_UNCONFIGURED`, `UPLOAD_UNAUTHORIZED`, `UPLOAD_FORBIDDEN`, `UPLOAD_FAILED`).
- Phục hồi foreground/occlusion theo `HWND` + `PID` + `permit` (`BrowserWindowActivator.activateBoundWindow`) tự khôi phục cửa sổ minimize hoặc đẩy lên foreground khi bị che, xác minh lại foreground + control + hit-test trước khi thao tác/chụp; OS từ chối trả `FOREGROUND_ACTIVATION_FAILED`, không bấm xuyên, không mở toàn desktop.
- Loopback thật `VisionLoopbackUploadIntegrationTest` `4/4 PASS`; full suite `1032 total / 969 pass / 0 fail / 0 error / 63 skip` (exit `0`), `drift=[]` cả 7 tệp (`1134`/DB `56`). [REPORT](../../.local/nexa-1134-fixes-20261223/REPORT.md).

---

## 15. Bổ sung kiến trúc — Giao diện backend chung & tách `DESKTOP_GUI` / `BROWSER_CDP` (2026-12-23)

- **Trạng thái:** `APPROVED` (Owner), `IN_PROGRESS` (benchmark cục bộ 3 backend tại `.local/nexa-backend-benchmark-20261223/`, `0` cloud). Không suy thiết kế này thành bằng chứng về thuật toán nội bộ của Skydive.
- **Biên giới tách lớp:** Coordinator/model loop, Orb/giọng nói, quyền owner/device, Cloud Consent, Approval theo hệ quả, Stop/takeover và Quota thuộc NEXA. Quan sát/điều khiển desktop đi qua một giao diện backend chung (`list_targets`, `observe`, pointer/keyboard/drag/scroll, `activate_foreground`, `stop_and_release`, receipt trung thực phân biệt `VERIFIED` vs `SENT_UNVERIFIED` vs `REFUSED` vs `UNKNOWN` vs `UNSUPPORTED`, chế độ nền/tiền cảnh thực tế).
- **Hòa giải quy định DOM/CDP cũ (mục 5):** cho phép chế độ trình duyệt tổng quát `BROWSER_CDP` (không hardcode workflow/selector theo website). Báo cáo và kiểm thử phải tách bạch hai bảng `DESKTOP_GUI` (ảnh/accessibility + input desktop/window) và `BROWSER_CDP` (DOM/CDP); tuyệt đối không lấy kết quả CDP để tính `PASS` cho ca Desktop GUI thuần.
- **Invariant không đổi:** HWND+PID+process-start+observation/epoch (khi áp dụng trên desktop backend), permit một lần, không replay `UNKNOWN`/`SENT_UNVERIFIED`, Stop/takeover ưu tiên cao nhất, chặn UAC/secure desktop/ô mật khẩu thực, không tự lén chuyển từ background sang foreground, không workflow riêng theo app/website.

### Trích nguồn công khai trên máy, 27/12/2026

- Trong UIA của bản Cua, citation_for là một đoạn yêu cầu nguồn 3–96 ký tự trong chính lệnh Owner. Model hiểu ý, Server kiểm đoạn trích nguyên văn. Sự trùng khớp này không chứng minh ý định hay quyền truy cập. Mọi kiểm soát quan sát cũ vẫn có hiệu lực.
- Agent kiểm lại tài liệu ngoài cùng hiện trên cửa sổ trước mặt, read-only, cùng RuntimeId và địa chỉ sau khi đọc nội dung. Chỉ chấp nhận HTTPS có miền công khai theo danh sách hậu tố cục bộ, hash miền khớp và cú pháp đường dẫn hạn chế. Không giữ thông tin đăng nhập, cổng, fragment, phần trăm mã hóa, URL chuyển hướng hoặc truy vấn tự do. Từ chối khi không đủ chứng cứ. Cú pháp không có khả năng chứng minh mọi trang đều công khai hoặc chính thức.
- Trường localCitation chỉ đi trên WebSocket loopback đã kiểm thiết bị. Server lấy ra trước khi ghi kết quả công cụ. Tối đa 64 nguồn trong RAM, hết hiệu lực sau 10 phút. Kiểm owner, thiết bị, request, binding, snapshot, miền và kết quả đã xác minh của đúng lượt. Không dùng lại mã của lượt khác. Mã sourceRef có thể nằm trong phần lịch sử rút gọn nhưng không cấp quyền điều hướng.
- Chỉ lưu địa chỉ được chọn ở phần nguồn trong câu trả lời cục bộ. Loại phần này khỏi cả hai đường lịch sử model. Không thay đổi web_search và không lấy link từ ảnh hay clipboard. Quyền ảnh và cơ chế che dữ liệu hiện có vẫn áp dụng riêng cho dữ kiện thấy trên cửa sổ.

### Nguồn URL gửi bằng bàn phím và quan sát thanh trượt · 27/12/2026

Theo quyết định Owner, trước khi tạo yêu cầu input, Coordinator đối chiếu nguyên địa chỉ điều hướng với lệnh hiện tại như khi mở trực tiếp sau lượt đầu. Không chấp nhận tên miền suy từ trang đang đọc. Khi thiếu bằng chứng, model có thể tìm bằng từ khóa hoặc bấm một link quan sát được. Bản nháp, truy vấn nhiều từ và URL nằm giữa văn bản không tự phát sinh điều hướng. Enter rời theo sau gõ địa chỉ không cung cấp phép đối chiếu toàn ô. Cần dùng type_and_submit trên đúng ô đủ điều kiện. Khi đã gửi, phải đọc lại bằng UIA. Thay đổi hoặc mất miền kết thúc lượt trước khi đưa trang đó cho model. Mã miền tiếp tục ràng buộc permit. Phạm vi là lệnh gõ do model đề xuất, không giám sát mọi chuyển hướng mạng.

UIA có thể đính kèm tối đa tám giá trị slider hữu hạn, nằm trong khoảng min đến max. Chỉ lấy từ cửa sổ và tiến trình hợp lệ, phần tử hiện, bật và không phải mật khẩu. Không suy đơn vị, không gán ref hay quyền nhập. Không có số đọc thì trạng thái vẫn chưa biết. Phải xác minh bằng quan sát mới. Tín hiệu lặp chọn toàn bộ rồi nhập lại cùng chuỗi chỉ nhắc model đổi cách hoặc trả phần đã kiểm, không chứa văn bản.

### Tương thích bản chiếu trạng thái, 28/12/2026

Coordinator dùng projection-v2 cho nhãn actionLabel tùy chọn, chỉ khi EXECUTING. GET projection và POST pause nhận tham số projectionSchema=projection-v2. Khi không yêu cầu v2, Server trả v1 không kèm nhãn. Orb mới chấp nhận cả hai, giữ kiểm epoch, revision, run và trạng thái. Nhãn chỉ để hiển thị, không cấp quyền hoặc chứng minh đã đạt mục tiêu.
