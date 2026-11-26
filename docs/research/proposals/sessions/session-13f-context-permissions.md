# Proposed 13F addendum — Evidence identity và consent generation

**Chờ Owner duyệt.** Đọc [đặc tả canonical](../../../plans/sessions/session-13f-context-permissions.md) và [contract addendum](../nexa-agent-contracts-revision.md). Giữ A–L và các tests/gates cũ.

- F4. Pin evidence theo current turn/ACL, exact sourceStep, consent revision và workspace generation. Filter before sending context và trước bind/dispatch. Scope đã thay đổi thì drop context hoặc refuse action. Memory của framework hay provider không có authority.
- File-level delta. SemanticRuns.java, VerifiedVideoLists.java, AiTurns.java, workspace-state.ts. Không thêm DB tables hoặc đổi trusted grant defaults. Dùng đường dẫn đã xác minh trong canonical spec.
- F-T4. Fixture revoke/regrant, reconnect, late UI update, fresh home sau failed and explicit follow-up. Assert exact allowed ref, v3 no widening và cross-window state. Không wipe lịch sử. Test level theo canonical spec. Ghi actual IDs/evidence, test fail ngăn cửa gate tương ứng.
- Dependency và rollback. Chờ C, song song E sau ownership. Rollback opt-in flags, giữ ACL invariants.
- Evidence. [Source pin và call flow](../../openclaw-architecture-analysis.md)

Không tích hợp upstream runtime trong phiên này. Report thêm test ID, scope, no-dispatch invariant, trạng thái Owner approval và rollback.
