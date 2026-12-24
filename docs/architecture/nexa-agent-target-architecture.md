# Kiến trúc mục tiêu NEXA Agent

> Cập nhật định hướng: luồng điều khiển desktop theo yêu cầu Owner được đặc tả tại [kiến trúc desktop theo sự kiện](nexa-event-driven-desktop-agent.md). Nội dung Semantic bên dưới được giữ để tra cứu thiết kế trước đây; không mô tả đường thực thi mục tiêu hiện tại.

Hiện trạng mô tả trong [audit AS-IS](../audit/nexa-architecture-audit.md). Đây là đặc tả triển khai Option B sau khi ADR được duyệt. Cấu trúc dưới đây là trách nhiệm logic trong ứng dụng Java hiện tại.

```mermaid
flowchart TD
  U["Câu gốc + Owner và consent"] --> K["AiTurns / SemanticRuns: phạm vi turn"]
  K --> I["Gemini hoặc Qwen: actions và source spans"]
  R["ToolRegistry + ToolCatalog"] --> I
  I --> C["SemanticPlans: canonicalize rồi compile"]
  C --> G["GoalPolicy: ràng buộc mục tiêu"]
  G --> E["AgentTasks: bước và binding"]
  E --> P["ToolPolicy / Approval / ToolDispatcher"]
  P --> A["Windows Agent: tool đã đăng ký"]
  A --> V["ToolResults: xác minh receipt"]
  V --> E
  V --> Q["Execution record và kết quả mục tiêu"]
  Q --> Z["Workspace / Ambient / TTS"]
```

## Biên trách nhiệm

| Lớp | Chủ sở hữu | Input và output |
|---|---|---|
| Request context | AiTurns, ChatStore, SemanticRuns, VerifiedVideoLists | Rewrite chỉ strip ngoài ở ingress hiện có. Lưu đúng chuỗi dùng làm input cho spans. Owner/device/provider/consent đối chiếu từ session server. Chọn history refs có quyền. |
| Planner | SemanticPrompt, GeminiPlanSchema, GeminiTransport, QwenCloudProvider | Capability descriptors vùng hẹp → SemanticIntent v4 hoặc v3 tương thích. Model báo CHAT, CLARIFICATION, NO_ACTION hoặc danh sách action có đối tượng. |
| Normalization | SemanticPlans, GoalPolicy | Canonicalize operation và validate strict. Sinh executable representation cấp Java và binding type, kiểm khả năng tool, mâu thuẫn, scope. Metadata thi hành không thuộc model. |
| Execution | AgentTasks, ToolRequests, ToolPolicy, ApprovalService, ToolDispatcher | Ghi plan/steps nguyên tử, serialize theo task/device locks hiện có, startup reconciliation. Resolve typed binding sau evidence, validate lại wire args và quyền ngay trước dispatch. |
| Agent | WindowsTools, ToolRunner, browser/app adapters | Thực thi scope đã cấp, report đúng proof hiện có. Hủy cooperative. Một request ID một effect, khi kết cục unknown không tự replay. |
| Result and goal | ToolResults, AgentTasks, IntelligenceAnswer | Evidence đã xác minh → authoritative projection → hậu điều kiện của operation. UI/TTS đọc cùng projection backend. |
| Desktop presentation | Angular Workspace/Ambient, Tauri gateway | Render theo conversation/turn ID, SSE refresh có generation token. Tauri vẫn dùng gateway hiện có. Giữ style, chibi, wake word, ASR/TTS. |

## State ownership và điều kiện dừng

```mermaid
stateDiagram-v2
  [*] --> PLANNED
  PLANNED --> AUTHORIZED: grant khop hoac approval
  PLANNED --> FAILED: deny, het han hoac prerequisite fail
  AUTHORIZED --> DISPATCHED: recheck policy va ghi request ID
  DISPATCHED --> RUNNING: Agent accepted
  RUNNING --> VERIFIED: receipt hop le
  RUNNING --> UNKNOWN: mat ket noi hoac receipt khong du
  RUNNING --> FAILED: tool bao loi
  PLANNED --> CANCELLED: Owner huy
  RUNNING --> CANCELLED: huy da duoc xac nhan
  VERIFIED --> PLANNED: buoc tiep theo
  VERIFIED --> GOAL_ACHIEVED: du evidence
  VERIFIED --> PARTIAL: thieu hau dieu kien
```

Diagram là trạng thái logic, không rename DB enums. Tool terminal và goal terminal là hai trường. Status UNKNOWN không auto retry. Timeouts lấy từ cấu hình hiện hữu và deadline task, không kéo dài theo review. Policy quyết định mỗi bước ngay cả khi plan được tạo từ một quyền hợp lệ. Tool kết nối lại không tự resubmit effect đã gửi. Đảm bảo no dispatch trong shadow, no fallback v3 sau khi đã tạo plan v4.

## Browser modes và proof

| Lựa chọn | Profile, khả năng và giới hạn | Quyết định |
|---|---|---|
| Native ProcessBuilder | Profile chọn bởi Owner hoặc browser. Gửi URL, có PID. Không có tab ID, DOM hoặc player proof. Chi phí thấp. | Dùng cho open site, search page và open verified URL. |
| Managed Playwright | Context riêng, quan sát public DOM, có tab ID và network evidence. Chỉ media của tab có scope. Tốn RAM hơn, selector có thể drift. | Dùng observation public hoặc tab managed đã được cho phép, hiển thị source mode. |
| Extension giới hạn | Có thể đọc tab cá nhân trong quyền cụ thể, bật bằng gesture. Cần signature, pairing, deployment, revoke và review riêng. | Chỉ feasibility trong 13E. |
| Windows media integration | Có thể đọc/điều khiển media session theo khả năng OS, không mặc nhiên gắn URL/tab/index người dùng. Có thể nhầm session. | Hoãn. Chỉ đánh giá bằng chứng và chi phí. |
| Browser automation được hỗ trợ | Hợp với test/managed profile tách riêng. Profile cá nhân cần API và permission explicitly supported. | Không attach debug vào profile cá nhân, không sao chép cookie/token. |

Dùng native path cho UX mở mặc định. Managed list khác thứ tự cá nhân, ghi rõ nếu video được chọn từ public. Nếu goal PLAY trên native có kết quả submitted nhưng không có media progress, trả PARTIAL với outcome playback unknown. Không tự chuyển managed playback để tạo success giả. Authority của Action và Evidence chi tiết ở [contract](nexa-agent-contracts.md).
