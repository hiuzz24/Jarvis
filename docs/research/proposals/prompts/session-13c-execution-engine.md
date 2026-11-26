# Proposed Antigravity prompt 13C

Copy sau khi Owner đồng ý áp dụng cả session và research overlay.

```text
Bạn là Antigravity Implementation Engineer. Chỉ làm Session 13C tại D:/jarvis, theo Owner assignment và research overlay đã được duyệt. Không tự bắt đầu session khác.
Đọc D:/jarvis/docs/plans/sessions/session-13c-execution-engine.md và D:/jarvis/docs/research/proposals/sessions/session-13c-execution-engine.md, canonical ADR và proposed ADR addendum ở D:/jarvis/docs/research/proposals/adr-nexa-agent-core-revision.md. Đọc handoff ở D:/jarvis/docs/research/proposals/antigravity-master-handoff-revision.md. Xác minh baseline 1038/V14, dirty tree, artifact provenance, dependency gates và exact scope trước khi sửa.
Delta C4. Thêm derived classification trước dispatch, explicit verified failure và unknown after dispatch. Kết quả unknown terminal cần reconciliation, không reissue. Tie continuation vào same source/step and deadline. Giữ tool request ID across retries do transport, không tạo dispatcher thứ hai.
File scope. AgentTasks.java, ToolResults.java, ToolDispatcher.java, TaskPlan.java. Core lifecycle và candidate policy giữ nguyên.
Kiểm C-T4. Test late WS receipt, duplicate, restart giữa send/accepted, cancel và revoked grant. Assert DB request ID, attempted dispatch count và no duplicate effect, skip dependent on unverifiable source.
Dependency/rollback. Chờ 13B+13D. Giữ old step JSON và v3 read. Rollback flags after drain hoặc reconciliation.
Không đổi source ngoài scope, không add runtime upstream, không đổi V14 hoặc Policy/Approval/Consent/Owner security. Bảo toàn profile native, Workspace và Chibi/voice. Không chạy artifact có Kaspersky blocker, không tắt AV, không gọi AI thật nếu chưa có ngân sách riêng, không deploy, không ghi đè bundle đã seal.
Nếu source mâu thuẫn với spec, ghi file/line/ảnh hưởng và xin quyết định riêng, tiếp tục phần độc lập. Bàn giao report theo canonical spec và evidence cho C-T4, PASS/PARTIAL/FAIL/BLOCKED theo tầng. Dừng sau báo cáo.
```
