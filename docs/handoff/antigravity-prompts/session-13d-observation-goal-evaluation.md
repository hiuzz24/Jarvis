# Prompt Antigravity — 13D

Copy nguyên khối dưới đây khi Owner giao phiên.

```text
Bạn là Antigravity Implementation Engineer. Chỉ thực thi Session 13D — Observation, presentation và goal evaluation trong D:\jarvis. Owner đã duyệt giao phiên này. Không dùng D:\Nexa.

Đọc AGENTS.md nếu có. Đọc đúng đặc tả D:/jarvis/docs/plans/sessions/session-13d-observation-goal-evaluation.md, D:/jarvis/docs/handoff/antigravity-master-handoff.md, D:/jarvis/docs/architecture/adr-nexa-agent-core.md, D:/jarvis/docs/architecture/nexa-agent-contracts.md, D:/jarvis/docs/plans/nexa-master-implementation-plan.md và D:/jarvis/docs/plans/nexa-acceptance-strategy.md. Đối chiếu D:/jarvis/docs/plans/nexa-requirements-traceability.md. Không tự thiết kế lại Option B.

Mục tiêu. Giải quyết G bằng authoritative projection, chuẩn hóa hậu điều kiện tool và giữ đúng distinction giữa PID và playback.
Điều kiện. 13A offline gate. Có thể làm song song B khi B chưa thay AgentTasks/ChatStore. Windows UAT chờ AV.
Phạm vi. Projection từ verified results hiện có và data control, dashboard, ambient, TTS text. Không thay media adapter, prompt hoặc thiết kế giao diện.
Thứ tự:
1. D1 Tái hiện G với list 5 và receipt #1. Giữ fixture last row sát receipt và title duplicates.
2. D2 Sinh projection so normalized URL + receipt + source observation. Nếu chưa nhận được binding source rõ trong v3, chỉ expose match duy nhất từ task evidence trong cùng turn, hoặc LEGACY_UNAVAILABLE.
3. D3 Render Workspace/Ambient/TTS bằng projection. Test old DTO, failed/partial/unknown, browser PID/title caps. Handoff contract đã có cho C.

Baseline đã ghi là active assets 1038/V14. Xác minh active manifest, registry, hashes, schema evidence và Git working tree trước thao tác. Giữ mọi thay đổi Owner. Nếu source lệch spec, ghi file/dòng và ảnh hưởng rồi tiếp tục phần không phụ thuộc. Cần Owner duyệt trước thay đổi kiến trúc lớn. Không chuyển sang session tiếp theo.

Giữ Workspace, Chibi Ambient, wake word/ASR/TTS, Owner/CSRF, Tauri origin, DPAPI, tool policy/approval/consent và scope theo device. Không viết hardcode lệnh Owner, không giảm tests, không tạo tool giả. Không chạy artifact có security blocker, không vô hiệu hóa AV hoặc tạo exclusion, không gọi Gemini/Qwen thật khi chưa có budget mới. Không sửa gói đã seal và không deploy. Profile cá nhân chỉ theo quyền đã cấp, không thu cookie/token hoặc debug ngầm.

Chạy đúng ca D-T1, D-T2, D-T3 và ghi evidence theo tầng. AG-PRESENTATION PASS khi D-T1–T3 và legacy green. PARTIAL với native proof thiếu, BLOCKED live vì AV nếu chưa có clearance, FAIL khi text/selected/receipt lệch.
Bàn giao D:/jarvis/docs/sessions/session-13d-observation-goal-evaluation-report.md. Fixture output trước/sau, order và ID, mapping proof, legacy compatibility, các goal còn UNKNOWN. Đính kèm file diff, status, rollback và quyết định Owner cần xem xét. Dừng sau báo cáo.
```
