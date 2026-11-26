# Phase 0 — Hardcoded NLU audit

Audit performed against D:\jarvis before AI-first implementation, 2026-11-16. No AGENTS.md found. README and Sessions 10.1/10.1.1 plus current hotfix reviewed. Main runtime must remain unchanged.

| Component | Current purpose and actual call sites | Hardcoded NLU? | Replacement | Action |
|---|---|---|---|---|
| AiTurns.send | AdvancedIntents.local exempts matching text from Cloud consent | Yes | universal consent gate before Qwen | REFACTOR |
| AiTurns.claim | declinesAction; CommandDiagnosis; TaskIntent; applicationQuery/summary/clarification; localReply | Yes | universal SemanticPlanner request | REFACTOR |
| AiTurns.complete | reparses input/cloudPlan; accepts proposals by exact legacy match | Yes | strict structured proposal validation only | REFACTOR |
| AiTurns.reconcile | summary keyword determines second Cloud round | Yes | persisted semantic task state and verified results | REFACTOR |
| CommandLanguage | wake-prefix stripping, negation/questions, number words | Yes | model interpretation | MOVE to test fixtures |
| SystemIntent/SystemQuestion | pin/RAM/process phrase families and contextual system sequence | Yes | semantic tool proposal | MOVE to test fixtures |
| YouTubeIntent | browser/search/channel/video phrase patterns and selectors | Yes | structured semantics + verified reference resolver | MOVE to test fixtures |
| AdvancedIntents/AudioIntent | volume, app, website/file and summary phrases | Yes | semantic proposal | MOVE to test fixtures |
| TaskIntent | conjunction splitting, literal cloud segmentation and plan DTO | Mixed | TaskPlan DTO without language methods | REFACTOR; parser test-only |
| CommandDiagnosis | legacy parser traces | Yes | semantic stage correlation logs | MOVE to test fixtures |
| MockAiProvider | opensNotepad triggers action | Yes | no executable mock in production | REFACTOR |
| ChatText.opensNotepad/NOTEPAD_COMMANDS | legacy exact command set | Yes | test-only LegacyIntentText | REMOVE from production |
| ChatText credential/claim guards/context/output formatter | filter secrets and prevent unsupported action claims; formatting verified payload | No action selection | retain independent guards; remove CommandLanguage dependency | KEEP/REFACTOR |
| AgentTasks.start | resolves already-proposed app/browser; ToolCatalog input; persisted dependencies | No NLU except DTO dependency and obsolete channel_unresolved sentinel | TaskPlan and validated semantic refs | REFACTOR |
| YouTubeSelection | selector from plan to verified evidence URL | No raw language parsing | typed selector resolution incl provenance | KEEP/REFACTOR |
| ApplicationCatalog/BrowserResolver | compares model-proposed name against installed observed catalog and checks fingerprints | No raw sentence interpretation | unchanged verification of model slot | KEEP |
| ToolRegistry/ToolCatalog/ToolPolicy/ToolResults | schemas, capabilities, allowed roots/URLs, approval/trust/output verification | No | dynamic catalog to model; existing enforcement | KEEP |
| ChatController | forwards content/provider/model/device/consent to AiTurns | No | same universal semantic entry | KEEP |
| Angular Chat / Desktop gateway | sends conversation messages, selected model, consent | No executable NLP | preserve Agora; update model contract only as necessary | KEEP/REFACTOR |
| Voice | Agent wake detector/audio ASR; popup forwards transcript via shared chat API; TTS stop | Wake word is activation, not action inference | same semantic entry after transcript | KEEP; verify runtime path |
| Direct Tools buttons and approval endpoints | typed Owner-selected tool action, not a natural-language message | No | keep explicit controls | KEEP |

Before: User -> legacy parser -> localReply/AgentTasks/ToolRequests; Qwen only chat or verbatim segmentation fallback. After: User -> consent/provider gate -> Qwen semantic JSON -> strict validation -> TaskPlan -> existing policy/task dispatch -> verified evidence. Stop/cancel endpoints remain local safety controls. Legacy fixtures cannot be imported from main sources.
Audit sau thay đổi phát hiện thêm Quick Command Angular so chuỗi Mở Notepad rồi gọi tool trực tiếp. Nhánh này chuyển sang bản nháp Chat. Agent và result validation bỏ phần tách topic từ tên kênh ghép và alias Garrymod. Tên kênh và topic là hai slot của AI, identity kênh vẫn được xác minh từ dữ liệu nguồn.

Recheck main sources của Server, Agent, Shared và Angular không tìm thấy tham chiếu parser cũ hoặc phép so sánh text trong Quick Command. Parser cũ nằm dưới test. Proposal AI được kiểm bằng SemanticPlans trước AgentTasks. Các mốc runtime ở windows-events.log.
