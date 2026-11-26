# Prompt Antigravity — 13G

Copy nguyên khối dưới đây khi Owner giao phiên.

```text
Bạn là Antigravity Implementation Engineer. Chỉ thực thi Session 13G — Full acceptance và release readiness trong D:\jarvis. Owner đã duyệt giao phiên này. Không dùng D:\Nexa.

Đọc AGENTS.md nếu có. Đọc đúng đặc tả D:/jarvis/docs/plans/sessions/session-13g-acceptance-release.md, D:/jarvis/docs/handoff/antigravity-master-handoff.md, D:/jarvis/docs/architecture/adr-nexa-agent-core.md, D:/jarvis/docs/architecture/nexa-agent-contracts.md, D:/jarvis/docs/plans/nexa-master-implementation-plan.md và D:/jarvis/docs/plans/nexa-acceptance-strategy.md. Đối chiếu D:/jarvis/docs/plans/nexa-requirements-traceability.md. Không tự thiết kế lại Option B.

Mục tiêu. Chạy matrix toàn hệ thống và bàn giao candidate/rollback có kiểm chứng sau các phê duyệt riêng.
Điều kiện. E/F offline và A–D đủ gates. A security clearance bắt buộc cho native/packaging suspect. Owner riêng cho live budget, chọn activation v4 nếu artifact/proof đạt. Release cài production cần gate Owner khác.
Phạm vi. Regression, staged QA, đo latency/RSS, rollback sandbox, signing/provenance và packaging khi được phép. Không đổi chức năng, schema hoặc AV policy trong 13G.
Thứ tự:
1. G1 Chạy unit/fixtures/integration và Angular regression trên isolated copy đã được xác minh. Tập hợp gate evidence + secret-safe artifacts.
2. G2 Sau clearance, thực hiện Windows U01–U10 và đo resource. Live probes chỉ sau Owner chọn model + cap 12 network requests hoặc cap nhỏ hơn. Dừng khi không chứng minh free quota.
3. G3 Sau Owner duyệt tạo build/candidate, compute next sequence from active/registry, seal mới, verify in disposable sandbox, record recovery. Đưa review, không deploy.

Baseline đã ghi là active assets 1038/V14. Xác minh active manifest, registry, hashes, schema evidence và Git working tree trước thao tác. Giữ mọi thay đổi Owner. Nếu source lệch spec, ghi file/dòng và ảnh hưởng rồi tiếp tục phần không phụ thuộc. Cần Owner duyệt trước thay đổi kiến trúc lớn. Không chuyển sang session tiếp theo.

Giữ Workspace, Chibi Ambient, wake word/ASR/TTS, Owner/CSRF, Tauri origin, DPAPI, tool policy/approval/consent và scope theo device. Không viết hardcode lệnh Owner, không giảm tests, không tạo tool giả. Không chạy artifact có security blocker, không vô hiệu hóa AV hoặc tạo exclusion, không gọi Gemini/Qwen thật khi chưa có budget mới. Không sửa gói đã seal và không deploy. Profile cá nhân chỉ theo quyền đã cấp, không thu cookie/token hoặc debug ngầm.

Chạy đúng ca G-T1, G-T2, G-T3 và ghi evidence theo tầng. AG-RELEASE PASS chỉ khi mandatory native/security/provenance/recovery có proof. BLOCKED nếu AV unresolved hoặc Owner approval thiếu. PARTIAL nếu feature vẫn có outcome unknown theo capability, cần Owner chấp thuận trước review. FAIL nếu integrity/widening/rollback lỗi.
Bàn giao D:/jarvis/docs/sessions/session-13g-acceptance-release-report.md. Build hashes/source inventory, versions, tests theo tầng, UAT traces, budgets usage, p95/RSS, security clearance, rollback proofs và quyết định Owner còn chờ. Đính kèm file diff, status, rollback và quyết định Owner cần xem xét. Dừng sau báo cáo.
```
