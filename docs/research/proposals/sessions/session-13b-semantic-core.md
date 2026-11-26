# Proposed 13B addendum — Admission snapshot và transport isolation

**Chờ Owner duyệt.** Đọc [đặc tả canonical](../../../plans/sessions/session-13b-semantic-core.md) và [contract addendum](../nexa-agent-contracts-revision.md). Giữ A–L và các tests/gates cũ.

- B4. Giữ v4 strict parse và no-dispatch shadow. Dựng projection từ ToolRegistry enabled, ToolCatalog và device capability snapshot hiện có. Với fact thiếu/cũ, đánh REQUIRES_DISCOVERY, không dự đoán grant. Các mode ghi proof riêng. Không đưa callback Windows vào transport.
- File-level delta. SemanticPlans.java, ToolCatalog.java, ToolRegistry.java, fixture SemanticPlansTest/GeminiProviderTest. Không sửa AgentTasks hoặc ToolPolicy trong 13B. Dùng đường dẫn đã xác minh trong canonical spec.
- B-T4. Tool disabled, device-advertise thiếu, snapshot stale và revoke ngay sau parse. Assert catalog reflect facts, no side effect, không grant quyền qua projection. Mock structured reply Gemini/Qwen chỉ trả proposal. Test level theo canonical spec. Ghi actual IDs/evidence, test fail ngăn cửa gate tương ứng.
- Dependency và rollback. Chờ 13A. Có thể song song D không sửa files chung. Rollback tắt projection v4 và giữ v3.
- Evidence. [Source pin và call flow](../../openclaw-architecture-analysis.md)

Không tích hợp upstream runtime trong phiên này. Report thêm test ID, scope, no-dispatch invariant, trạng thái Owner approval và rollback.
