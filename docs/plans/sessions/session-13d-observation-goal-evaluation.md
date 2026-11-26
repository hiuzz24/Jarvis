# Session 13D — Observation, presentation và goal evaluation

Đặc tả đã lập, chờ Owner giao phiên. Workspace `D:\jarvis`. Đọc [master plan](../nexa-master-implementation-plan.md), [ADR](../../architecture/adr-nexa-agent-core.md), [contract](../../architecture/nexa-agent-contracts.md) và [traceability](../nexa-requirements-traceability.md).

## A. Mục tiêu

Giải quyết G bằng authoritative projection, chuẩn hóa hậu điều kiện tool và giữ đúng distinction giữa PID và playback.

## B. Điều kiện đầu vào

13A offline gate. Có thể làm song song B khi B chưa thay AgentTasks/ChatStore. Windows UAT chờ AV.

## C. Phạm vi

Projection từ verified results hiện có và data control, dashboard, ambient, TTS text. Không thay media adapter, prompt hoặc thiết kế giao diện. Giữ protected components và quyền ở master plan.

## D. Kế hoạch theo file

Các file dưới đây đã được xác minh tồn tại. Tạo fixture bổ sung nếu cần trong suite tương ứng. Report mới đặt dưới `D:\jarvis\docs\sessions\session-13d-observation-goal-evaluation-report.md`. Không tạo class mới nếu trách nhiệm khớp class hiện có.

| File hiện có | Trách nhiệm hiện tại | Thay đổi và lý do |
|---|---|---|
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/AgentTasks.java` | resolveIntelligence / finish / describe / TaskView | Tách list, selection và outcome. Từ resolved args + verified_result tìm bằng đúng URL trong nguồn đã xác minh; không có proof thì nullable. Project goal state tách khỏi step count. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/IntelligenceAnswer.java` | youtube / browserNavigation | Dùng một Selection để dựng confirmed title và URL. Render danh sách/receipt thành phần riêng, giữ newline legacy. TTS lấy text không trộn candidate. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/ChatStore.java` | taskSummary / view | Giữ TOOL_RESULT payload legacy có text mạch lạc, dùng cùng goal projection trong task API, không thêm duplicate REPLY. |
| `D:/jarvis/jarvis-web/src/app/core/services/chat-service.ts` | TaskView / TaskStepView | Thêm goalOutcome và selectedResult nullable, lookup theo turn. |
| `D:/jarvis/jarvis-web/src/app/shared/search-results.ts` | pushRawVideos / playback badges | Render ordered evidence, badge match selected item theo URL/ID. Không sort/dedupe làm đổi ordinal, chỉ UI key stable. |
| `D:/jarvis/jarvis-web/src/app/core/models/search-presentation.ts` | searchPresentation | Ưu tiên structured cards. Legacy fallback chỉ bỏ list row đã xác minh là duplicate, không coi prose là selection. |
| `D:/jarvis/jarvis-web/src/app/shared/task-summary.ts` | step progress | Hiển thị tiến độ step và goal outcome khác field. Giữ giao diện hiện tại. |
| `D:/jarvis/jarvis-web/src/app/features/dashboard/dashboard.ts` | presented / taskForTurn | Render projection cùng turn. Dashboard template hiện dùng cả reply/toolResult, đảm bảo actionable result có một nguồn. |
| `D:/jarvis/jarvis-web/src/app/features/ambient/ambient.ts` | partial/speech summary | Dùng cùng goal/outcome và title, không fallback phrase tuyên bố đã phát. |

## E. Thứ tự triển khai

1. D1 Tái hiện G với list 5 và receipt #1. Giữ fixture last row sát receipt và title duplicates.
2. D2 Sinh projection so normalized URL + receipt + source observation. Nếu chưa nhận được binding source rõ trong v3, chỉ expose match duy nhất từ task evidence trong cùng turn, hoặc LEGACY_UNAVAILABLE.
3. D3 Render Workspace/Ambient/TTS bằng projection. Test old DTO, failed/partial/unknown, browser PID/title caps. Handoff contract đã có cho C.

## F. Data và API contracts

Theo phần 3 contracts. OPEN_RESULT native evidence SUBMITTED, PLAY_RESULT chỉ đạt nếu media progress gắn đúng tab/video. Năm list row vẫn nguyên order. Result metadata không gắn child step number tùy UI.

## G. Migration và tương thích

Additive DTO trên V14. Không backfill mục quen tên hay tạo migration. Legacy toolResult vẫn đọc được, có compatibility khi backend/UI khác version trong rollback.

## H. Kiểm thử

| ID | Input | Preconditions | Behavior và evidence | Negative case | Tầng |
|---|---|---|---|---|---|
| D-T1 | G với 5 items, item #5 title khác #1 | Verified mixed receipt fixture | Selected URL/title ở text/card/TTS đều #1, #5 chỉ ở list. | Thiếu receipt URL hoặc hai matching snapshots không suy selected | Backend + UI fixture |
| D-T2 | 2/2 native PID với requested PLAY | No media proof | Step verified, goal PARTIAL và PLAYBACK_NOT_VERIFIED, no playing badge | Synthetic unrelated media receipt không nâng status | Integration fixture |
| D-T3 | Pin, mở app, file write, legacy text | Receipt per capability | Từng hậu điều kiện đúng và rendering lỗi không đổi tool status | HTTP 200 hoặc PID không xác minh file state | Unit + API |

## I. Acceptance gates

AG-PRESENTATION PASS khi D-T1–T3 và legacy green. PARTIAL với native proof thiếu, BLOCKED live vì AV nếu chưa có clearance, FAIL khi text/selected/receipt lệch.

## J. Rollback

Revert projection/server UI cùng release, giữ additive fields optional. Không replay task hoặc sửa records cũ.

## K. Độ phức tạp

**Medium** theo số biên contract, loại evidence và độ rộng regression. Không ước lượng ngày công.

## L. Handoff report

Fixture output trước/sau, order và ID, mapping proof, legacy compatibility, các goal còn UNKNOWN. Ghi version, statuses, file diff, test IDs/evidence, quyết định chưa duyệt và rollback. Không giao phiên kế tiếp thay Owner.
