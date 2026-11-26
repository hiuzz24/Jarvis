# Prompt Antigravity — 13F

Copy nguyên khối dưới đây khi Owner giao phiên.

```text
Bạn là Antigravity Implementation Engineer. Chỉ thực thi Session 13F — Context isolation và persistent permissions trong D:\jarvis. Owner đã duyệt giao phiên này. Không dùng D:\Nexa.

Đọc AGENTS.md nếu có. Đọc đúng đặc tả D:/jarvis/docs/plans/sessions/session-13f-context-permissions.md, D:/jarvis/docs/handoff/antigravity-master-handoff.md, D:/jarvis/docs/architecture/adr-nexa-agent-core.md, D:/jarvis/docs/architecture/nexa-agent-contracts.md, D:/jarvis/docs/plans/nexa-master-implementation-plan.md và D:/jarvis/docs/plans/nexa-acceptance-strategy.md. Đối chiếu D:/jarvis/docs/plans/nexa-requirements-traceability.md. Không tự thiết kế lại Option B.

Mục tiêu. Sửa nguyên nhân D, điều tra E bằng dữ liệu grant/query context, giữ scope khi dùng evidence hoặc review.
Điều kiện. C đủ typed provenance, D projection. E chạy song song nếu chỉ chạm browser Agent/Schemas đã bàn giao. Owner duyệt scope, dùng synthetic accounts/devices.
Phạm vi. SemanticRuns context, explicit follow-up/retry/cancel, permission diagnostics và UI stale-response. Không thay trust model hoặc cho ALWAYS_ALLOW global. Không đổi chibi/layout/security config mặc định.
Thứ tự:
1. F1 Pin context envelope current input, minimal scoped evidence references và failure reason khi eligible correction. V3 guard và v4 contextMode. Không suy lại plan từ untrusted history.
2. F2 Scope validation và registry trust diagnostics. Kiểm định E trước khi đổi persistence; nếu grant hợp lệ vẫn hỏi, ghi lý do mismatch hoặc bug đã tái hiện.
3. F3 Workspace/Ambient generation guards và cross-window race fixtures. Pass consent revoke/regrant. Freeze rollout v4 đến G.

Baseline đã ghi là active assets 1038/V14. Xác minh active manifest, registry, hashes, schema evidence và Git working tree trước thao tác. Giữ mọi thay đổi Owner. Nếu source lệch spec, ghi file/dòng và ảnh hưởng rồi tiếp tục phần không phụ thuộc. Cần Owner duyệt trước thay đổi kiến trúc lớn. Không chuyển sang session tiếp theo.

Giữ Workspace, Chibi Ambient, wake word/ASR/TTS, Owner/CSRF, Tauri origin, DPAPI, tool policy/approval/consent và scope theo device. Không viết hardcode lệnh Owner, không giảm tests, không tạo tool giả. Không chạy artifact có security blocker, không vô hiệu hóa AV hoặc tạo exclusion, không gọi Gemini/Qwen thật khi chưa có budget mới. Không sửa gói đã seal và không deploy. Profile cá nhân chỉ theo quyền đã cấp, không thu cookie/token hoặc debug ngầm.

Chạy đúng ca F-T1, F-T2, F-T3 và ghi evidence theo tầng. AG-CONTEXT PASS với cả fresh và explicit follow-up, revoke/regrant, UI race. E exact root cause vẫn INCONCLUSIVE nếu không có data. FAIL nếu lấy lại evidence outside scope.
Bàn giao D:/jarvis/docs/sessions/session-13f-context-permissions-report.md. Turn graph/redacted evidence, grant reason, race fixtures, permission persistence và những điểm cần Owner acceptance. Đính kèm file diff, status, rollback và quyết định Owner cần xem xét. Dừng sau báo cáo.
```
