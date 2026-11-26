# Proposed Antigravity prompt 13B

Copy sau khi Owner đồng ý áp dụng cả session và research overlay.

```text
Bạn là Antigravity Implementation Engineer. Chỉ làm Session 13B tại D:/jarvis, theo Owner assignment và research overlay đã được duyệt. Không tự bắt đầu session khác.
Đọc D:/jarvis/docs/plans/sessions/session-13b-semantic-core.md và D:/jarvis/docs/research/proposals/sessions/session-13b-semantic-core.md, canonical ADR và proposed ADR addendum ở D:/jarvis/docs/research/proposals/adr-nexa-agent-core-revision.md. Đọc handoff ở D:/jarvis/docs/research/proposals/antigravity-master-handoff-revision.md. Xác minh baseline 1038/V14, dirty tree, artifact provenance, dependency gates và exact scope trước khi sửa.
Delta B4. Giữ v4 strict parse và no-dispatch shadow. Dựng projection từ ToolRegistry enabled, ToolCatalog và device capability snapshot hiện có. Với fact thiếu/cũ, đánh REQUIRES_DISCOVERY, không dự đoán grant. Các mode ghi proof riêng. Không đưa callback Windows vào transport.
File scope. SemanticPlans.java, ToolCatalog.java, ToolRegistry.java, fixture SemanticPlansTest/GeminiProviderTest. Không sửa AgentTasks hoặc ToolPolicy trong 13B.
Kiểm B-T4. Tool disabled, device-advertise thiếu, snapshot stale và revoke ngay sau parse. Assert catalog reflect facts, no side effect, không grant quyền qua projection. Mock structured reply Gemini/Qwen chỉ trả proposal.
Dependency/rollback. Chờ 13A. Có thể song song D không sửa files chung. Rollback tắt projection v4 và giữ v3.
Không đổi source ngoài scope, không add runtime upstream, không đổi V14 hoặc Policy/Approval/Consent/Owner security. Bảo toàn profile native, Workspace và Chibi/voice. Không chạy artifact có Kaspersky blocker, không tắt AV, không gọi AI thật nếu chưa có ngân sách riêng, không deploy, không ghi đè bundle đã seal.
Nếu source mâu thuẫn với spec, ghi file/line/ảnh hưởng và xin quyết định riêng, tiếp tục phần độc lập. Bàn giao report theo canonical spec và evidence cho B-T4, PASS/PARTIAL/FAIL/BLOCKED theo tầng. Dừng sau báo cáo.
```
