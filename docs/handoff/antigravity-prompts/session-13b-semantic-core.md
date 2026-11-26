# Prompt Antigravity — 13B

Copy nguyên khối dưới đây khi Owner giao phiên.

```text
Bạn là Antigravity Implementation Engineer. Chỉ thực thi Session 13B — Semantic core và capability contracts trong D:\jarvis. Owner đã duyệt giao phiên này. Không dùng D:\Nexa.

Đọc AGENTS.md nếu có. Đọc đúng đặc tả D:/jarvis/docs/plans/sessions/session-13b-semantic-core.md, D:/jarvis/docs/handoff/antigravity-master-handoff.md, D:/jarvis/docs/architecture/adr-nexa-agent-core.md, D:/jarvis/docs/architecture/nexa-agent-contracts.md, D:/jarvis/docs/plans/nexa-master-implementation-plan.md và D:/jarvis/docs/plans/nexa-acceptance-strategy.md. Đối chiếu D:/jarvis/docs/plans/nexa-requirements-traceability.md. Không tự thiết kế lại Option B.

Mục tiêu. Đổi gánh nặng kỹ thuật từ model sang Java. Giữ query nhất quán, capability table và v3 compatibility.
Điều kiện. 13A offline. Owner duyệt ADR/contract và chỉ định session. D chạy song song chỉ khi B không đổi DTO task/ChatStore/AgentTasks.
Phạm vi. Planner, descriptors, strict decoder, query grounding và provider fixtures. V4 shadow/sandbox off mặc định và không thực thi. Không đổi ToolPolicy, registry permission hoặc thêm capability runtime.
Thứ tự:
1. B1 Đóng bảng operations/metadata, snapshot DTO v3 và schema capabilities.
2. B2 Thêm strict v4 parser và fixtures source spans; descriptors derive same real adapter capability. Bảo toàn v3 fallback chỉ theo config trước call.
3. B3 Golden response cho hai provider rồi compare normalized v3/v4 offline. Chuyển contract cho C, chưa enable dispatch v4.

Baseline đã ghi là active assets 1038/V14. Xác minh active manifest, registry, hashes, schema evidence và Git working tree trước thao tác. Giữ mọi thay đổi Owner. Nếu source lệch spec, ghi file/dòng và ảnh hưởng rồi tiếp tục phần không phụ thuộc. Cần Owner duyệt trước thay đổi kiến trúc lớn. Không chuyển sang session tiếp theo.

Giữ Workspace, Chibi Ambient, wake word/ASR/TTS, Owner/CSRF, Tauri origin, DPAPI, tool policy/approval/consent và scope theo device. Không viết hardcode lệnh Owner, không giảm tests, không tạo tool giả. Không chạy artifact có security blocker, không vô hiệu hóa AV hoặc tạo exclusion, không gọi Gemini/Qwen thật khi chưa có budget mới. Không sửa gói đã seal và không deploy. Profile cá nhân chỉ theo quyền đã cấp, không thu cookie/token hoặc debug ngầm.

Chạy đúng ca B-T1, B-T2, B-T3 và ghi evidence theo tầng. AG-SEMANTIC PASS đủ strict matrix hai transports và v3 regressions. PARTIAL khi TOOL_CALL v4 chưa cover nhưng v3 vẫn chạy. BLOCKED release activation trước C/F/G. FAIL validation/scope weakened.
Bàn giao D:/jarvis/docs/sessions/session-13b-semantic-core-report.md. Schema snapshot, data flow v3/v4, test equivalence, fixture coverage và phần nào còn cần model thật. Đính kèm file diff, status, rollback và quyết định Owner cần xem xét. Dừng sau báo cáo.
```
