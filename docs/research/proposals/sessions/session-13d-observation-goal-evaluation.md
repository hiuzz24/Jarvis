# Proposed 13D addendum — Projection theo turn và proof độc lập

**Chờ Owner duyệt.** Đọc [đặc tả canonical](../../../plans/sessions/session-13d-observation-goal-evaluation.md) và [contract addendum](../nexa-agent-contracts-revision.md). Giữ A–L và các tests/gates cũ.

- D4. Ưu tiên derive một projection từ checked observation + dispatch/receipt. UI text, card, summary và TTS đọc cùng SelectedResult; tool list riêng. Same turn/source ID trước dùng. Không thêm LLM judge. No fallback infer provenance bằng prose.
- File-level delta. AgentTasks.java, IntelligenceAnswer.java, ChatStore.java, chat-service.ts, search-presentation.ts, search-results.ts, workspace-state.ts chỉ đọc ở 13D nếu F owns changed subscription. Dùng đường dẫn đã xác minh trong canonical spec.
- D-T4. Hai turns trùng titles nhưng khác IDs, delayed old reply/card events, 5-row list và receipt, native play lacking proof. Assert no duplicate tabs/update and text/card same selected ID. Legacy no target yields nullable. Test level theo canonical spec. Ghi actual IDs/evidence, test fail ngăn cửa gate tương ứng.
- Dependency và rollback. Chờ A, trước C. V14 fields optional và fallback legacy thuần text. Rollback matched server/UI.
- Evidence. [Source pin và call flow](../../desktop-and-character-architecture-analysis.md)

Không tích hợp upstream runtime trong phiên này. Report thêm test ID, scope, no-dispatch invariant, trạng thái Owner approval và rollback.
