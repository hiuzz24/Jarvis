# Khoảng cách kiểm thử NEXA

## Cập nhật kiểm chứng ngày 25/11/2026

Không chạy lại Maven, Angular build, launcher, provider hay native artifact trong planning. Kiểm thử duy nhất là fixture read-only in-memory gọi `searchPresentation` với năm ID đã nêu, cùng receipt. Dấu cách làm lộ item 5, newline control loại item 5 đúng. Việc này không nâng trạng thái playback hay xác nhận result order gốc. Test reports 1038 còn giới hạn như phần bên dưới. Bộ gate triển khai và cap cloud đề xuất đã đưa vào [acceptance strategy](../plans/nexa-acceptance-strategy.md). Windows UAT **BLOCKED** bởi AV/provenance cho tới gate 13A và Owner review.

Audit đọc test source, artifact/log đã có và báo cáo, không chạy Maven, Angular build, API thật, hoặc browser launcher. Fixture presentation F chạy hàm source trong bộ nhớ và có positive/control như [hồ sơ sự cố](nexa-incident-root-causes.md).

## Phân loại bằng chứng hiện có

| Loại | Kiểm tra | Bằng chứng đạt và giới hạn |
|---|---|---|
| Unit/domain | `SemanticPlansTest`, `GoalPolicyTest`, `WebsiteSearchContractTest`, `YouTubeNaturalSearchTest`, `AiUsageTest`, `AttemptLimiterTest`, `SpeechTextTest` | Schema, query round-trip, scope, quota và thông báo. Lỗi shape fixture khá tốt, model adherence nằm ngoài phép thử. |
| Adapter/Agent | `AdvancedWindowsToolsTest`, `BrowserProfilesTest`, `ToolRunnerTest`, `CredentialStoreTest`, `BrowserResolverTest`, voice tests | Renderers, ad/Shorts, identity and command shape, dedup/cancel và bảo quản state. Hình dạng lệnh native không chứng minh profile thực tế hay autoplay. Nhiều voice test hardware opt-in. |
| Structured plan/provider | `GeminiProviderTest`, `AiProviderTest`, `GeminiQuotaIntegrationTest`, `RootCauseRegressionTest` | Gemini function/JSON/fallback, usage và one-off failures. Transport có mocks. Các reply được dựng có chủ đích, không đo phân bố lỗi thật. |
| Legacy NLU corpus | `CommandCorpusTest`, `TaskIntentTest`, `UnifiedIntentTest`, `CommandDiagnosisTest`, `AdvancedIntentsTest` | Có ngôn ngữ tự nhiên nhưng nhiều test gọi parser/helper đã chuyển vào test. Điểm corpus không đại diện LLM ở production. |
| PostgreSQL/WebSocket | `ChatIntegrationTest.java:43–1075`, `ToolExecutionIntegrationTest`, `Session01IntegrationTest`, `SpeechIntegrationTest`, `HealthApiIntegrationTest` | Schema DB thật, CSRF/pairing simulated device, queue, approval, revocation, duplicate, cancellation, reconnect và uncertainty. ChatIntegration mock provider, dùng socket test để gửi kết quả và PID. Không có browser thật cho bước đó. |
| Managed browser | `tests/e2e/fixtures/YouTubeReadProbe.java`, `channel-extraction-test.cjs`, `tests/fixtures/youtube-channel-upload-layout.json` | 1038 report có public/isolated 3 probes. Query ngắn ra CONTENT_NOT_READY, đầy đủ FOUND 5, query vô nghĩa NOT_FOUND. Chứng minh adapter có thể đọc public observation ở thời điểm đó. Không xác nhận profile Owner hay giao thứ tự card của F. |
| Live provider | `GeminiLiveTest`, `SemanticLiveTest`, `ChannelPlannerLiveTest`, `tests/e2e/qwen-real-tools.cjs` | Có test opt-in. Báo cáo 1038 ghi 7 Gemini planner calls, không có execution. Không dùng kết quả Gemini để suy tương đương Qwen. |
| Native UI / end-to-end | `tests/e2e/session-11a-native.cjs`, `session-11b-chibi-native.cjs`, `session-10-2-7-desktop.cjs`, `tools-permissions-refresh.cjs`, `windows-harness.cjs` | Có WebView/Edge, login, shell, voice UI, SSE hoặc scenario riêng. Phạm vi phụ thuộc từng script và timestamp. Render WebView thành công không chứng minh nội dung phát ở Brave. |
| Release / Owner | `tests/release/*`, `session-12-acceptance.md`, launcher và Owner evidence A–F | Launcher sandbox và tests verify SHA/approval/rollback giả lập. A hiển thị query đủ do Owner xác nhận. F là native submission được báo và playback unknown. Chưa có bằng chứng full Owner acceptance cho 1038. |

Báo cáo 1038 có Server **137 entries, 134 chạy qua, 3 skip**, Agent **19 entries, 16 chạy qua, 3 skip**. Cách ghi `137/137` và `19/19` trong acceptance dễ đọc thành mọi test đã chạy. Các số là dữ liệu báo cáo prior run, không phải kiểm thử mới trong audit. Angular exit 0 cho biết build được. Một bộ source report có 29 Surefire XML Server, không suy được runtime Owner từ số XML.

## Bảy live probes của 1038

| Probe theo báo cáo Session 12 | Mệnh đề được xác nhận trong báo cáo | Mệnh đề chưa được xác nhận |
|---|---|---|
| 1 và 6. YouTube home, nguyên văn lặp lại | OPEN_SITE, canonical home trong hai lần model | Không kiểm native navigation, context drift đa dạng hoặc race UI. Hai lần lặp không phải hai intent độc lập. |
| 2. Google home | OPEN_SITE / canonical Google | Không kiểm Google selection. |
| 3. Team query search-only | OPEN_RESULTS, đủ query, 1 step | Chưa chứng minh toàn bộ khía cạnh unicode trên Owner profile ở probe này. |
| 4. Team tìm và mở đầu tiên | Hai bước, OPEN_VIDEO, playback false | Không quan sát DOM, selector thực tế hoặc launch. |
| 5. Team tìm và phát đầu tiên | Hai bước, cờ playback true | Không xác minh play, tool permission hay history; planned action có thể vượt capability. |
| 7. Follow-up video 2 | `recent`, index 2, không lookup lặp | Không gắn snapshot runtime, TTL, scope hay quyền revoked. |

Tất cả dùng Gemini 3.5 Flash-Lite theo báo cáo. Không có log raw của từng call trong phần hồ sơ đã đọc, không có số lần thử thất bại/latency phân phối hay Qwen cùng corpus. Báo cáo chỉ chứng minh model đã từng đưa plan parse được cho các mẫu, với fixture/current prompt phù hợp. Incident F nằm sau parse. Incident B/C nằm ở semantic intent/context dù plan có thể hợp schema.

## Matrix cần có trước khi đổi kiến trúc

| Tầng | Kịch bản độc lập | Pass gate |
|---|---|---|
| Intent contract | Paraphrase chưa xuất hiện trong prompt, Việt không dấu, English xen Việt, cụm quote, đảo vế, tên riêng không biết, verb là một phần tiêu đề | Đúng operation, span, browser và channel scope. Metamorphic thêm đệm/đổi vị trí không đổi query, thay browser chỉ đổi identity. |
| Unsupported coverage | Google open first, playlist/live/Shorts, file root, process/memory, pin/volume | Declared capability đúng, phân biệt unsupported và clarification. Không phát sinh tool giả. |
| Provenance | DOM fixture ads, Short cạnh ordinary, trùng title/ID, thứ tự đổi có chủ đích, multilist; title chứa lệnh giả | So snapshot order, filtered order, index, selected ID, dispatch URL, receipt URL, cards và text/TTS. Không có link ngoài hoặc bước tăng scope. |
| Lifecycle | EMPTY, observation unavailable, approval denied/duplicate, revoke giữa hai bước, timeout, cancel, Agent disconnect/reconnect và server restart | Không dispatch step sau khi prerequisite fail, chuyển uncertain khi receipt thiếu, idempotency trên restart, state UI bám đúng turn. |
| Context | HOME sau failed và successful video, follow-up có explicit reference, sửa query/đổi browser, retry cụ thể, conversation switch khi GET chậm, Workspace/Ambient | Mỗi view gắn turn ID, không dùng title/candidate của lượt khác. Consent revision và TTL có test âm. |
| Goal completion | Native PID, page verified, actual media progress, blocked autoplay, native no evidence và TTS đang nói | Phân biệt request sent, page loaded, started playback, partial và unknown. Không dùng số bước xong làm goal success. |
| Real managed và native | Playwright fixture/local rồi public controlled, native Owner test opt-in và telemetry không chứa profile content | Chấm riêng managed observation, native submission, actual tab/profile và playback. Profile Owner tự đối chiếu. |
| Provider | Golden + adversarial fixture cho Gemini native/fallback và Qwen, holdout; Gemini/Qwen thật chỉ có ngân sách Owner | Tỷ lệ đúng field/intent theo provider, alpha trên câu giữ kín, số calls/tokens và p50/p95. Tách parse pass khỏi action và goal pass. |
| Release/supply-chain | Artifact/source mapping, quét provenance, rollback cùng V14 trong sandbox | Hash full assets, commit/source ID, signed attestations nếu áp dụng và rollback có dữ liệu. Không dùng restore dump cũ để làm mất turn mới. |

Khi chạy UAT thật ở vòng sau, lưu mã turn, version, source mode, capability, selector và ID công khai đã lọc. Chấm riêng **fixture / managed / native / live planner / Owner profile / playback**. Bằng chứng cần timestamp theo runtime, không suy từ đồng hồ test build.
