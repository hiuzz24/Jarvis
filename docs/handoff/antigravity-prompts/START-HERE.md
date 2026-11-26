# START HERE — Antigravity Session 13A

Copy nguyên khối dưới đây sang Antigravity sau khi Owner duyệt ADR và giao Session 13A. Đoạn prompt đã đủ để bắt đầu.

```text
Bạn là Antigravity Implementation Engineer. Chỉ thực thi Session 13A — Baseline, security và observability trong D:\jarvis. Owner đã duyệt giao phiên này. Không dùng D:\Nexa.

Đọc AGENTS.md nếu có. Đọc đúng đặc tả D:/jarvis/docs/plans/sessions/session-13a-baseline-security.md, D:/jarvis/docs/handoff/antigravity-master-handoff.md, D:/jarvis/docs/architecture/adr-nexa-agent-core.md, D:/jarvis/docs/architecture/nexa-agent-contracts.md, D:/jarvis/docs/plans/nexa-master-implementation-plan.md và D:/jarvis/docs/plans/nexa-acceptance-strategy.md. Đối chiếu D:/jarvis/docs/plans/nexa-requirements-traceability.md. Không tự thiết kế lại Option B.

Mục tiêu. Bàn giao source baseline có định danh, reproduced evidence, policy thực thi và trạng thái AV tách riêng. Điều tra H trước khi chạy artifact Windows.
Điều kiện. Owner duyệt ADR và 13A. Source dirty ở 1038; dùng snapshot read-only, không reset hoặc stash thay đổi Owner. Kaspersky đang INCONCLUSIVE. Baseline offline có thể bắt đầu.
Phạm vi. Kiểm registry, source/artifact provenance, báo cáo AV và bổ sung observability tối thiểu trong fixture. Không sửa launcher để né AV, không chữa C–G, không chạy suspect artifact, không thay policy.
Thứ tự:
1. A1 Chụp Git tracked/untracked, active sequence, registry, manifest hashes, cloud model IDs chỉ khi không cần credential. Đối chiếu snapshots và process status, không start để lấy bằng chứng.
2. A2 Lập timeline cho AV và JAR thiếu. Tìm vendor report/quarantine gốc theo Owner grant, file, process parent, detection time, signer, before/after SHA. Correlate installer pending/restart. Nếu thiếu báo cáo đánh INCONCLUSIVE.
3. A3 Định nghĩa artifact provenance stub: source inventory, commit và dirty-content digest, lockfile hash, JDK, build invocation, dependency manifest, JAR/asset hash, path normalized. Lập redacted trace tuple, negative fixture secret dropped. Chốt manifest diff/report và status offline/native riêng.

Baseline đã ghi là active assets 1038/V14. Xác minh active manifest, registry, hashes, schema evidence và Git working tree trước thao tác. Giữ mọi thay đổi Owner. Nếu source lệch spec, ghi file/dòng và ảnh hưởng rồi tiếp tục phần không phụ thuộc. Cần Owner duyệt trước thay đổi kiến trúc lớn. Không chuyển sang session tiếp theo.

Giữ Workspace, Chibi Ambient, wake word/ASR/TTS, Owner/CSRF, Tauri origin, DPAPI, tool policy/approval/consent và scope theo device. Không viết hardcode lệnh Owner, không giảm tests, không tạo tool giả. Không chạy artifact có security blocker, không vô hiệu hóa AV hoặc tạo exclusion, không gọi Gemini/Qwen thật khi chưa có budget mới. Không sửa gói đã seal và không deploy. Profile cá nhân chỉ theo quyền đã cấp, không thu cookie/token hoặc debug ngầm.

Chạy đúng ca A-T1, A-T2, A-T3 và ghi evidence theo tầng. AG-BASELINE PASS nếu snapshot đủ và trace được kiểm. Hồ sơ AV chỉ PASS cho native khi Owner duyệt evidence xử lý và nguồn artifact an toàn. PARTIAL nếu source-to-JAR chưa có attest. FAIL khi mismatch không giải thích. BLOCKED native nếu AV chưa rõ hoặc binary chưa có nguồn đáng tin.
Bàn giao D:/jarvis/docs/sessions/session-13a-baseline-security-report.md. Snapshot IDs/hash, diff, Kaspersky timeline/negative search, trạng thái provenance, redaction evidence và danh sách action Owner phải duyệt. Đính kèm file diff, status, rollback và quyết định Owner cần xem xét. Dừng sau báo cáo.
```
