# Audit kiến trúc và độ tin cậy NEXA

## Đối chiếu baseline ngày 25/11/2026

- **CONFIRMED đã cài 1038/V14**, registry mới nhất vẫn 1038, manifest SHA-256 `1040523967F2D3382331BA545A6EC29C03B868E3AB455E091B526E1D29A65662`. Server, Agent, Angular index và 106/106 bundle hashes khớp. Source patch 0 byte và inventory `[]` dài 2 byte khớp checksum, 71/71 Web source entries khớp checkout. Không coi source patch rỗng là chứng cứ Java source giống hệt production build.
- **CONFIRMED last observed V14** từ launcher ngày 19/11 và bản dump trước update `backup-20261119-082840-773/jarvis.dump` SHA-256 `F71CBAD08CD65F159097C2F1C18EE388D3CDC86772B748F28F1EE3AED32DF721`. Flyway rows V1–V14 thành công trong snapshot. Docker daemon ngày 25/11 có sẵn nhưng container đúng Compose project là Exited (255). Không nhận diện tiến trình Java chạy hai đường dẫn production JAR, không quan sát listener Server 8081. Installed release đã xác nhận. **NOT TESTED** live health/database sau snapshot. Không start container, launcher hoặc artifact.
- Các cây source đã nêu bên dưới vẫn khớp backup ngày 19/11. Git HEAD vẫn `1f9206c`, 90 modified, 17 deleted, 146 untracked entries trước khi thêm bộ tài liệu. Không reset, stash hay đổi config. Không tìm thấy AGENTS.md.
- Runtime hiện cấu hình qua `application.yml`, launcher scripts và Owner preferences. Tauri gateway loopback bảo toàn origin/credential boundaries. Pinned versions đọc từ repository gồm Spring Boot 3.5.16, Angular 21.2.26, Playwright 1.60.0, Sherpa-ONNX 2.0.1, Vosk 0.3.45. Không đọc giá trị keys hoặc private browser artifacts. V1–V8 phục vụ app metadata, pairing/session, tools, conversation, dynamic catalog và trust/voice, V9–V14 bổ sung task lifecycle, browser modes, typed intelligence, semantic run, Gemini và consent. Điểm mở rộng chọn cho kế hoạch là lớp DTO/JSON V14.
- Bản cập nhật kế hoạch tiếp tục phân loại theo bằng chứng. [ADR](../architecture/adr-nexa-agent-core.md) · [Kiến trúc mục tiêu](../architecture/nexa-agent-target-architecture.md) · [Master plan](../plans/nexa-master-implementation-plan.md)

Ngày kiểm tra 19/11/2026, máy Owner, `D:\jarvis`. Phạm vi đọc gồm source production của Server, Agent, Shared, Web, Desktop, launcher, migrations, tests và báo cáo 11A–12. Không tìm thấy AGENTS.md trong checkout. Audit không sửa source, không build, không chạy launcher và không gọi Gemini/Qwen. Fixture hiển thị chạy trong bộ nhớ bằng Node. Đối chiếu PostgreSQL dùng bản dump đã có vì Docker Engine không chạy.

**Kết luận.** NEXA là **LLM planner với bộ thực thi xác định**, có tool calling thông qua backend, ghép bước từ quan sát thật và một vòng review có giới hạn. NLU phổ thông vẫn do Gemini/Qwen. Phần YouTube đã tích lũy nhiều ngoại lệ tại prompt, parser, adapter và UI. Chúng làm giảm khả năng tổng quát hóa và tạo hành vi khác nhau theo nhánh dù cùng một câu truy vấn. Xem [danh mục](nexa-hardcode-inventory.md).

**Cách đọc bằng chứng.** CONFIRMED là xác nhận bằng source, artifact, log, snapshot hoặc fixture được ghi cụ thể. LIKELY là giải thích được bằng bằng chứng nhưng thiếu một mắt xích runtime. HYPOTHESIS là giả thuyết cần kiểm tra. INCONCLUSIVE là không đủ hồ sơ để kết luận. NOT TESTED là phép thử không thực hiện trong audit này. Tên file kèm dòng trỏ tới checkout hiện tại, trừ khi ghi rõ phiên bản lịch sử.

## Baseline thực tế

- Manifest active, log `launcher-20261119-082748-533.log:1–14` và ba file runtime xác nhận **1038/V14 đã cài**. Log chứng minh hệ thống từng ONLINE sau cập nhật. Không suy ra các tiến trình vẫn chạy lúc audit. Docker API pipe không tồn tại ở lần kiểm tra.
- SHA-256: Server `02BDAC165B0FAFFA916124CB0CDE49235B3FC21AEE7C1EE1194877CE9AA39FB0`, Agent `157D0D33C154597B64FD4BD35E2B1C77F1C91690DE606A914DB4C447CA5E9BD0`, Angular index `DF86EE9346890A95A2791279D0348073D19B45BC9CE1D67E5C90055FA`. 106/106 mục bundle và 71/71 mục Web source khớp. SHA chứng minh tính nhất quán byte.
- Registry giữ 1029 nền tảng 11A, 1030 Ambient, 1031 Chibi polish, 1032 semantic reliability, 1033 permission/profile, 1034 search scope, 1035 query fidelity, 1036 multi-step, 1037 dependency/schema hotfix, 1038 stabilization. Các mục này dùng V14. Registry trên đĩa và release active là hai dữ liệu riêng.
- Git `main`, HEAD `1f9206c`, chỉ có commit import. Trước audit có 90 mục modified, 17 deleted và 145 mục untracked theo porcelain. Không thể quy tác giả, ngày hoặc đầy đủ từng thay đổi cho từng release bằng Git. Bản sao `backup-20261119-082840-773` ghi active trước update là 1037. So với bản sao source ở thời điểm đó, không có chênh lệch byte trong các cây đã so: 128 file Server, 47 Agent, 66 Web và 2 Desktop Rust. Source vì thế đã đi trước runtime 1037 ở lúc backup. Bản 1038 có source inventory `[]` và patch rỗng, nên provenance source Java → JAR chưa được ràng buộc bằng manifest.
- So sánh ZIP class của 1037/1038 thấy 12 class Server và 1 class Agent khác. Các class Server gồm parser, context, router/transport và executor, Agent đổi `YouTubeEntities`. Bản 1038 khớp 166/166 class NEXA với Server `target/classes`, Agent khớp 65/98 mục namespace với Agent `target/classes` gồm class module shared đóng gói; chưa lập mapping đầy đủ cho 33 mục còn lại. Không có rebuild đối chứng. Chi tiết provenance tại [báo cáo bảo mật](nexa-security-follow-up.md).

## Call graph đang vận hành

```mermaid
flowchart TD
  W["Workspace, Ambient hoặc transcript final"] --> T["AiTurns.send → ChatStore"]
  T --> C["AiWorker → AiTurns.claim → SemanticRuns.context"]
  C --> P["Gemini submit_plan hoặc Qwen JSON"]
  P --> V["SemanticPlans → GoalPolicy → bindGoal"]
  V --> A["AgentTasks, chuỗi bước trong PostgreSQL"]
  A --> O["Giải tham chiếu từ kết quả đã xác minh"]
  O --> D["ToolPolicy → Approval → ToolDispatcher"]
  D --> X["Windows Agent qua WebSocket"]
  X --> R["ToolResults → trạng thái bước và receipt"]
  R --> A
  A --> U["IntelligenceAnswer → SSE / API → UI và TTS"]
  A -->|continueAfterTools sau thành công| C
```

- **Input và quyền gửi.** `AiTurns.java:52–93` kiểm Owner, strip khoảng trắng ngoài, ngăn credential đã biết, khóa idempotency theo hội thoại, một turn active mỗi hội thoại và bind consent revision. `VoiceTurnsController` dùng transcript final và replay key theo session; thao tác voice local có đường riêng qua `VoiceBridge`. `ChatStore.java:114–154` lưu USER, chọn turn queued và nhận tool terminal. `AiWorker.java:48–92` điều phối nền và interrupt.
- **Planner.** `AiTurns.java:96–198` truyền câu hiện tại, catalog, ngữ cảnh cũ và evidence đã giới hạn cho model. `SemanticPlans.java:34–61` dựng catalog từ danh sách registry enabled và schema Shared. Registry có DB description nhưng catalog ưu tiên tên tool làm purpose. Model Gemini gọi `submit_plan` để đề xuất plan, qua schema union phẳng. Qwen dùng chung prompt và validator nhưng lớp JSON/structured khác theo model. `GeminiTransport.java:34–43,103–116`; `QwenCloudProvider.java:86–105`; `GeminiPlanSchema.java:18–45`.
- **Biên compiler.** Parser hiện đã làm nhiệm vụ compiler. Nó chuẩn hóa envelope, kiểm keys/kiểu, nguồn kết quả, browser và goal, sinh URL/metadata, xử lý biến thể provider rồi xuất `TaskPlan`. `SemanticPlans.java:75–294,298–475`; `GoalPolicy.java:7–34`. Model vẫn phải phối hợp tám field goal, tool args, selector và reference, cùng tên enum trong nhiều trường hợp. Java sinh UUID thật, chọn executable/fingerprint, mode, timestamp, deadline và approval. Model không khai báo chúng.
- **Executor.** `AgentTasks.java:93–211` resolve identity và ghi serial positions cùng dependency bước liền trước. Parser có thể link tới quan sát sớm hơn theo position, nhưng scheduler vẫn nối tuần tự, không có DAG song song. `advance:225–305` giải typed reference, kiểm predecessor thành công, chuyển request qua policy. `ToolDispatcher.java:77–143` kiểm lại quyền lúc dispatch. Agent handler `WindowsTools.java:28–51` gồm audio Windows, pin/RAM/disk, process, files theo root và browser. Mỗi nhóm có evidence khác nhau. `AgentTasks.java:364–428` cũng có bindings theo ngữ cảnh channel, process/memory và managed tab. Nhiều đường chuyên biệt, chưa có hệ kiểu chung cho mọi tool.
- **Verification và completion.** `ToolResults.java:29–107` kiểm execution, connection, schema, URL và các hậu điều kiện theo tool. `AgentTasks.java:307–341,466–531` gán SUCCEEDED theo receipt của bước, tiến bước kế tiếp, dừng nếu thất bại, timeout/hủy hoặc chuyển REQUIRES_RECONCILIATION nếu chưa biết kết cục. `PLAYBACK_NOT_VERIFIED` là quy tắc hậu điều kiện riêng của media native. Ở API, task có PARTIALLY_SUCCEEDED nhưng turn dùng FAILED kèm code. Receipt chỉ xác minh một mệnh đề cụ thể.
- **Observation và review.** `SemanticRuns.java:17–53,60–149`: tối đa ba semantic rounds trên một turn. `AgentTasks.java:525–532` chỉ mở REVIEW sau kế hoạch thành công có `_continue`; trong review model nhận evidence hiện tại đã lọc và có thể đề xuất hành động tiếp trong scope. Review trả CHAT thì `finalizeReview` giữ kết quả xác minh và không ghi lời model thay thế. Tool thất bại đóng turn theo chứng cứ, không vào vòng sửa kế hoạch chung. Retry Gemini ở transport/router là retry model, khác replan task. Lập kế hoạch lại trên quan sát có thật nhưng không phổ biến cho mọi workflow.
- **Desktop/UI.** Tauri gateway loopback proxy API và assets, cửa sổ Dashboard/Ambient dùng Angular cùng backend nhưng mỗi cửa sổ có vòng tải riêng. `gateway.rs:207–230,610–635`; `device-feed.ts:48–125`; `workspace-state.ts:442–507`. Tauri không cấp DOM access vào Brave cá nhân. Trạng thái Windows Agent, mic, playback TTS và mục tiêu tool đến từ các receipt khác nhau. TTS đang nói không phải web video đang phát.

## Trách nhiệm thực tế của LLM

| Câu hỏi | Kết luận và bằng chứng |
|---|---|
| 1. Có đọc NLU? | Có, câu user nguyên văn sau strip được đưa vào `context.request`. Unknown phrasing do model suy diễn. `AiTurns:52,111–125`, `SemanticRuns:61–64`. |
| 2. Có chọn tool? | Có, trong catalog enabled. Có thể chọn tool chưa có quyền trên device, vì policy lúc dispatch mới quyết định. `SemanticPlans:34–61`, `ToolPolicy:27–57`. |
| 3. Descriptions đủ không? | Chưa. Purpose lấy short name, ít hậu điều kiện và sự khác biệt native/managed. Shared `ToolCatalog:24–25,227–240` công bố managed-shaped fields cho browser, kiểm receipt PID ở nhánh riêng. `order` shared có ba giá trị, planner co về relevance, adapter chỉ hỗ trợ relevance. |
| 4. Java có ghi đè? | Có trong normalization: `OPEN_RESULTS→OPEN_VIDEO` theo shape, bỏ lookup dư, sửa query từ input, loại placeholder và sinh cờ playback. Có guard bảo toàn intent nhưng chỉ cover nhánh gần sự cố. `SemanticPlans:96–178,372–475`. |
| 5. Đường bypass? | 0 đường text queue thực thi tùy ý khi provider không phải Gemini/Qwen. Có 3 nhóm entry point hợp lệ ngoài semantic inference: API tool trực tiếp do Owner, lifecycle/approval/cancel, voice/wake/control local. Mock là fixture/provider status, semantic claim chặn. `AiTurns:83–106`, `ToolsController`, `VoiceBridge`. |
| 6. Regex định intent? | Một cụm regex production nhận chữ trong câu (**SearchQuerySource**) thay đổi query khi model đã chọn intent. Có hai site và hai đường single/multi dùng chung. Không tìm thấy regex chọn tool tự do. Regex ChatText kiểm lời khẳng định, regex YouTube ad/Shorts là classification dữ liệu. `TaskIntent` production đã xóa, class trùng tên trong test legacy. |
| 7. Toàn bộ metadata? | Không. Model đặt goal/selector/args, Java chịu ID thật, thứ tự DB, permission, identity và receipt. `GeminiPlanSchema:28–45`, `AgentTasks:196–211`. |
| 8. Nhận tool result? | Có ở REVIEW, và evidence chọn lọc từ lượt trước, không có raw DOM. `SemanticRuns:107–149`, `VerifiedVideoLists:68–80`. |
| 9. Quyết định bước sau? | Có nếu `continueAfterTools` được chấp nhận, kết quả đạt và scope còn hợp lệ. Mở video ngay sau search thường là binding Java đã lập trước. |
| 10. Replanning? | Review tối đa ba rounds tổng, có giới hạn steps và chặn lặp. Không có error-driven recovery tổng quát. `SemanticRuns:52`, `AgentTasks:263–270,525–532`. |
| 11. Fail xử lý? | Thất bại/denial/timeout dừng chuỗi, bước READY bị SKIPPED, có partial hoặc uncertain. `AgentTasks:315–335,466–532`. |
| 12. Chi phí thêm tool? | Thường cần Shared schema, DB registry/migration, Agent adapter và policy/verification. Nếu muốn novel dependencies, còn phải sửa parser, binding, completion/UI. Thiếu registry khai báo bằng chứng khiến chi phí tăng khi tool phức tạp. |
| 13. Hợp đồng chung? | Prompt, v3 envelope và policy là chung. Gemini native submit_plan/union có shape khác Qwen JSON và fallback. Cùng validator giảm drift nhưng không triệt tiêu. |
| 14. Fallback scope? | Gemini fallback lấy model đã được snapshot/cấu hình, cùng context và consent, cùng Java gate. Không có quyền chéo provider. So với scope mục tiêu đầy đủ, `bindGoal` tối thiểu giữ browser, site, query và cờ media không tăng. Action/output và toàn bộ tập hành động chưa được khóa bằng cùng độ chi tiết. `GeminiModelRouter:41–77`, `SemanticRuns:18–27`. |

## Context, thứ tự và độ chính xác

**CONFIRMED** ở 1037, HOME đã lưu plan OPEN_VIDEO cùng query cũ, không phải chỉ lag giao diện. **LIKELY** lịch sử thất bại là tác nhân qua `recentRequests`, vì code và chuỗi turn phù hợp, raw model reasoning không có. 1038 lọc SUCCEEDED + consent revision, thêm OPEN_SITE và guard async theo conversation/turn. Guard giảm lỗi race nhưng latestTask đơn lẻ không thể đại diện toàn bộ lịch sử. Latest video list theo step FOUND có thể còn tồn tại từ task partial, điều hữu ích khi user thực sự muốn mở tiếp. Ngược lại, SUCCEEDED-only mất trạng thái để user sửa lỗi chính xác, ví dụ đổi browser sau profile fail. Context nên phân biệt fresh request, explicit follow-up, correction, retry và cancel. Retry nên tham chiếu turn cụ thể, giữ lý do và evidence có scope, chưa tái cấp quyền.

**CONFIRMED** single search dùng canonical URL từ một target, multi-step cần thêm goal, query/channel, binding, policy, evidence và hậu điều kiện. Ngay cả khi URL đúng, YouTube public observation có thể không có dữ liệu, hoặc native playback không thể chứng minh. Chi tiết từng turn và fixture hai tiêu đề ở [phân tích sự cố](nexa-incident-root-causes.md).

## Hướng đi

Giữ parser strict, policy, approval, idempotency, verified receipts và bộ thực thi hiện có. Tách trách nhiệm chuẩn hóa semantic và lớp trình bày, giữ một record thẩm quyền cho binding và goal. Bắt đầu Option B theo lát cắt tương thích, dùng Option A cho vấn đề có thể tái hiện trước. Chỉ mở Option C sau khi các gate về intent, scope, evidence và replay đã đạt. [Quyết định kiến trúc](nexa-architecture-decision.md) · [Lộ trình](nexa-stabilization-roadmap.md)
