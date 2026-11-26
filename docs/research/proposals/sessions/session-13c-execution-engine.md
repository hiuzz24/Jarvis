# Proposed 13C addendum — Effect-aware retry và durable correlation

**Chờ Owner duyệt.** Đọc [đặc tả canonical](../../../plans/sessions/session-13c-execution-engine.md) và [contract addendum](../nexa-agent-contracts-revision.md). Giữ A–L và các tests/gates cũ.

- C4. Thêm derived classification trước dispatch, explicit verified failure và unknown after dispatch. Kết quả unknown terminal cần reconciliation, không reissue. Tie continuation vào same source/step and deadline. Giữ tool request ID across retries do transport, không tạo dispatcher thứ hai.
- File-level delta. AgentTasks.java, ToolResults.java, ToolDispatcher.java, TaskPlan.java. Core lifecycle và candidate policy giữ nguyên. Dùng đường dẫn đã xác minh trong canonical spec.
- C-T4. Test late WS receipt, duplicate, restart giữa send/accepted, cancel và revoked grant. Assert DB request ID, attempted dispatch count và no duplicate effect, skip dependent on unverifiable source. Test level theo canonical spec. Ghi actual IDs/evidence, test fail ngăn cửa gate tương ứng.
- Dependency và rollback. Chờ 13B+13D. Giữ old step JSON và v3 read. Rollback flags after drain hoặc reconciliation.
- Evidence. [Source pin và call flow](../../openclaw-architecture-analysis.md)

Không tích hợp upstream runtime trong phiên này. Report thêm test ID, scope, no-dispatch invariant, trạng thái Owner approval và rollback.
