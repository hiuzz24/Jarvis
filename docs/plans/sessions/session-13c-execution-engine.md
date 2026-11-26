# Session 13C — Dependency và execution lifecycle

Đặc tả đã lập, chờ Owner giao phiên. Workspace `D:\jarvis`. Đọc [master plan](../nexa-master-implementation-plan.md), [ADR](../../architecture/adr-nexa-agent-core.md), [contract](../../architecture/nexa-agent-contracts.md) và [traceability](../nexa-requirements-traceability.md).

## A. Mục tiêu

Dùng typed result binding và DB lifecycle hiện có cho multi-step, giải quyết C và regressions approval/replay.

## B. Điều kiện đầu vào

B contract và D projection đã merge. Owner chỉ định 13C. Test DB cô lập V14, các điều kiện Windows thật chờ A.

## C. Phạm vi

Serial runtime, durable dependency/binding, validation, cancel và idempotency. Không thêm orchestrator, retry tự động side effect, ToolProtocol wire mới hoặc scope mới. Giữ protected components và quyền ở master plan.

## D. Kế hoạch theo file

Các file dưới đây đã được xác minh tồn tại. Tạo fixture bổ sung nếu cần trong suite tương ứng. Report mới đặt dưới `D:\jarvis\docs\sessions\session-13c-execution-engine-report.md`. Không tạo class mới nếu trách nhiệm khớp class hiện có.

| File hiện có | Trách nhiệm hiện tại | Thay đổi và lý do |
|---|---|---|
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/AgentTasks.java` | start / advance / reconcile / cancel / resolveIntelligence | Map typed source ordinal→step UUID, giữ nguồn đã bind, persist checked args/selection nguyên tử với request. Verify predecessor succeeded và evidence kind. Giữ deadlines và state transitions, không dispatch khi prereq fail. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/TaskPlan.java` | Step/binding | Đọc v3 pending và new typed representation. Legacy flags compatibility chỉ ở compiler/executor entry. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/SemanticRuns.java` | pendingPlan / defer / stage | Persist/read versioned pending plan, không tự re-enqueue effect đã dispatch sau restart. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/YouTubeSelection.java` | resolveItem | Trả item theo ordered receipt và exact source, thêm index provenance. Không reorder mảng. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/tools/ToolRequests.java` | propose / cancel | Duy trì request key từ server step ID, lock/replay và no enqueue khi denial. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/tools/ToolDispatcher.java` | dispatch / check | Giữ transport revalidation/device lock. Kiểm transaction sequence dựa trạng thái DB, nâng độ phủ thay permission semantics. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/tools/ToolResults.java` | accept / result validation | Verify connection/request, receipt fields and evidence applied. Readback sai không unlock dependent step. |
| `D:/jarvis/jarvis-agent/src/main/java/dev/jarvis/agent/tools/ToolRunner.java` | request-ID dedup / cancel | Giữ dedup and cooperative cancel. Test replay path, không kiến tạo persistent queue khác. |

## E. Thứ tự triển khai

1. C1 Dùng cùng existing serialized task rows và immutable deadline. Tạo ids ở server; verify referred source earlier đúng kind. Fail trước policy nếu dependency unresolved.
2. C2 Tại advance resolve args và persist binding + selection cùng request, kiểm scope. Không gọi external trong parser. Agent nhận đúng wire args. Verify receipt rồi mới eligible next.
3. C3 Test deny/revoke/cancel/reconnect, duplicate requests và stale callbacks, mark unknown khi receipt thiếu. Check V14 rollback with mixed pending v3.

## F. Data và API contracts

CompiledStep/Selection/StepObservation trong contracts mục 3. Under transaction + locks hiện hữu, only READY predecessor fully verified, atomic request keyed by step.id. Unknown dispatched side effect không retry. Serial per task, các task độc lập vẫn chịu queue/device/owner limits.

## G. Migration và tương thích

Giữ V14. Server metadata optional trong pending plan/step JSON. Bất kỳ rollout v4 phải drain pending plan trước downgrade; không restore DB cũ để xóa turn. Không activate trước F/G.

## H. Kiểm thử

| ID | Input | Preconditions | Behavior và evidence | Negative case | Tầng |
|---|---|---|---|---|---|
| C-T1 | C và lookup→open with INDEX plus non-YouTube bounded task | Fake provider, verified observations | Generated step links, exact selected URL, no tool call nếu ambiguous | Forward/cyclic/disagreeing relation và forged receipt reject | PG/WS |
| C-T2 | Deny, revoke giữa hai bước, cancel trước và sau dispatch | Device/approval fixtures | Không dispatch bước sau trái permission, unknown sau issued cancel nếu thiếu proof | Duplicate approval 409 và một dispatch | PG/WS |
| C-T3 | Disconnect/restart/late result/duplicate id | Old/new pending, known and unknown outcomes | Không replay effect, kết cục phân loại đúng, v3 reads retained | Stale connection không xác nhận receipt | Integration |

## I. Acceptance gates

AG-EXECUTION PASS evidence/order + negative invariant. PARTIAL offline khi chưa native UAT. FAIL duplicate side effect hoặc bypass, BLOCKED Windows cho tới clearance.

## J. Rollback

Tắt v4, drain hoặc mark reconciliation theo state trước khi đổi binary. Giữ task/receipt rows, dùng matched release cùng V14.

## K. Độ phức tạp

**Large** theo số biên contract, loại evidence và độ rộng regression. Không ước lượng ngày công.

## L. Handoff report

Traces IDs/permission/request counts, negative cases, lifecycle state table, verified selection và v3 rollback. Ghi version, statuses, file diff, test IDs/evidence, quyết định chưa duyệt và rollback. Không giao phiên kế tiếp thay Owner.
