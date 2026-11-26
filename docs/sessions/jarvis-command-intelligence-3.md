# JARVIS Command Intelligence 3.0

**PARTIAL** — Bản sửa đã xác minh trên Windows Agent với sáu cách nói đặt âm lượng và thao tác IntelliJ/RAM. Phát video YouTube trong managed browser chưa xác minh được. Các trạng thái bên dưới áp dụng cho từng hạng mục.

## Audit và nguyên nhân

- Baseline Git `1f9206c2b325596c95cbdd1898fbd7b1613e42b8`, JDK 21, active release `session-09-2`, Flyway V10. Dùng checkout và PostgreSQL kiểm thử riêng. Các thay đổi Agora trên Angular đã có từ trước.
- `ChatController → AiTurns → TaskIntent / AdvancedIntents` định tuyến câu gốc. Normalizer cũ gỡ được một vài lời gọi và hậu tố. “alo set âm lượng về 20% cho tôi” còn “alo” sau khi gỡ “cho tôi”, nên không có `set_system_volume`. “set âm lượng về 20%” khớp trực tiếp và lập yêu cầu Windows.
- Câu đầu có thể đi vào Chat Qwen khi có consent. Đường chat không có tool request và bộ lọc cũ tập trung vào lời xác nhận đã làm. Câu “tôi sẽ yêu cầu Windows Agent điều chỉnh…” lọt qua như Chat thành công.
- Trước bản sửa, lệnh thực thi trực tiếp và kế hoạch nhiều bước đã đi qua `ToolRequests`, `ToolRegistry`, `ToolCatalog`, thiết bị của Owner, `ToolPolicy` và Approval hoặc Trusted Scope. `ToolResults` kiểm tra dữ liệu Agent trả về, `ChatText` dùng bằng chứng đó trước khi hiển thị thành công. Planner lưu từng bước, permission, dependency và kết quả, phát SSE theo turn/task/request ID. Giữ cơ chế lưu trữ, idempotency, cancel và timeout.

## Kiến trúc cập nhật

1. `CommandLanguage` tạo chuỗi NFC dùng cho đích và truy vấn. Dạng chữ thường gộp dấu dùng cho từ vựng. Gỡ các từ đệm liên tiếp ở ranh giới câu. Câu gốc vẫn trong Chat Store. Phủ định chặn thực thi. Câu hỏi và câu hướng dẫn không tạo thao tác ghi. Qwen vẫn có thể trả lời câu hỏi khi có consent.
2. `AudioIntent` phân tích họ động từ, đối tượng, hướng và số. Đặt mức theo % và tăng/giảm theo **điểm phần trăm** dùng hai tool khác nhau. “Giảm 20%” hoặc giá trị ngoài 0–100 trả giải thích. Mute/unmute có đối số riêng. Hai câu trong lỗi cùng tạo `set_system_volume {percent:20}`.
3. `AdvancedIntents` tạo proposal có kiểu qua `ToolCatalog`. `TaskIntent` xử lý câu nhiều bước. Application Catalog phân giải tên và fingerprint trước khi chạy. Chuỗi mở Brave → vào YouTube → tìm từ khoá có thể gộp thành một URL search trong Brave thường. Tìm một video và thao tác trên video vẫn qua managed tab. Yêu cầu kênh chưa xác minh cần URL chính xác hoặc làm rõ.
4. `AiTurns` ưu tiên đường cục bộ. Qwen Chat tiếp tục xử lý hội thoại có consent. Khi thử chia một yêu cầu nhiều bước chưa rõ, Qwen Character đề xuất các đoạn văn bản JSON. Backend kiểm tra đúng thứ tự, ranh giới, toàn bộ nội dung, mỗi câu là hành động định danh được và đối số hợp schema. Sau đó mới qua kiểm tra quyền và lập task. Quota và model hiện có được giữ. Lời hứa hoặc xác nhận thao tác không có bằng chứng hiện trả `UNVERIFIED_ACTION_CLAIM`.
5. Chat, SSE và TTS tiếp tục lấy kết quả từ trạng thái đã lưu. Readback mức âm lượng phải khớp mức đích. Báo thành công một phần hoặc lỗi khi bước sau không có bằng chứng.

Xem khảo sát sáu upstream, các commit, giấy phép và quyết định áp dụng trong [báo cáo nghiên cứu](../research/command-intelligence-open-source.md). Thay đổi Java và fixture kiểm thử dùng các dependency sẵn có. Không đổi Tool Registry, Policy, Approval, Browser Policy, Cloud Consent, DPAPI, Allowed Roots, Flyway hay Angular/Tauri.

## Corpus tiếng Việt

`tests/command-intelligence/vi-v1.tsv` có 174 câu tự viết, gồm âm lượng, ứng dụng, hệ thống, browser, nhiều bước, tham chiếu ngữ cảnh, câu hỏi/phủ định và dạng STT. Một hàng gom các cách nói có cùng nhãn. `CommandCorpusTest` dùng chung dữ liệu trên baseline và bản mới. `-Dcommand.corpus.reportOnly=true` giữ baseline chạy được khi có sai lệch. Chạy bình thường thất bại nếu khác nhãn. Corpus đo đường phân tích cục bộ và các slot chính cùng thứ tự tool. Plan đang chờ duyệt, exact JSON của mọi tool, authorization và readback được kiểm riêng ở integration/Windows.

| Phép đo | Baseline | Bản mới | Trạng thái |
| --- | ---: | ---: | --- |
| Nhãn intent đúng | 104/174 (59,8%) | 174/174 | PASS |
| Nhãn đầy đủ gồm slot hoặc thứ tự tool đúng | 103/174 (59,2%) | 174/174 | PASS |
| Câu no-action sinh ứng viên thực thi | 5/174 (2,9%) | 0/174 | PASS |
| Bỏ sót câu có kỳ vọng tạo ứng viên thực thi | 57/174 (32,8% tổng corpus) | 0/174 | PASS |
| Thời gian route trung bình trong `clean verify` | 306,9 µs | 407,6 µs | PARTIAL |
| Gọi Cloud hoặc dispatch trong bài chấm corpus | 0 | 0 | PASS |

Thời gian JVM phụ thuộc warm-up và tải Windows. Lần chạy baseline cô lập theo bộ nhãn cuối đo 3.258,0 µs. Chưa có benchmark đủ nhiều lượt để kết luận tăng tốc. Tỷ lệ chính xác chỉ áp dụng cho tập này. Ứng viên thực thi chưa qua Policy. Tỷ lệ fallback và token trên corpus không đo bằng bài chấm cục bộ. Kết quả Qwen thật ở bảng dưới.

## Windows và hồi quy

| Hạng mục | Trạng thái | Kết quả |
| --- | --- | --- |
| Hai biến thể lỗi và bốn biến thể bổ sung | PASS | Cả sáu điều hướng `set_system_volume` với `percent=20`, Windows Agent đọc lại 20 và Core Audio probe độc lập cũng đọc 20. Cả sáu có readback hợp lệ. Timestamp PostgreSQL đo 292–775 ms đến dispatch và 313–802 ms đến kết quả Agent. Đo phía harness 1.286–2.607 ms, gồm polling, Approval nếu có và probe Windows. Khôi phục mức âm lượng và mute ban đầu. |
| Approval và Trusted Scope | PASS | Allow Once phải duyệt lại ở câu tiếp theo. Deny không dispatch. Scope 20–20 chỉ được dùng cho thao tác đúng mức. Mức 40 phải duyệt. Revoke đưa câu báo lỗi trở lại Approval. |
| Phủ định, sai phạm vi, mơ hồ | PASS | “Đừng chỉnh âm lượng” không tạo tool. 150% và “Giảm âm lượng 20%” trả `INVALID_ARGUMENTS`, không thay đổi Core Audio. |
| IntelliJ rồi kiểm tra RAM | PASS | Hai bước đều có verified result từ Windows Agent. |
| Brave URL search | PASS | “Mở YouTube ở Brave và tìm Trực Tiếp Game” tạo một `browser_open_in`, URL có dấu chính xác, có PID launch và không có managed tab. 2.036 ms tính cả Approval. |
| 08.1 Browser Resolver, 08.2 Cold Discovery và SSE | PASS | Cold Edge 3.994 ms. Full catalog 41.278 ms. Ba lượt Edge 1.094/1.625/1.684 ms. Có `task.status` qua SSE, idempotency và scope giữ sau restart, Revoke buộc duyệt lại. |
| Session 08 managed browser | PARTIAL | Lượt đầu `TAB_NOT_FOUND`. Khi chạy riêng, điều hướng và tìm video Java thành công. Phát video vẫn `PLAYBACK_TIMEOUT` ở cả baseline và candidate, có lỗi DNS/tunnel từ media host. Response `PARTIALLY_SUCCEEDED` chỉ xác nhận phần đã xảy ra. |
| Qwen structured, từ chối đề xuất | PASS | Không consent cho `TASK_INTENT_UNCLEAR` và không có Cloud request. Có consent gọi Qwen Character HTTP 200 trong 938 ms, 105 input/20 output token. Backend từ chối `TASK_PLAN_SCHEMA_INVALID`, không dispatch. |
| Qwen structured, kế hoạch được duyệt | PASS | HTTP 200, 1.031 ms, 109 input/23 output token. Ba bước đọc thông số là ba yêu cầu Approval riêng dù thiết bị thử có Trusted Scope đọc. Agent xác minh cả ba kết quả sau khi Owner cho phép. |
| Offline, cancel và khôi phục task | PASS | Session 08 ghi `AGENT_OFFLINE` khi Agent đã ngắt. Hủy giữ trạng thái CANCELLED. Từ chối sau khi khởi động lại Server giữ bước RAM đã xác minh và kết thúc bước browser là DENIED. |
| Session 06 Windows Auto Execution | PARTIAL | Các phép thử Windows ở trên bao phủ policy/auto execution. Script E2E UI cũ dừng ở locator điều hướng `Devices` sau đổi giao diện Agora. |
| Qwen Chat, TTS, Stop/Replay | PASS | Chat HTTP 200, 754 ms, 112 input/33 output token. Task hai bước phát một job FINISHED, 83 ký tự, 34 input/128 output token. Replay từ cache, Stop trả STOPPED, không tăng số lần tổng hợp. Chất lượng âm nghe thực tế chưa được chấm. |
| Maven clean verify | PASS | Baseline và candidate. Candidate Server 54 bài qua, Agent 16 bài gồm hai bài wake word opt-in bỏ qua. |
| Angular production build | PASS | Build trên bản sao Angular của workspace, gồm các thay đổi Agora đang có. |
| Desktop Tauri | NOT VERIFIED | Giữ API, cùng backend routing qua Chat API. Chưa rebuild cài đặt MSI/NSIS hoặc mở app Tauri với candidate. |
| `jarvis.cmd` | PASS | Bản sao dùng cổng và mutex Agent riêng. Chạy V10 cũ, chọn cập nhật, launcher xác minh backup và giữ nguyên SHA của DPAPI. Candidate lên Server/Web/Agent trong 33,0 giây. Gọi lại sẵn sàng, không hiện nhắc cập nhật. |
| Thời điểm dispatch trên toàn corpus | NOT VERIFIED | Đã đo sáu lượt Windows. Corpus còn lại chỉ đo đường nhận diện cục bộ. |

Log tái hiện `windows-ci.log`, `windows-intellij.log`, `windows-browser.log`, `windows-task-baseline.log`, `windows-task-retry.log`, `windows-cloud-plan.log`, `windows-cloud-positive-retry.log`, `volume-timing.log`, `windows-launcher-retry.log`, `windows-voice.log`, `windows-s06.log`, `angular.log`, `corpus-before.log`, `verified.log`. Bài Windows thêm tại `tests/e2e/command-intelligence.cjs`; đặt `JAVA_HOME`, `JARVIS_E2E_DB_PORT`/ `JARVIS_E2E_DB_PASSWORD` trỏ cơ sở dữ liệu riêng, rồi chạy `node tests/e2e/command-intelligence.cjs`. Bài thử âm lượng tạm đổi Core Audio và phục hồi trong finally. Bật `QWEN_ENABLED` cùng cấu hình bảo mật và thêm `--cloud` để thử consent và validator. Chế độ `--cloud-positive` kiểm thử một kế hoạch chỉ đọc được duyệt. Evidence bàn giao nằm trong `D:\jarvis\.local\session-10-0\evidence`.

## Artifact và rollback

| Artifact | SHA-256 |
| --- | --- |
| `jarvis-server-0.0.1.jar` | `136854DA17F819DB80C282309DFA59FFE44799B85053A27A959CD5F3F15D513E` |
| `jarvis-agent-0.0.1.jar` | `A15B0DC69D59CDF5C883CF441D4B26019C207A8AE509327044D04B9D6F1D7ED8` |

Manifest `session-10-0`, sequence 1000, `browser_modes_v10`, Flyway hiện tại và đích đều V10. Hai JAR được build cùng checkout và là cặp chạy E2E. Agent không đổi source. Baseline Server SHA `CC92FA8403C6C142BDFC9F2D70632F0A07E3CF3F64C0B653FAB8FC11C2F082DD`, Agent SHA `CB7FCB634FF56CB9B8114DA26271302E1CE0DCF8A79EC000A153D9B2AC537BD2`.

Chạy `.\jarvis.cmd` trong `D:\jarvis`, chọn **1** để launcher kiểm tra manifest, tạo bản sao và cập nhật. Chọn **2** để tiếp tục phiên đang dùng. Nếu phải quay về 09.2 sau khi cập nhật, dừng đúng Server/Agent của dự án, kiểm tra Flyway V10, xác minh SHA của cặp JAR gốc bản 09.2 hoặc bản sao do launcher tạo, khôi phục cả hai JAR và metadata active release tương ứng. Cất manifest 10.0 ra khỏi danh sách staged để tránh mời nâng cấp lại. `source-before` của gói staged lưu source đã sửa. Theo [quy trình Session 08.2](session-08-2-performance-startup.md) nếu có `update-pending.txt`. Không phục hồi database chỉ để quay về cặp JAR V10.

## File và handoff

- Server chat `CommandLanguage.java`, `AudioIntent.java`, `AdvancedIntents.java`, `TaskIntent.java`, `AiTurns.java`, `ChatText.java`.
- Kiểm thử `ChatIntegrationTest.java`, `CommandCorpusTest.java`, `tests/command-intelligence/vi-v1.tsv`, `tests/e2e/command-intelligence.cjs`.
- Báo cáo này và báo cáo nghiên cứu. Không thêm dependency, migration, template Angular, thay đổi giao diện hoặc file cấu hình bí mật.
- Handoff Gemini — `jarvis-desktop/src-tauri/tauri.conf.json` đặt `productName` là NEXA từ đợt đổi tên 09.1. Các phản hồi server cũng có NEXA. `jarvis-web/src/index.html` ở bản workspace vẫn đặt title JARVIS, còn lời gợi ý trong Chat có Nexa. Đây là chênh lệch branding giữa bề mặt; giữ phần Agora cho nhánh giao diện xử lý.
- Các tham chiếu “kênh đó” phụ thuộc bằng chứng sẵn có cùng conversation/device. Kết quả normal URL chỉ xác minh URL đã được gửi tới trình duyệt. Nội dung trang, kênh và playback cần bước xác minh riêng. Chưa có bài đo tiếng nói của người dùng cho bộ câu STT.
