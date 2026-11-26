# Chiến lược nghiệm thu NEXA

Baseline là bản đã cài 1038/V14. Đây là test plan tương lai, audit/planning chưa chạy bộ kiểm thử này. Xem [testing gap](../audit/nexa-testing-gap-analysis.md), [contract](../architecture/nexa-agent-contracts.md) và [traceability](nexa-requirements-traceability.md).

| Gate | Proof bắt buộc | Điều không suy từ proof |
|---|---|---|
| AG-BASELINE | 13A hash 106 files, source diff, V14 evidence, append redacted timeline, phân biệt logged error với root cause | Checksum không giải quyết Kaspersky |
| AG-PRESENTATION | 13D test backend projection, UI Workspace/Ambient, text/TTS cùng ID, legacy và partial/unknown | Fixture không chứng minh browser đã phát |
| AG-SEMANTIC | 13B formal fixture Gemini/Qwen hợp lệ và invalid, v3/v4 differential, Unicode/exact spans, unsupported paths | Parse valid không chứng minh NLU production hoặc tool chạy |
| AG-EXECUTION | 13C PostgreSQL/WebSocket fixture corruption, approval/revoke race, replay/disconnect, provenance và order | Mock Agent không phải receipt Windows |
| AG-CONTEXT | 13F race và prior evidence data-scope, reject owner/device/provider/revision khác, trust đúng scope và restart | Không cấp permission toàn cục |
| AG-BROWSER | 13E fixtures adapter/modes, thứ tự, proof; sau clearance thêm native Owner profile và media proof đã hỗ trợ | Một launchPid không đồng nghĩa active tab, đúng account hoặc playback |
| AG-RELEASE | 13G đầy đủ artifacts, timed stage, security checks, sealed candidate manifest, backup/recovery và Owner review | Release readiness không phải Owner production approval |

PASS cần đủ mệnh đề và toàn bộ ca bắt buộc của đúng tầng. FAIL khi evidence mâu thuẫn hoặc regression. PARTIAL nếu luồng dừng có một phần đạt với phần còn lại thiếu bằng chứng. BLOCKED nếu prerequisite như AV, permission, ngân sách hoặc live environment còn thiếu. INCONCLUSIVE là hồ sơ sự cố chưa đủ. NOT TESTED là phép thử không chạy. Không dùng tổng test pass làm điều kiện duy nhất.

## Suites và tiêu chí

- Unit/tool adapter kiểm schema, foreign attachment, stale revision, encoding, strict slot, idempotency, negative near-miss, malformed title. Không giảm assertions hiện có.
- Provider fixtures mock transport Gemini native/function/JSON fallback và Qwen. Dataset có hợp lệ, thiếu field, grammar leak, duplicate keys, mâu thuẫn scope, fake capability/URL, invalid dependency, context replay. Hai provider phải cho normalized intent/destination tương đương trong case cùng ý.
- Holdout độc lập tối thiểu 24 câu trong kho fixture, theo lớp paraphrase, unknown nouns, không dấu, xen ngôn ngữ, đổi thứ tự vế và nhiều hành động. Biến đổi search-only ↔ search-and-play giữ cùng query. Đây là gate contract với response fixtures. Chấm NLU tổng quát cần phép thử model thật riêng.
- PostgreSQL/WebSocket theo test DB độc lập V14, không có credential production. Assert seq, immutable selection, approval request, exact dispatch count, receipt type, state cuối và UI. Fail một guard ngăn mọi side effect ngoài phạm vi là FAIL.
- Chỉ sau Owner cho phép live probes. Đề xuất tối đa **12 network requests tổng**, 6 Gemini và 6 Qwen, bao gồm retry/fallback. Dùng đúng model planner được bật trong cấu hình đã snapshot, mục tiêu Gemini 3.5 Flash-Lite và Qwen model Owner xác nhận có structured response. Synthetic input metadata đã lọc, không lịch sử thật hoặc tool execution. Trần **0 chi phí phát sinh**, chỉ chạy nếu quota miễn phí còn được kiểm chứng, nếu không BLOCKED. Đề xuất tối đa 20.000 input tokens và 8.000 output tokens tổng, giảm số lượt nếu estimate và provider telemetry không cho bảo đảm cap. Thống kê accepted/rejected, scope, plan drift, p50/p95, actual model và usage. Dừng ở lỗi auth/quota. Ngân sách này là đề xuất, mặc định 0 calls cho đến khi Owner duyệt.
- Perf 13G trên PC Owner sau security clearance. Sau warmup, ít nhất 10 vòng fixture cho cold/warm comparison, 5 phút idle theo cùng profile service. Đo server/agent/webview/managed browser RSS và CPU, p50/p95 theo stages. Gate đề xuất p95 offline không vượt baseline quá 20%, idle RSS tổng không tăng quá 15%, nếu vượt ghi nguyên nhân và xin quyết định. Bảo toàn UI, không yêu cầu GPU inference.

## Windows Owner acceptance sau clearance

| ID | Input hoặc điều kiện | Kết quả chấm |
|---|---|---|
| U01 | Mở ứng dụng Brave, rồi mở YouTube và Google | Native app/site đúng executable/browser scope, ghi mức URL submission và Owner thấy tab chính xác. |
| U02 | Query literal hoặc quoted, có dấu/xen Anh, trong Brave | URL decode giữ nguyên target, không video step. |
| U03 | Tìm và mở video thứ nhất. Sau đó mở video thứ hai dựa trên list | Managed observation, filtered order, snapshot ID + selected ordinal, dispatch URL và UI cùng ID. |
| U04 | Tìm và phát video, thử cả mode hiện có | Native reports PARTIAL theo evidence. Chỉ media-capability verify tiến độ và đúng video/tab mới PASS playback. |
| U05 | Sau failure, HOME hoặc mục tiêu mới. Sau đó correction rõ | Fresh HOME thuần, follow-up scoped. Lặp sang Workspace/Ambient và đổi tab trong lúc request chậm. |
| U06 | Persist grant đúng phạm vi, restart Agent, reopen, đổi fingerprint/URL class rồi revoke | Đúng scope không hỏi lại. Scope khác hỏi hoặc block. Consent provider khác kiểm riêng. |
| U07 | Owner tự đối chiếu profile đã cấu hình tại browser | Giữ login/session ở profile thực. Chỉ báo true/false, không thu cookies hay profile path. |
| U08 | So result consistency khi list có nhiều mục/titles giống nhau | Text, cards, TTS, selected ID và receipt nhất quán. Không suy từ screenshot về order DOM gốc. |
| U09 | Pin/RAM/volume và file root chỉ trong test scope | Readback/receipt đúng tool, không side effects không duyệt. |
| U10 | Cancel lúc chờ và lúc dispatch, Agent reconnect, ROLLBACK sandbox | Queue/approval idempotent, unknown không replay, backup/restore integrity và giữ V14. |

Không đánh dấu UAT khi chỉ thử managed/public. Tua mã turn → plan → step → approval → receipt để tái hiện. Kết thúc với status riêng cho fixture, managed, native, live provider, Owner profile, playback và release.
