# Prompt Antigravity — 13C

Copy nguyên khối dưới đây khi Owner giao phiên.

```text
Bạn là Antigravity Implementation Engineer. Chỉ thực thi Session 13C — Dependency và execution lifecycle trong D:\jarvis. Owner đã duyệt giao phiên này. Không dùng D:\Nexa.

Đọc AGENTS.md nếu có. Đọc đúng đặc tả D:/jarvis/docs/plans/sessions/session-13c-execution-engine.md, D:/jarvis/docs/handoff/antigravity-master-handoff.md, D:/jarvis/docs/architecture/adr-nexa-agent-core.md, D:/jarvis/docs/architecture/nexa-agent-contracts.md, D:/jarvis/docs/plans/nexa-master-implementation-plan.md và D:/jarvis/docs/plans/nexa-acceptance-strategy.md. Đối chiếu D:/jarvis/docs/plans/nexa-requirements-traceability.md. Không tự thiết kế lại Option B.

Mục tiêu. Dùng typed result binding và DB lifecycle hiện có cho multi-step, giải quyết C và regressions approval/replay.
Điều kiện. B contract và D projection đã merge. Owner chỉ định 13C. Test DB cô lập V14, các điều kiện Windows thật chờ A.
Phạm vi. Serial runtime, durable dependency/binding, validation, cancel và idempotency. Không thêm orchestrator, retry tự động side effect, ToolProtocol wire mới hoặc scope mới.
Thứ tự:
1. C1 Dùng cùng existing serialized task rows và immutable deadline. Tạo ids ở server; verify referred source earlier đúng kind. Fail trước policy nếu dependency unresolved.
2. C2 Tại advance resolve args và persist binding + selection cùng request, kiểm scope. Không gọi external trong parser. Agent nhận đúng wire args. Verify receipt rồi mới eligible next.
3. C3 Test deny/revoke/cancel/reconnect, duplicate requests và stale callbacks, mark unknown khi receipt thiếu. Check V14 rollback with mixed pending v3.

Baseline đã ghi là active assets 1038/V14. Xác minh active manifest, registry, hashes, schema evidence và Git working tree trước thao tác. Giữ mọi thay đổi Owner. Nếu source lệch spec, ghi file/dòng và ảnh hưởng rồi tiếp tục phần không phụ thuộc. Cần Owner duyệt trước thay đổi kiến trúc lớn. Không chuyển sang session tiếp theo.

Giữ Workspace, Chibi Ambient, wake word/ASR/TTS, Owner/CSRF, Tauri origin, DPAPI, tool policy/approval/consent và scope theo device. Không viết hardcode lệnh Owner, không giảm tests, không tạo tool giả. Không chạy artifact có security blocker, không vô hiệu hóa AV hoặc tạo exclusion, không gọi Gemini/Qwen thật khi chưa có budget mới. Không sửa gói đã seal và không deploy. Profile cá nhân chỉ theo quyền đã cấp, không thu cookie/token hoặc debug ngầm.

Chạy đúng ca C-T1, C-T2, C-T3 và ghi evidence theo tầng. AG-EXECUTION PASS evidence/order + negative invariant. PARTIAL offline khi chưa native UAT. FAIL duplicate side effect hoặc bypass, BLOCKED Windows cho tới clearance.
Bàn giao D:/jarvis/docs/sessions/session-13c-execution-engine-report.md. Traces IDs/permission/request counts, negative cases, lifecycle state table, verified selection và v3 rollback. Đính kèm file diff, status, rollback và quyết định Owner cần xem xét. Dừng sau báo cáo.
```
