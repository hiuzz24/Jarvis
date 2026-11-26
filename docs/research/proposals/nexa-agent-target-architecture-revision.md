# Proposed target architecture addendum

[Kiến trúc gốc](../../architecture/nexa-agent-target-architecture.md) giữ nguyên component ownership. Thay đổi thiết kế là thêm proof/admission ở ranh giới sẵn có, không mở subsystem mới.

```mermaid
flowchart LR
  R["ToolRegistry + device capability snapshot"] --> M["Model: semantic proposal"]
  M --> P["SemanticPlans: verify and compile"]
  P --> A["ToolPolicy/Approval: authorize per dispatch"]
  A --> X["Agent run and receipt"]
  X --> V["ToolResults: checked observation"]
  V --> B["AgentTasks: bind source and evaluate goal"]
  B --> P2["Same-turn projection: text, cards, TTS"]
```

- Catalog snapshot loại tool disabled/unsupported chỉ khi fact chắc chắn; absence/staleness thể hiện `UNKNOWN` hoặc `REQUIRES_DISCOVERY`, không dự báo permission. Policy trong transaction là authority.
- Tách tool dispatch outcome khỏi goal. Native SUBMITTED không được chuyển thành navigation verified hoặc playback. Managed NOT_READY có thể observe lại một lần trong same authorization boundary trước trả trạng thái. Typed operation stays in Java. LLM không tự tạo browser control capacity hoặc judge.
- Projection keyed by turn, request và immutable checked evidence. Generation tokens chống stale updates. Upstream reference [O](../openclaw-architecture-analysis.md) · [BH](../browser-agent-architecture-analysis.md) · [L](../desktop-and-character-architecture-analysis.md).
