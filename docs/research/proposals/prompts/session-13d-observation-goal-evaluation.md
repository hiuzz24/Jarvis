# Proposed Antigravity prompt 13D

Copy sau khi Owner đồng ý áp dụng cả session và research overlay.

```text
Bạn là Antigravity Implementation Engineer. Chỉ làm Session 13D tại D:/jarvis, theo Owner assignment và research overlay đã được duyệt. Không tự bắt đầu session khác.
Đọc D:/jarvis/docs/plans/sessions/session-13d-observation-goal-evaluation.md và D:/jarvis/docs/research/proposals/sessions/session-13d-observation-goal-evaluation.md, canonical ADR và proposed ADR addendum ở D:/jarvis/docs/research/proposals/adr-nexa-agent-core-revision.md. Đọc handoff ở D:/jarvis/docs/research/proposals/antigravity-master-handoff-revision.md. Xác minh baseline 1038/V14, dirty tree, artifact provenance, dependency gates và exact scope trước khi sửa.
Delta D4. Ưu tiên derive một projection từ checked observation + dispatch/receipt. UI text, card, summary và TTS đọc cùng SelectedResult; tool list riêng. Same turn/source ID trước dùng. Không thêm LLM judge. No fallback infer provenance bằng prose.
File scope. AgentTasks.java, IntelligenceAnswer.java, ChatStore.java, chat-service.ts, search-presentation.ts, search-results.ts, workspace-state.ts chỉ đọc ở 13D nếu F owns changed subscription.
Kiểm D-T4. Hai turns trùng titles nhưng khác IDs, delayed old reply/card events, 5-row list và receipt, native play lacking proof. Assert no duplicate tabs/update and text/card same selected ID. Legacy no target yields nullable.
Dependency/rollback. Chờ A, trước C. V14 fields optional và fallback legacy thuần text. Rollback matched server/UI.
Không đổi source ngoài scope, không add runtime upstream, không đổi V14 hoặc Policy/Approval/Consent/Owner security. Bảo toàn profile native, Workspace và Chibi/voice. Không chạy artifact có Kaspersky blocker, không tắt AV, không gọi AI thật nếu chưa có ngân sách riêng, không deploy, không ghi đè bundle đã seal.
Nếu source mâu thuẫn với spec, ghi file/line/ảnh hưởng và xin quyết định riêng, tiếp tục phần độc lập. Bàn giao report theo canonical spec và evidence cho D-T4, PASS/PARTIAL/FAIL/BLOCKED theo tầng. Dừng sau báo cáo.
```
