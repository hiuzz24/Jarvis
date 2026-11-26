# Session 13F — Context isolation và persistent permissions

Đặc tả đã lập, chờ Owner giao phiên. Workspace `D:\jarvis`. Đọc [master plan](../nexa-master-implementation-plan.md), [ADR](../../architecture/adr-nexa-agent-core.md), [contract](../../architecture/nexa-agent-contracts.md) và [traceability](../nexa-requirements-traceability.md).

## A. Mục tiêu

Sửa nguyên nhân D, điều tra E bằng dữ liệu grant/query context, giữ scope khi dùng evidence hoặc review.

## B. Điều kiện đầu vào

C đủ typed provenance, D projection. E chạy song song nếu chỉ chạm browser Agent/Schemas đã bàn giao. Owner duyệt scope, dùng synthetic accounts/devices.

## C. Phạm vi

SemanticRuns context, explicit follow-up/retry/cancel, permission diagnostics và UI stale-response. Không thay trust model hoặc cho ALWAYS_ALLOW global. Không đổi chibi/layout/security config mặc định. Giữ protected components và quyền ở master plan.

## D. Kế hoạch theo file

Các file dưới đây đã được xác minh tồn tại. Tạo fixture bổ sung nếu cần trong suite tương ứng. Report mới đặt dưới `D:\jarvis\docs\sessions\session-13f-context-permissions-report.md`. Không tạo class mới nếu trách nhiệm khớp class hiện có.

| File hiện có | Trách nhiệm hiện tại | Thay đổi và lý do |
|---|---|---|
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/SemanticRuns.java` | context / bindGoal | Loại accidental carryover. Ưu tiên current request, bind action/output/allowed operation set, CHECK review consent, strip raw failed user turns khỏi default. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/VerifiedVideoLists.java` | latest / find / lastOpened | Ràng buộc evidence id + owner/conversation/device/provider + current consent revision/TTL. Evidence từ partial chỉ khi user follow-up rõ, không auto extend grant. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/AiTurns.java` | claim / complete / cancel | Fresh vs follow-up intent, inject scoped evidence summaries, require evidenceRef field của v4. Tie stop/cancel tới turn có quyền. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/tools/ToolPolicy.java` | evaluate | Lộ structured reason scoped cho Owner như grant mismatch/site/browser/revoked, giữ outcome thực và revalidate. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/tools/ToolPermissions.java` | allowed / grant / setPolicy | Kiểm persistence theo tool/device scoped, không sửa khi complaint thiếu proof. Thêm test restart giả lập và exact-match behavior. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/tools/ApprovalService.java` | trust | Tiếp tục grant từ pending request hiện hành. Test duplicate request/expired/cross-owner. |
| `D:/jarvis/jarvis-web/src/app/core/services/workspace-state.ts` | messages/task subscriptions | Capture conversation+turn+generation trước GET. Ignore late responses và giữ share state của Dashboard/Ambient theo turn. Chỉ show task có cùng ID. |
| `D:/jarvis/jarvis-web/src/app/features/tools/approval-dialog.ts` | approve/trust affordance | Giải thích đúng phạm vi, không tự check quyền hoặc gắn nhãn CLOUD consent. |
| `D:/jarvis/jarvis-web/src/app/features/settings/cloud-consent-panel.ts` | provider consent | Giảm nhập nhằng chữ Luôn cho phép bằng text nói rõ phạm vi gửi cloud, giữ design. |

## E. Thứ tự triển khai

1. F1 Pin context envelope current input, minimal scoped evidence references và failure reason khi eligible correction. V3 guard và v4 contextMode. Không suy lại plan từ untrusted history.
2. F2 Scope validation và registry trust diagnostics. Kiểm định E trước khi đổi persistence; nếu grant hợp lệ vẫn hỏi, ghi lý do mismatch hoặc bug đã tái hiện.
3. F3 Workspace/Ambient generation guards và cross-window race fixtures. Pass consent revoke/regrant. Freeze rollout v4 đến G.

## F. Data và API contracts

ContextSnapshot {turnId, currentRequest, hints?, evidenceRefs[], consentRevision}. evidenceRef là server-issued opaque id xác nhận owner/device/provider/TTL. FRESH dùng context hiện tại, FOLLOW_UP/CORRECTION có nguồn cụ thể. Retry không reuse uncertain effect. Status attribution tách ui generations.

## G. Migration và tương thích

V14. Reuse provider consent columns. Legacy grant cấu hình còn hiệu lực theo ToolPolicy, không nâng scope. UI labels optional metadata không đổi route/core model.

## H. Kiểm thử

| ID | Input | Preconditions | Behavior và evidence | Negative case | Tầng |
|---|---|---|---|---|---|
| F-T1 | Home sau failed hoặc successful search, correction rõ query/Brave, follow-up bằng ref | Scoped turns, list fixture | Fresh không kế thừa goal, follow-up đúng evidence id | Wrong owner/device/provider/revision/expired refs reject | Fixture + PG |
| F-T2 | Chọn trust đúng site, restart/revoke, đổi browser/fingerprint/class | Approved tool grant | Same scope no repeat approval, mismatch/revocation yêu cầu lại hoặc bị chặn | Cloud ALWAYS không cấp quyền tool | PG/WS |
| F-T3 | Xen Workspace/Ambient, chọn hội thoại khi HTTP chậm | Delayed SSE/GET fixtures | Old payload không làm đổi task hiện tại, local cancel đúng turn | Duplicate poll không hiển thị lỗi cũ | UI |

## I. Acceptance gates

AG-CONTEXT PASS với cả fresh và explicit follow-up, revoke/regrant, UI race. E exact root cause vẫn INCONCLUSIVE nếu không có data. FAIL nếu lấy lại evidence outside scope.

## J. Rollback

Revert optional diagnostics/frontend label và tắt context mode mới theo flag, giữ constraint checks. Không truncate conversation hoặc revocation state.

## K. Độ phức tạp

**Large** theo số biên contract, loại evidence và độ rộng regression. Không ước lượng ngày công.

## L. Handoff report

Turn graph/redacted evidence, grant reason, race fixtures, permission persistence và những điểm cần Owner acceptance. Ghi version, statuses, file diff, test IDs/evidence, quyết định chưa duyệt và rollback. Không giao phiên kế tiếp thay Owner.
