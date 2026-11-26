# Prompt Antigravity — 13E

Copy nguyên khối dưới đây khi Owner giao phiên.

```text
Bạn là Antigravity Implementation Engineer. Chỉ thực thi Session 13E — Browser capability, profile và playback trong D:\jarvis. Owner đã duyệt giao phiên này. Không dùng D:\Nexa.

Đọc AGENTS.md nếu có. Đọc đúng đặc tả D:/jarvis/docs/plans/sessions/session-13e-browser-capabilities.md, D:/jarvis/docs/handoff/antigravity-master-handoff.md, D:/jarvis/docs/architecture/adr-nexa-agent-core.md, D:/jarvis/docs/architecture/nexa-agent-contracts.md, D:/jarvis/docs/plans/nexa-master-implementation-plan.md và D:/jarvis/docs/plans/nexa-acceptance-strategy.md. Đối chiếu D:/jarvis/docs/plans/nexa-requirements-traceability.md. Không tự thiết kế lại Option B.

Mục tiêu. Xác nhận ranh giới native/managed, ổn định observation order và báo đúng khả năng playback.
Điều kiện. C/D complete. F có thể song song, E không đổi permission code. Native Windows và artifact thực BLOCKED đến security gate A. Extension/quyền mới cần Owner duyệt độc lập.
Phạm vi. Browser adapters và fixtures, feasibility, Owner profile verification sau clearance. Không copy cookies, không thêm remote debugging, không thực thi extension, không bắt native chuyển managed.
Thứ tự:
1. E1 Khoanh mode/proof và profile tests offline. Kiểm observation thứ tự, absence và inaccessible states.
2. E2 Sửa adapter filter chỉ nơi fixture chứng minh lỗi và contract đã chốt. Nếu cần type filter mới, ghi proposal riêng trước thay schema. Mở native chỉ verified URL, không nói media played.
3. E3 Đánh giá extension scoped gesture vs Windows media proof và managed API trong tài liệu. Sau A clearance, Owner test profile/native/managed riêng theo U01–U04/U07.

Baseline đã ghi là active assets 1038/V14. Xác minh active manifest, registry, hashes, schema evidence và Git working tree trước thao tác. Giữ mọi thay đổi Owner. Nếu source lệch spec, ghi file/dòng và ảnh hưởng rồi tiếp tục phần không phụ thuộc. Cần Owner duyệt trước thay đổi kiến trúc lớn. Không chuyển sang session tiếp theo.

Giữ Workspace, Chibi Ambient, wake word/ASR/TTS, Owner/CSRF, Tauri origin, DPAPI, tool policy/approval/consent và scope theo device. Không viết hardcode lệnh Owner, không giảm tests, không tạo tool giả. Không chạy artifact có security blocker, không vô hiệu hóa AV hoặc tạo exclusion, không gọi Gemini/Qwen thật khi chưa có budget mới. Không sửa gói đã seal và không deploy. Profile cá nhân chỉ theo quyền đã cấp, không thu cookie/token hoặc debug ngầm.

Chạy đúng ca E-T1, E-T2, E-T3 và ghi evidence theo tầng. AG-BROWSER offline PASS fixture. Native UAT BLOCKED nếu A chưa đạt, PARTIAL nếu thiếu playback capability, FAIL nếu switch profile/mode hoặc sai ID.
Bàn giao D:/jarvis/docs/sessions/session-13e-browser-capabilities-report.md. Mode/receipt table, fixtures order, Owner profile status, play proof và feasibility decision nếu cần. Đính kèm file diff, status, rollback và quyết định Owner cần xem xét. Dừng sau báo cáo.
```
