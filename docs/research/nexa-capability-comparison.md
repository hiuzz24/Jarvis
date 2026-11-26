# Ma trận so sánh capability

Qualitative source evidence, không chấm điểm tổng. Dấu **?** là UNKNOWN trong slice, không khẳng định upstream thiếu capability. Không có đo hardware, quality hoặc chi phí live. Browser Use và Harness là stack liên quan. LobsterAI gọi OpenClaw. ID route tới source pin bài riêng.

| Tiêu chí | NEXA [N](../audit/nexa-architecture-audit.md) | OpenClaw [O](openclaw-architecture-analysis.md) | Spring AI [S](spring-ai-adoption-analysis.md) | Browser Use [BU](browser-agent-architecture-analysis.md) | Harness [BH](browser-agent-architecture-analysis.md) | UI-TARS [U](desktop-and-character-architecture-analysis.md) | LobsterAI [L](desktop-and-character-architecture-analysis.md) | AIRI [A](desktop-and-character-architecture-analysis.md) | Ari [V](desktop-and-character-architecture-analysis.md) |
|---|---|---|---|---|---|---|---|---|---|
| NLU | Gemini/Qwen | Model embedded | Model SDK | Model browser agent | Delegated caller | VLM | OpenClaw route | Persona model, loop ? | Hybrid templates/model |
| Discovery | SQL registry and shared schema | Bundle/plugin/skills policy | Callback resolver, MCP | Browser tools | Helpers/MCP | Operator tools | OpenClaw + extension | Desktop MCP/tools | Plugin + MCP list |
| Tool selection | Planner proposal | Streamed model call | Function response | Iterative model | External agent | VLM action | Runtime owns | Tools, planner ? | Hybrid |
| Semantic plan | Goal v3 + parser | Implicit loop | DTO conversion / SDK | Browser task | No planner in reviewed layer | Screenshot task | Cowork runtime | Character prompt, graph ? | Templates/step list |
| Hardcode | Prefix/query, unions, mode branches | Tool policies and rules, no NLU regex in slice | Schema/advisor rules, NLU delegated | Browser modes/domain instructions | Domain skill files | Action dialect/coords | Routing/projection | Motion/voice policies | Keyword/template paths |
| Agent loop | Serial + review opt-in | Dynamic core + outer recovery | 1.1 model loop, 2.x advisor | Pydantic AI bounded | Session daemon | GUIAgent loop | Runtime adapter | ? | ExecutionEngine plan |
| Multi-step | DB sequential | Choice per result batch | Repeat tool calls | Steps per run | API primitives | Cycles | OpenClaw | ? | Step groups |
| Result binding | Typed local/recent | ToolCallId context | Tool result history | Observations/checkpoint | Owner/target reference | Screenshot + action | Current-turn ID | Speech intent/turn | StepResult |
| Observation | Validated Agent receipts | Sanitized tool result | Callback messages | Text/screenshot | DOM and tab state | Screenshot | Tool/transcript | Speech/events | Device tools |
| Replanning | Continued after success | Model next tool | Manager loop | Bounded agent loop | Caller | VLM next action | Runtime | ? | Retry/recovery paths |
| Error recovery | Fail/partial/reconcile, provider retry | Retry budget and fallback | Transport/manager scope | Deadline/partial | Attach/readiness | Retry categories | Reconcile/run notifier | Speech cancellation | Retry/cancel |
| Goal completion | Per-tool receipts, media gap | Final source delivery, not arbitrary proof | Return direct/final tool response | Delivery + optional judge | No goal proof in layer | Loop status | UI status/projection | Persona turn, goal ? | Verification/step output |
| Long-term memory | Evidence TTL, no semantic LTM | Workspace memory search | Memory advisor/session | Checkpoint, LTM ? | Session only in slice | Context history | Cowork history | Persona memory store | Episode code present, usage ? |
| Context | Owner/device/provider and consent | Session key + compaction | Advisors | Compaction | Browser/session isolation | Screenshot history | Session adapter | Persona + intent | Planner goal/ctx |
| Browser automation | Native + Playwright | Other tools outside reviewed core | Extension capability only | CDP browser tools | CDP/IPC primitives | BrowserOperator | Browser host | ? | Browser workflows |
| Personal profile | Owner native | ? | ? | Profile paths; Windows Brave ? | Windows Brave discovery, attach ? | Brave ? | Brave ? | ? | Brave ? |
| Playback proof | Managed progress; native PID | ? | ? | Per-site formal proof ? | Helpers, verifier ? | Screenshot insufficient | Brave playback ? | Audio events, YouTube ? | TTS, YouTube ? |
| Computer vision | Not in core | Model/extension ? | Some model input support | Screenshots | Capture | VLM coords | ? | Character render | OCR tree, runtime ? |
| Desktop | Windows Agent typed | Node host/runtime | Java callbacks | Browser only in slice | Browser only | Desktop operators | Electron desktop | Electron stage | Python Qt |
| Voice | Sherpa/Vosk/TTS | ? | Provider SDK | ? | ? | ? | ? | Speech pipeline | Wake/STT/TTS |
| Animation | Chibi | ? | ? | ? | ? | ? | ? | Live2D/VRM | QWidget avatar |
| Permissions | Async scoped Policy/Approval | Intersected tool policies | Confirm flow main, app owns durability | Domains/config, async grant ? | Owner+IPC | Stop control, scope ? | Approval bridge (different policy) | Plugin/MCP config | Plugin confirmation |
| Security | Owner/CSRF/DPAPI | Policy/approval/sandbox | SDK within app | Dynamic-code concern | Profile/IPC gate | Screenshot data risk | Runtime trust dependencies | Persona local data boundary | Plugin worker, strength ? |
| Observability | Correlated stages incomplete | Events, attempts and settlement | Micrometer observations | Record/usage/judge | Recorder/redaction | Loop events/status | Reconcile/history | Speech lifecycle | StepResult/cancel |
| Tests read | Fixture/DB/WS/prior UAT | Policy, async tool lifecycle | ToolCallingAdvisor tests | Agent/compaction | Reattach, idle, Brave Origin | Operator | Reconciliation | Speech | Execution/MCP |
| Extensibility | DB+schema+handler | Plugins/skills | Java callbacks/MCP | Tool and browser stack | Helpers/domain docs | Operator contract | Runtime extensions | Providers/renderers | Plugin manager |
| Hardware | Java/DB/WebView/managed, no extra GPU | Node runtime + provider | JVM, BOM changes | Python ≥3.11 + browser | Python ≥3.11 + browser | Electron + VLM compute local/remote | Electron/OpenClaw | renderer/audio/model varies | Python Qt, optional inference |
| API consumption | Existing bounded planner | Model calls per turn/batch/retry | Depends adopted loop | Per step + retries/judge optional | Caller decides | Per screenshot/VLM cycle | Runtime settings | Model/voice config | Provider/backend config |
| License | No dependency added | MIT | Apache-2.0 | MIT | MIT | Apache-2.0 | MIT | MIT | MIT |

Không suy phiên bản/tag compatibility từ bảng. [Pin và license](open-source-agent-landscape.md) · [Adoption](nexa-adoption-recommendations.md)
