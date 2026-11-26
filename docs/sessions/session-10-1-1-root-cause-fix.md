# Session 10.1.1 · Root cause fix

**PARTIAL** — Các lỗi nhận diện mới đã được tái hiện và sửa, Windows Agent xác minh pin/RAM, YouTube xác minh đúng kênh và mở video. Phát video trong normal browser chưa có capability trả bằng chứng phát nên yêu cầu “bật” kết thúc với trạng thái partial và thông báo tương ứng.

## Runtime và phân loại nguyên nhân

Lúc audit, main chạy `session-10-1`, Flyway V11, Server SHA `A950001BE1D91DACB34134D5544ECBAC60B9C7FD88BA142B07756EAACFF4FBC2`, Agent SHA `40BA9D78A4F5297CC463566CC43E48EF083A36D25953B269856B50BF645A8D72`. Cặp JAR cài khớp manifest. Vì vậy **VERSION_MISMATCH không phải nguyên nhân quan sát được**. So sánh Environment A dùng chính cặp JAR này trong schema/credential thử riêng, Environment B dùng candidate trong cùng PostgreSQL thử ở cổng 55440. Các chỉnh sửa Agora/Tauri và script launcher đang có được giữ trong workspace.

Audit quyền chính bằng truy vấn chỉ đọc cho thấy tool pin đã bật và có Trusted Scope, RAM đã bật, `youtube_entities` có trong registry nhưng chưa có quyền bật ở thiết bị chính. `ToolPermissions.allowed` mặc định tắt tool này khi chưa có bản ghi cấp quyền. Đây là **PERMISSION_OR_CAPABILITY_ISSUE** thứ hai cần Owner xử lý sau khi câu được nhận diện. Lần nâng cấp này giữ các quyền hiện có. Owner vào Tools để bật **Tìm kênh và video YouTube** trên đúng thiết bị; thao tác mở URL vẫn có Approval riêng.

| Lỗi | Trace A (10.1) | Trace B (candidate) | Kết luận |
| --- | --- | --- | --- |
| “pin máy tôi đang có bao nhiêu %” | Normalized giữ nguyên, SystemIntent/TaskIntent/direct đều null; localWithoutConsent=false | Proposal `get_battery_information({})`; localWithoutConsent=true | PARSER_OR_ROUTER_DEFECT trong `SystemIntent.BATTERY` và full-match dự phòng ở AdvancedIntents. Các thành phần sở hữu, “đang có”, đơn vị % chưa được ghép trong câu hỏi. |
| Câu YouTube thiếu liên từ và “bật 1 video bất kỳ” | YouTubeIntent=null; TaskIntent plan rỗng, clarify=true; API trả TASK_INTENT_UNCLEAR trước Approval | `youtube_entities(channel="trực tiếp game garrymod", order="relevance") → browser_open_in(_select="any", _playbackRequested=true, browser="brave")` | PARSER_OR_ROUTER_DEFECT tại PREFIX, SELECT và selector trong YouTubeIntent. Tên kênh/topic còn ghép được giải quyết bằng observation có ID thực. |
| “Máy còn mấy phần trăm pin?” | Null ở cả ba nhánh | Tool pin | Họ câu hỏi chỉ có “bao nhiêu” trước đây. |
| “Xem lượng RAM đang sử dụng.” | Null ở cả ba nhánh | Tool metrics | Nhóm cũ chưa nhận cấu trúc lượng tài nguyên sau động từ đọc. |
| Chọn “video đầu tiên” và câu âm lượng Session 10.0 | Các bản sửa cũ đang hoạt động | Giữ đường định tuyến và quyền tương ứng, có Windows readback | Regression kiểm tra cả câu đơn và câu nhiều bước. |

Đầu ra Qwen người dùng đã cung cấp được lưu trong [báo cáo điều tra](../research/session-10-1-1-github-bug-investigation.md). Probe A dùng Mock để quan sát việc không tạo tool và nhận lại câu trả lời Mock chung; không tái tạo nguyên văn lời Qwen đã nói trước đây. Probe A chọn Qwen mà thiếu consent trả HTTP400, chứng minh câu chưa được nhận là lệnh cục bộ. Evidence phân biệt rõ dữ liệu fixture parser, transport/policy và kết quả Windows thật.

## Thay đổi triển khai

- `SystemQuestion` ghép subject, sở hữu, động từ trạng thái, interrogative và đơn vị trong full-match chỉ đọc. SystemIntent tái sử dụng họ mới trước các mẫu cũ. Có dấu hỏi và % vẫn chọn tool pin/RAM; phủ định và câu hướng dẫn tiếp tục bị chặn khỏi thao tác.
- `YouTubeIntent` nhận ranh giới động từ tìm kiếm sau browser dù thiếu “và/rồi”, nhận “mở/bật/phát một/1 video”, giữ kiểu chọn “any”, ordinal và unspecified riêng. Các câu managed-playback cũ giữ đường thực thi cũ. Đích video, Wi-Fi và “app đó” được loại khỏi đường tự tra Application Catalog khi thiếu thông tin phù hợp.
- Bỏ mẫu chia topic chỉ riêng Garrymod trong COMPACT_TOPIC. Khi tên/topic thiếu delimiter, giữ cụm gốc cho retrieval. `YouTubeChannelQuery` đối chiếu tên kênh có cùng ranh giới từ với kết quả quan sát, xác minh trang kênh rồi mới lấy phần topic còn lại. Alias Garrymod → Garry's Mod dùng cho truy vấn game, ID kênh chỉ đến từ nguồn. Các kênh cạnh tranh trả ambiguity, video owner phải khớp.
- `YouTubeSelection` chọn ANY từ danh sách đã xác minh. Cách hiện tại chọn mục hợp lệ đầu tiên trong danh sách để retries cùng task giữ ổn định. FIRST/SECOND theo thứ tự đã lưu, UNSPECIFIED cần duy nhất một mục. LATEST tiếp tục cần nguồn xác minh ngày, không lấy thứ tự relevance làm thay thế.
- `AgentTasks` giữ cờ yêu cầu playback nội bộ, bỏ trước khi gửi arguments sang tool. Normal Brave xác nhận URL/PID launch. Khi yêu cầu phát chỉ đạt mức này, task trả PARTIALLY_SUCCEEDED/PLAYBACK_NOT_VERIFIED. Các bước đã xác minh vẫn được giữ trong lịch sử.
- `CommandDiagnosis.inspect` là hàm đọc thuần dùng đúng TaskIntent và AdvancedIntents. `AiTurns.claim` dùng kết quả của lần kiểm tra đó cho task/action thực. Production log ghi Turn ID, route, tool code, rejection reason và điều kiện fallback, không ghi câu hoặc giá trị entity. Log planning có `dispatch=false` cho thời điểm này; ToolDispatcher và AgentTasks tiếp tục ghi request ID/thực thi ở các mốc sau.
- Khi policy trả PERMISSION_REQUIRED, Chat hiện giải thích công cụ chưa bật và hướng dẫn bật quyền trong Tools. Schema, capability, Owner, DPAPI, pairing, fingerprint, Trusted Scope, Cloud Consent, giới hạn bước và idempotency hiện tại tiếp tục áp dụng.

Nguồn câu giả lập và JSON trace có nguyên văn nằm ở `tests/command-intelligence`, `RootCauseTest`, `CommandDiagnosisTest`. Trace sau có `SYSTEM_READ_FAMILY_NO_FULL_MATCH`, `YOUTUBE_ENTITY_FAMILY_NO_FULL_MATCH` hoặc `ACTION_BLOCKED_BY_NEGATION_OR_QUESTION` theo kết quả thực của từng parser. Logs production loại nội dung và dùng correlation ID để nối tới Policy/Agent/Chat. Các câu đơn giản có tool cục bộ không dùng Cloud. JSON Qwen lỗi giữ cơ chế từ chối, tránh sửa ý định hoặc gửi lại thao tác chưa rõ.

## Kết quả corpus và hiệu năng

| Bộ đo cùng nhãn | A · 10.1 | B · 10.1.1 | Trạng thái |
| --- | --- | --- | --- |
| Corpus cơ chế mới, route và selector đúng | 25/56 | 56/56 | PASS |
| Holdout mới, chốt trước khi chấm | 6/18 | 18/18 | PASS |
| Ứng viên hành động sai ở câu kỳ vọng no-action (corpus mới) | 2/56 | 0/56 | PASS |
| Bỏ sót route dự kiến (corpus mới) | 22/56 | 0/56 | PASS |
| Bỏ sót route dự kiến (holdout mới) | 9/18 | 0/18 | PASS |
| Session 10.0 corpus | 174/174 baseline | 174/174 | PASS |
| Session 10.1 corpus và holdout cũ | 76/76 và 16/18 baseline phiên trước | 76/76 và 18/18 | PASS |

Đây là số đo nhận diện/đường thực thi trên tập hữu hạn. Hai ứng viên sai ở baseline là đường tra ứng dụng cho đích không đủ dữ liệu, chưa qua Policy và không được coi là hai lần thực thi Windows. Slot/cấu trúc exact JSON được assert riêng ở các unit test cho cụm channel/topic, selector, browser, phần trăm và giá trị đọc, cùng Windows E2E. Chưa chấm exact argument JSON cho mọi câu trong corpus.

Trong lần `clean verify` cuối, corpus 56 trung bình 202,4 µs/câu, holdout 18 là 168,7 µs, corpus 174 là 525,7 µs. Baseline chạy chấm riêng lần đầu đo 463,2 µs và 10.017,6 µs ở holdout; thứ tự khởi tạo JVM khác nhau nên không kết luận mức tăng tốc. Đầu vào fixture và kết quả UTF-8 được xuất tại `trace-before.json`, `trace-after.json` và `diagnosis-after.json`.

## Windows E2E và hồi quy

| Hạng mục | Trạng thái | Kết quả thực |
| --- | --- | --- |
| Pin câu mới + holdout cũ | PASS | Cả hai gọi tool pin, Approval, Agent trả 100%, cắm AC, không sạc. 1.534 ms và 782 ms đầu-cuối trong lượt cuối. Có sampledAt. |
| RAM holdout cũ | PASS | Agent đọc 13,4/15,8 GiB, 84,6%, khả dụng 2,4 GiB. Chat formatter dùng payload,1.205 ms đầu-cuối. |
| Quyền chưa bật, Deny và no-context | PASS | Lần đầu tool pin không được bật trả PERMISSION_REQUIRED kèm giải thích,0 request/Approval. Deny không có execution. “Bật video đó” ở conversation mới không mượn danh sách và trả YOUTUBE_SELECTION_REQUIRED. |
| YouTube câu mới | PASS cho retrieval/navigation; PARTIAL cho playback | Xác minh `UCc_gMV4N9vJtpy7GcMUHaVw`, lấy video đúng owner, ANY chọn `9t99tdLvOms` từ kết quả thật, mở normal Brave sau hai Approval. 14.017 ms đầu-cuối, tool mở URL mất khoảng53 ms từ dispatch tới Agent finish. Task trả PARTIALLY_SUCCEEDED, không tạo lời khẳng định đã phát. |
| Chọn video đầu tiên | PASS | Cùng conversation/device dùng danh sách vừa xác minh, mở URL đúng,3.050 ms. Request lặp cùng Idempotency-Key giữ nguyên Turn ID và một record. |
| Qwen fallback | PASS | Không consent có0 Cloud call. Có consent cho câu kiểm thử tổng hợp gọi Qwen HTTP 200,1.263 ms,105 input/20 output token. Backend từ chối TASK_PLAN_SCHEMA_INVALID và không dispatch. |
| Session 10.1 channel/process | PARTIAL ở lượt đồng thời; PASS ở lượt riêng cho lựa chọn | Lượt đồng thời xác minh kênh nhưng source trả videos rỗng, hệ thống không mở tùy tiện. Lượt riêng trả danh sách rồi mở mục đầu 5.748 ms và follow-up thứ hai 1.013 ms. Đây là EXTERNAL_RETRIEVAL_FAILURE/biến động source tại lượt đầu, chưa chứng minh lỗi timing cụ thể. Probe public độc lập quan sát29 video; evidence giữ cả các lượt. |
| Volume 10.0 | PASS | Sáu cách nói xác minh 20% qua Agent/Core Audio, Deny/Allow Once/scope/Revoke giữ đúng. Phục hồi mức âm lượng và mute ban đầu. |
| Session 08/08.1/08.2 | PASS cho planner/routing; PARTIAL cho managed playback | Tám scenario task, cancel, trạng thái partial, restart và offline hoàn tất. BrowserResolver, SSE task.status, idempotency và persisted trust qua. Cold Edge10.835 ms, full scan52.063 ms, warm751–2.858 ms khi nhiều test chạy đồng thời. Managed video còn PLAYBACK_TIMEOUT. |
| Qwen Chat/TTS, Stop/Replay | PASS | Chat HTTP 200,1.195 ms,112 input/38 output token. Một job TTS FINISHED,231 ký tự,107 input/256 output token; Replay dùng cache, Stop STOPPED. Chất lượng âm thanh nghe thực tế chưa được chấm. |
| Maven clean verify | PASS | Baseline và candidate qua. Hai bài wake word opt-in bỏ qua được ghi rõ trong log. |
| Angular production build | PASS | Bundle production trong18,9 giây trên bản sao. Không cần adapter/API rendering mới. |
| Launcher staged update và rollback | PASS | Bản sao dùng cổng/mutex riêng nâng từ10.1 lên `session-10-11` cùng Flyway V11,26,2 giây, SHA credential giữ nguyên. Lượt warm11,0 giây và PIDs giữ nguyên. Cặp JAR 10.1 cùng V11 là đường quay về có sẵn. |
| Desktop/WebView2 | PARTIAL | API request/response và cookie/CSRF qua gateway đang dùng đã được kiểm trong lượt hỗ trợ đăng nhập trước đó. Owner xác nhận Desktop đăng nhập lại được. Chưa chạy executable Desktop chính với candidate vì runtime chính tiếp tục10.1. Không kết luận nguyên nhân của lỗi đăng nhập thoáng qua. |
| LATEST/EXACT theo ngày | NOT VERIFIED | Resolver browser tiếp tục trả UNSUPPORTED_ORDER khi cần thứ tự ngày chưa xác minh. |

Log evidence nằm trong `D:\jarvis\.local\session-10-11\evidence`. Mỗi lượt E2E ghi Turn ID, request/step status, Approval count, timestamp dispatch/finish và kết quả đã xác minh. Thời gian UI/harness bao gồm polling/Approval. Fallback 0 cho các câu pin/RAM/YouTube nhận diện được. Chưa đo token/fallback cho toàn corpus chạy qua Cloud vì bộ chấm chỉ chạy parser. Không có kết luận độ chính xác ngoài các bộ test này.

## File và phát hành

Source thay đổi gồm `SystemIntent`, `SystemQuestion`, `YouTubeIntent`, `YouTubeSelection`, `YouTubeChannelQuery`, `YouTubeEntities`, `AdvancedIntents`, `CommandLanguage`, `CommandDiagnosis`, `AiTurns`, `AgentTasks` và `ToolResults`. Test bổ sung `RootCauseTest`, `RootCauseRegressionTest`, `CommandDiagnosisTest`, cập nhật `UnifiedIntentTest` và nhãn corpus 10.1 cho khả năng tìm kênh. Có `vi-v3.tsv`, `vi-v3-holdout.tsv`, `session-10-1-1.cjs`, cùng probe public tùy chọn `YouTubeReadProbe.java`.

Staged duy nhất tại `D:\jarvis\.local\session-10-11`, sequence 1011, tên phát hành Session 10.1.1. Dùng ID này vì launcher chấp nhận định dạng `session-NN-N`. Minimum/target migration đều 11, protocol `browser_modes_v10`, không cần migration mới. Giữ manifest 10.1 làm điểm quay về.

| Artifact | SHA-256 |
| --- | --- |
| Server | `6F524C469FB167AD6F55824E65FCB54F350CAD4F7E3E2A6A27E6BDDB0FEE5E82` |
| Agent | `C3BC2A01D7154EEC754900D6424BA7393B0A5676BF25511822C3871A64AE60AB` |

Khi muốn cập nhật, chạy `.\jarvis.cmd` trong `D:\jarvis`, chọn 1. Launcher kiểm tra SHA, backup DB/JAR, health, Agent và Web theo quy trình hiện có. Chọn 2 để giữ phiên đang chạy. Rollback trên V11 bằng cách dừng đúng cặp Server/Agent, xác minh và phục hồi hai JAR 10.1 từ release hoặc backup, phục hồi metadata active release 10.1 rồi cất manifest 10.1.1 khỏi danh sách staged. Source cũ nằm trong `source-before`; chỉ phục hồi file đã thay đổi nếu SHA source hiện tại khớp bản đã publish để tránh mất chỉnh sửa mới. Giữ credential/DB và pairing trong quá trình này. Nếu có `update-pending.txt`, làm theo [quy trình Session08.2](session-08-2-performance-startup.md) sau khi đối chiếu artifact/schema.

Các giới hạn chính còn lại là nguồn YouTube public không ổn định, bằng chứng phát normal browser chưa có, thứ tự ngày chưa hỗ trợ, và chưa chạy candidate trong executable Tauri chính. Các trường hợp đó được trả trạng thái thật để Owner kiểm tra.
