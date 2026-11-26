# Quyết định kiến trúc đề xuất cho NEXA

**Đề xuất Option B theo từng lát cắt**, bắt đầu với việc ổn định hành vi và bằng chứng theo Option A. Giữ khả năng đánh giá tiếp Option C. Việc triển khai chờ Owner xem xét. Bằng chứng và trade-off từ [audit kiến trúc](nexa-architecture-audit.md), [inventory](nexa-hardcode-inventory.md) và [hồ sơ sự cố](nexa-incident-root-causes.md).

| Tiêu chí | A. Giữ và củng cố | B. Đơn giản hóa contract | C. Iterative agent có giới hạn |
|---|---|---|---|
| Ngôn ngữ và generalization | Sửa context/literal query, còn nhiều rule domain trong planner. | LLM diễn giải operation, tham chiếu/spans và constraints. Java sinh kỹ thuật và copy dữ liệu gốc. Tốt hơn khi thêm ngôn ngữ hoặc tool. | Có khả năng chọn bước động từ observation, rủi ro model lệch mục tiêu tăng. |
| Reliability | Cao cho các case đã biết, thêm hotfix dễ chạm branch khác. | Ít field trùng nghĩa, kiểm contract ở một nơi, dễ đối chiếu result. | Linh hoạt khi observation thay đổi. Nhiều đường state và failure, cần bounded success criteria. |
| Security | Giữ scope hiện có, vẫn có gaps review/context. | Giữ policy per step và bind goal constraints vào record; no raw credentials/DOM. | Cần chặn widening trên từng vòng, chống injection và replay trước khi cho phép. |
| Maintainability | Thay ít, tiếp tục drift giữa prompt/schema/parser/adapter. | Chi phí ban đầu vừa phải, sau đó tool facts khai báo cùng contract. Có thể dùng adapter v3 và receipts hiện tại. | Mức vận hành cao, cần eval, observation gating, timeout, budget, metrics và replay. |
| Complexity/migration | Thấp. Hợp cho presentation và origin evidence. | Vừa. Refactor trong SemanticPlans/AgentTasks, tránh orchestrator thứ hai. V3 đọc được trong thời gian chuyển tiếp. | Cao. Tận dụng bounded REVIEW hiện có, chỉ thử đọc trước, thêm lúc có failure actions được chứng minh an toàn. |
| API/latency | Mức hiện hành, một plan call + retry/review tùy lượt. | Tần suất tương tự, schema nhỏ hơn có thể giảm token và invalid repair. Cần đo mới. | Nhiều call theo số bước/quan sát, p95/quota biến động. Cần budget/throttling rõ. |
| Observability | Dựa log shape, khó nối text/receipt ngoài PostgreSQL. | Một authoritative execution record và các hậu điều kiện có kiểu. | Có thể trace decision per round, đồng thời cần retention/redaction cho evidence. |
| Thêm tool | Có thể phải chỉnh enum, union, parser, policy, verifier, summary. | Registry mô tả args/result/permissions/pre/post chung; policy và implement vẫn bắt buộc. | Tool có thể được chọn linh hoạt nếu typed evidence và verification đủ; thêm attack surface qua capability. |
| Gemini/Qwen | Contract chung nhưng union/transport rò vào logic. | Transport adapters cho cùng operation schema, chạy holdout hai provider. | Khác nhau về JSON/function calls, context và quota rõ hơn. |
| Java/Spring/Windows | Tái sử dụng toàn phần. | Tái sử dụng executor, DB task, WebSocket, adapters và policy. | Phần runtime dùng lại được, cần iterative state trên DB, không cần framework agent bên ngoài. |

Máy Owner 16 GB RAM/GTX 1650 4 GB phù hợp A/B vì planner cloud và Java hiện có. B không cần model local/GPU. Tốn tài nguyên đáng theo dõi là Java, WebView, PostgreSQL và Chromium managed. C làm tăng thời gian giữ browser/context và số calls hơn là GPU. Chưa đo CPU/RAM trong audit, đặt budget theo kết quả đo sau.

## Kiến trúc Option B

```mermaid
flowchart TD
  U["Câu gốc và loại lượt"] --> I["Gemini/Qwen: operation, source spans, constraints, selector"]
  I --> C["SemanticPlans: canonicalize và verify typed contract"]
  C --> P["Tool registry, scope và approval"]
  P --> E["AgentTasks + ToolDispatcher → Windows Adapter"]
  E --> V["Verified observation hoặc receipt"]
  V --> G["Execution record + kiểm hậu điều kiện"]
  G --> S["Một projection cho response, cards và TTS"]
  G -->|Next action được phép, có budget| P
  G -.->|Review có phê duyệt trong giai đoạn sau| I
```

- Model chọn hành vi như mở site, tìm nội dung, mở mục ordinal hoặc follow-up cùng span và constraints. Backend sinh execution metadata, kiểm scope và chuyển sang serial steps đã hỗ trợ. Tách semantic operation khỏi cơ chế adapter. Unknown operation báo giới hạn rõ ràng.
- Tái sử dụng `SemanticPlans` như compiler hiện tại, `GoalPolicy` như lớp xác nhận, `AgentTasks` như executor. Tách module nội bộ nếu trách nhiệm cần kiểm thử riêng. Chưa cần engine hay database orchestration song song.
- `ResolvedSelection` về mặt thiết kế lưu source step, observed list ID/source mode, index, item ID/title, bound URL và evidence. Cùng projection chạy cho UI/TTS. Các hậu điều kiện có kiểu theo capability như `SUBMITTED`, `NAVIGATION_VERIFIED`, `MEDIA_PROGRESS_VERIFIED`, `NO_MATCH`, `UNKNOWN`, `CANCELLED`.
- `GoalPolicy` giữ ranh giới Owner, permission và typed scope. Thêm action/output/target với review, snapshot consent revision cho evidence, revalidate device và approval như hiện tại.
- Giữ YouTube public adapter và native browser launcher. Chỉ đánh giá browser integration có profile awareness sau khi chọn được scope/gesture phù hợp. Không cần chạy browser điều khiển cá nhân để hoàn thành các thao tác gửi URL bình thường.

Một rewrite planner tăng rủi ro tái xuất lỗi ở policy, approvals, idempotency và deployment. B cải thiện hợp đồng trước, cho phép test song song contract mới và cũ còn trong cùng cơ chế. C chỉ phù hợp nếu số case cần quyết định động đủ lớn và tests chứng minh không tăng quyền ngoài scope. Xem [lộ trình theo gate](nexa-stabilization-roadmap.md).
