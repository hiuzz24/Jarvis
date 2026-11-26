# Session 10.1 · Unified Intelligence

**PARTIAL** — Đã xác minh năm tình huống báo lỗi bằng Windows Agent và YouTube thật, cùng quy trình cập nhật staged. Nguồn tìm kiếm hiện hỗ trợ thứ tự kết quả quan sát được. Sắp theo ngày và phát video trong managed browser còn giới hạn như bảng dưới.

## Audit

Active runtime lúc audit và bàn giao là `session-10-0`, Flyway V10, API health UP. Baseline Git `1f9206c2b325596c95cbdd1898fbd7b1613e42b8` có source Command Intelligence 3.0 đã sửa cục bộ. Có thay đổi Agora, Tauri, launcher và test UI song song. Dùng JDK 21, PostgreSQL riêng ở cổng 55440 và bản sao source để bảo toàn các chỉnh sửa. Baseline Maven clean verify qua, corpus 10.0 đạt 174/174 tại lần đo. Release cũ có Server SHA `136854DA17F819DB80C282309DFA59FFE44799B85053A27A959CD5F3F15D513E` và Agent SHA `A15B0DC69D59CDF5C883CF441D4B26019C207A8AE509327044D04B9D6F1D7ED8`.

| Lỗi | Điểm rơi và thay đổi |
| --- | --- |
| Tên kênh chuyển thành yêu cầu gửi URL | `TaskIntent` gặp tên kênh, tạo marker `channel_unresolved` và dừng trước Tool Registry. `YouTubeIntent` giờ tạo bước `youtube_entities`, dùng trang tìm kiếm public và trang kênh để đối chiếu ID. |
| “video đầu tiên” thành ứng dụng Windows | Nhánh multi-step coi cụm sau “mở” là Application Catalog. Nhánh YouTube giờ phân loại ordinal trước, chỉ lấy URL từ danh sách đã xác minh và giải quyết sau bước tìm kiếm. |
| Câu hỏi pin rơi vào Chat Qwen | Win32 API đã có, mẫu nhận diện bỏ sót “Pin máy đang là bao nhiêu”. `SystemIntent` chọn tool pin cục bộ, trả phần trăm và trạng thái sạc/AC thực tế. |
| RAM có kết quả nhưng Chat trả câu chung | `ChatText.outcome` thiếu formatter cho `get_system_metrics`. `IntelligenceAnswer` tính và hiển thị GiB cùng tỷ lệ từ payload đã xác minh. |
| Qwen hứa xem Task Manager | Thiếu intent/tool đọc process, bộ chặn lời hứa chưa có cụm “đang yêu cầu” kèm đích RAM/process. Đăng ký tool đọc process và mở rộng bộ chặn lời hứa thiếu dispatch. |

Nghiên cứu upstream, commit, giấy phép, và so sánh provider xem [báo cáo mã nguồn mở](../research/unified-intelligence-open-source.md). Không thêm dependency. JNA 5.18.1 và Playwright 1.60.0 đang có trong Agent.

## Luồng chung và hợp đồng kết quả

1. `CommandLanguage` giữ câu gốc dùng cho audit và chuẩn hóa cụm từ. `TaskIntent` và `AdvancedIntents` dùng `YouTubeIntent` và `SystemIntent` để trích loại thực thể, trường có kiểu và yêu cầu theo ngữ cảnh. Câu phủ định và hướng dẫn tiếp tục được lọc trước khi tạo thao tác.
2. `AgentTasks` lưu thứ tự, ID, dependency và quyền của từng bước. Ngữ cảnh YouTube và Windows được tra trong task/tool đã có thông qua cùng conversation và device, giới hạn 15 phút. Kết quả gần nhất bị lỗi hoặc thiếu dữ liệu không được dùng để chọn một video cũ. Câu “video đó/vừa tìm” chỉ tự chọn khi tham chiếu có duy nhất một ứng viên. Ưu tiên browser đã chọn trong lượt tìm. Trình duyệt đích đi qua BrowserResolver và fingerprint hiện hành.
3. `youtube_entities` dùng một trang tạm trong Playwright cô lập qua proxy hiện tại, chỉ đọc dữ liệu public phục vụ kết quả. Trùng tên trả danh sách kênh cần chọn. Kênh duy nhất được xác minh lại ID và handle nếu nguồn có. Video giữ thứ tự từ trang kết quả, bỏ trùng ID và chỉ giữ video có owner ID khớp channel. Chỉ khi có URL chính tắc đã xác minh mới tạo yêu cầu mở normal Brave/Edge. Playback vẫn qua managed browser và bằng chứng riêng.
4. `get_battery_information` giữ `available/reason/percent/charging/remainingSeconds`, bổ sung `sampledAt/acConnected`. Win32 255 biểu thị chưa biết. `NO_BATTERY` khác lỗi native và khác `UNKNOWN`.
5. `get_system_metrics` giữ `totalBytes/availableBytes/usedBytes/usedPercent/cpuPercent` và thêm `sampledAt`. RAM used = total - available, GiB = bytes / 2^30. CPU lấy mẫu thay đổi system times trong 250 ms. Câu hỏi “đủ RAM chạy IntelliJ không” trả số liệu để đối chiếu, không kết luận yêu cầu phần cứng khi thiếu tiêu chí.
6. `get_process_memory` đọc Toolhelp/Win32, trả `metric=WORKING_SET`, thời điểm lấy mẫu, số tiến trình không đọc được, và danh sách theo PID, tên executable và bytes. Hỗ trợ top 1/5/10, lọc tên và đọc lại theo ngữ cảnh. Tổng working set của các process trùng tên có thể đếm page dùng chung nhiều lần nên response hiển thị từng PID. API không cần Task Manager GUI hoặc quyền Administrator.
7. Shared validator chặn loại/số sai, PID trùng, video ID trùng, URL ngoài dạng chính tắc, owner khác channel và số RAM không khớp. Server kiểm tra thời điểm lấy mẫu, giới hạn số kết quả, tên process và channel khớp đối số. Chat/SSE/TTS lấy từ kết quả đã lưu. Kết quả chỉ đọc không đi vào lịch sử ngữ cảnh Qwen. Qwen giữ consent và quota hiện có, không được tự cấp quyền hay sửa số liệu. Kế hoạch đủ điều kiện vẫn đi qua registry, policy, approval và kết quả Agent.

Migration V11 chỉ thêm hai dòng tool vào registry. Các quyền thiết bị hiện có được giữ. Với pin, RAM hoặc tool mới đang tắt trên thiết bị, Owner cần bật quyền trong Tools trước khi JARVIS có thể tạo Approval. Process và retrieval mới qua Approval hiện hành. Quyền tìm kiếm không cấp quyền mở video. Tăng giới hạn Hello từ 27 lên 29 capability để hai tool mới đi qua handshake. Khi nâng cấp hoặc rollback hãy dùng một cặp Server/Agent cùng phiên.

## Kết quả kiểm thử

| Hạng mục | Trạng thái | Bằng chứng |
| --- | --- | --- |
| Lỗi 1 · Tên kênh và chủ đề | PASS | YouTube trả `UCc_gMV4N9vJtpy7GcMUHaVw`, handle `@tructiepgame-official` và năm video thuộc kênh. Khi không có tiêu chí chọn, Chat hiển thị lựa chọn, bước mở dừng `YOUTUBE_SELECTION_REQUIRED`, một Approval retrieval. 11.726 ms đầu-cuối. |
| Lỗi 2 · Video đầu tiên | PASS | Hai Approval, xác minh danh sách cùng channel rồi normal Brave nhận đúng URL mục đầu `9t99tdLvOms`, có PID launch. 7.443 ms đầu-cuối, dispatch bước mở sau 6.579 ms. |
| YouTube follow-up và cách ly | PASS | “Mở video thứ hai” lấy URL mục 2 `7Tb3pIQfW-o` trong Brave từ danh sách vừa lưu, 1.285 ms. Cùng câu ở conversation trống có 0 Approval và không tạo tool request. Không có trạng thái PLAYING từ normal launch. |
| Lỗi 3 · Pin | PASS | Win32 báo 100%, cắm nguồn, pin hiện không sạc. WMI phát hiện một pin và đọc cùng mức. Từ chối mặc định khi tool chưa cấp quyền. Khi đã có quyền, 488 ms tới dispatch, 44 ms Agent, 1.145 ms đầu-cuối. |
| Lỗi 4 · RAM | PASS | 12,3/15,8 GiB, 78,0%, khoảng 3,5 GiB khả dụng. Đối chiếu gần thời điểm với `Win32_OperatingSystem`. 485 ms tới dispatch, 296 ms Agent, 1.141 ms đầu-cuối. |
| Lỗi 5 · Top memory process | PASS | Working set 586.842.112 byte ở lần đọc, `Get-Process.WorkingSet64` đối chiếu 556.290.048 byte ở snapshot sau. 530 ms tới dispatch, 128 ms Agent, 937 ms đầu-cuối. Không tổng hợp working set thành RAM độc quyền của ứng dụng. |
| Mixed Windows, ngữ cảnh và quyền | PASS | CPU/RAM + pin chạy hai bước. Theo dõi process và top 5 hoạt động. Allow/Deny, Trusted Scope RAM và Revoke đều qua. Câu top 5 ở conversation mới không được kế thừa ngữ cảnh. Qwen provider observation giữ nguyên trong lượt Windows deterministic. |
| Corpus phát triển | PASS | 76/76 câu mới. Unit test đối chiếu slot của cả hai câu YouTube, seal ID/URL, ngày lấy mẫu, lựa chọn mơ hồ, pin unknown và số process bất hợp lệ. |
| Holdout | PARTIAL | 16/18 câu. Hai câu “Máy còn mấy phần trăm pin?” và “Xem lượng RAM đang sử dụng.” chưa được nhận diện. Giữ nguyên holdout sau lần đo, ngưỡng kiểm thử 85%, các câu phủ định yêu cầu 0 route hành động. |
| Session 10.0 corpus | PASS | 174/174 trên bộ nhãn hiện hành. Bảy nhãn channel/context được cập nhật theo khả năng mới. Cả corpus 10.0 baseline và bản này đều có 0 ứng viên thực thi ở lớp route no-action. |
| Maven clean verify | PASS | Baseline qua. Candidate 59 bài Server qua, 16 bài Agent với hai bài Wake Word opt-in bỏ qua. |
| Angular production build | PASS | Build bản sao tạo bundle trong 12,6 giây. Source Angular/Tauri/Agora nằm ngoài thay đổi. |
| Qwen Chat/TTS và Stop/Replay | PASS | Chat HTTP 200, 830 ms, 112 input/33 output token. Task hai bước sinh một TTS FINISHED, 231 ký tự, 108 input/248 output token. Replay dùng cache và Stop trả STOPPED. Chưa chấm âm thanh nghe thực tế. |
| Session 08 multi-step | PASS | Tám kịch bản harness chạy xong gồm IntelliJ/RAM, partial success, cancel, restart và offline. Playback hiện được phân loại riêng. |
| Session 08.1 và 08.2 browser/discovery | PASS | Cold normal Edge 3.561 ms, full catalog 24.296 ms, ba lượt warm 822–1.049 ms. Có SSE `task.status`, idempotency, Browser Resolver, persistent trust qua restart và thu hồi quyền. |
| Session 10.0 âm lượng | PASS | Sáu biến thể đọc lại 20% bằng Windows thật. Giữ Allow Once, scope hẹp, Deny và Revoke. Harness đợi Deny kết thúc trước lượt mới. Khôi phục Core Audio sau bài thử. |
| Session 06 UI | PARTIAL | Chạy lại script UI. Test chưa qua locator Devices của layout hiện tại. Kịch bản API có kiểm tra thực thi và quyền thực tế như trên; giữ file UI và các sửa song song. |
| Launcher và migration | PASS | Trong bản sao dùng cổng/mutex riêng, launcher mở V10, xác minh backup, nâng V11, Server–Agent–Web sẵn sàng sau 31,4 giây và vẫn giữ SHA credential DPAPI cũ. Gọi lại sẵn sàng trên V11. |
| Tauri executable | NOT VERIFIED | Cùng API và contract cũ tương thích khi Agent cũ gửi trường pin/RAM cũ. Chưa chạy installer hoặc executable Tauri với candidate. |
| Sắp video theo ngày / Playback | PARTIAL | Nguồn browser chưa cung cấp thứ tự ngày đủ chứng cứ nên trả `UNSUPPORTED_ORDER`. Normal launch không kiểm tra phát. Managed playback ở bài Session 08/08.1 tìm được video nhưng dừng `PLAYBACK_TIMEOUT`, báo partial success. Giữ cơ chế xác minh phát riêng. |

Log benchmark nhận diện trong Maven `vi-v2` khoảng 126,7 µs/câu, holdout 357,6 µs/câu. Bộ 174 câu khoảng 642,7 µs, baseline 344,8 µs trong hai lượt chạy. Chưa đo đủ để kết luận xu hướng hiệu năng. Lookup mới dùng ba trang public cho search → channel → channel search và tái sử dụng kết quả scoped trong lần chọn thứ hai. 0 lượt gọi YouTube Data API và 0 lượt Qwen fallback cho bộ Windows này. Evidence gốc trong `D:\jarvis\.local\session-10-1\evidence`. Chạy lại Windows E2E bằng `node tests/e2e/session-10-1.cjs` với JDK 21 và cấu hình `JARVIS_E2E_DB_PORT`/`JARVIS_E2E_DB_PASSWORD` trỏ PostgreSQL riêng. Chưa đo tỷ lệ cache trong vận hành và số process con do Brave khởi chạy.

## File thay đổi

- Agent `ManagedBrowser.java`, `YouTubeEntities.java`, `WindowsTools.java`, `WindowsMetrics.java`, `WindowsProcessMemory.java`.
- Shared protocol `AgentProtocol.java`, `BrowserDestination.java`, `ToolCatalog.java`, `IntelligenceEvidence.java`.
- Server `AdvancedIntents.java`, `SystemIntent.java`, `YouTubeIntent.java`, `YouTubeSelection.java`, `TaskIntent.java`, `AgentTasks.java`, `ChatText.java`, `IntelligenceAnswer.java`, `ToolResults.java`, migration `V11__unified_intelligence.sql`.
- Kiểm thử `ChatIntegrationTest.java`, `CommandCorpusTest.java`, `TaskIntentTest.java`, `UnifiedIntentTest.java`, hồi quy `command-intelligence.cjs`, ba tệp `vi-v*.tsv`, `tests/e2e/session-10-1.cjs`.
- Báo cáo này và báo cáo nghiên cứu. Mẫu channel fixture chỉ nằm ở test và evidence, production dùng tên/ID từ dữ liệu trả về.

## Bản staged và rollback

Staged duy nhất `D:\jarvis\.local\session-10-1\release.json`, sequence 1001, Flyway tối thiểu 10, đích 11. Evidence cùng thư mục và source trước phiên trong `source-before`. Gói có hai JAR dùng trong nghiệm thu.

| Artifact | SHA-256 |
| --- | --- |
| `jarvis-server-0.0.1.jar` | `A950001BE1D91DACB34134D5544ECBAC60B9C7FD88BA142B07756EAACFF4FBC2` |
| `jarvis-agent-0.0.1.jar` | `40BA9D78A4F5297CC463566CC43E48EF083A36D25953B269856B50BF645A8D72` |

Chạy `.\jarvis.cmd` trong `D:\jarvis` và chọn **1** khi sẵn sàng. Launcher sao lưu và xác minh JAR/DB trước khi áp dụng. Chọn **2** để tiếp tục runtime cũ. Nếu update dở, giữ `update-pending.txt` và đối chiếu backup, Flyway và SHA theo [quy trình khôi phục](session-08-2-performance-startup.md). Để quay về 10.0, dừng đúng Server/Agent, xác minh và khôi phục cặp JAR 10.0 cùng metadata active release tương ứng, tạm cất manifest 10.1. V11 là migration thêm metadata. Đã kiểm tra Server 10.0 trả health UP trên DB V11 trong bản sao. Nếu cần phục hồi DB về V10, kiểm tra dump trong PostgreSQL riêng và đối chiếu các bản ghi mới trước khi cân nhắc thay dữ liệu chính. Giữ pairing, Trusted Scope, credential và dữ liệu người dùng.

Giới hạn còn lại gồm phụ thuộc cấu trúc YouTube public, khi gặp CAPTCHA/timeout thì dừng, phạm vi process Windows cấp quyền đọc, kiểm thử holdout còn hai câu, và chưa chạy Tauri với candidate. Tiêu đề hiển thị trong kết quả tìm kiếm được cắt ở 68 ký tự để giới hạn payload. Thứ tự được cố định theo lượt tìm đã lưu, có thể khác ở lượt tìm mới.
