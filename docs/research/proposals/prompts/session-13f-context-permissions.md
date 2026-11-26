# Proposed Antigravity prompt 13F

Copy sau khi Owner đồng ý áp dụng cả session và research overlay.

```text
Bạn là Antigravity Implementation Engineer. Chỉ làm Session 13F tại D:/jarvis, theo Owner assignment và research overlay đã được duyệt. Không tự bắt đầu session khác.
Đọc D:/jarvis/docs/plans/sessions/session-13f-context-permissions.md và D:/jarvis/docs/research/proposals/sessions/session-13f-context-permissions.md, canonical ADR và proposed ADR addendum ở D:/jarvis/docs/research/proposals/adr-nexa-agent-core-revision.md. Đọc handoff ở D:/jarvis/docs/research/proposals/antigravity-master-handoff-revision.md. Xác minh baseline 1038/V14, dirty tree, artifact provenance, dependency gates và exact scope trước khi sửa.
Delta F4. Pin evidence theo current turn/ACL, exact sourceStep, consent revision và workspace generation. Filter before sending context và trước bind/dispatch. Scope đã thay đổi thì drop context hoặc refuse action. Memory của framework hay provider không có authority.
File scope. SemanticRuns.java, VerifiedVideoLists.java, AiTurns.java, workspace-state.ts. Không thêm DB tables hoặc đổi trusted grant defaults.
Kiểm F-T4. Fixture revoke/regrant, reconnect, late UI update, fresh home sau failed and explicit follow-up. Assert exact allowed ref, v3 no widening và cross-window state. Không wipe lịch sử.
Dependency/rollback. Chờ C, song song E sau ownership. Rollback opt-in flags, giữ ACL invariants.
Không đổi source ngoài scope, không add runtime upstream, không đổi V14 hoặc Policy/Approval/Consent/Owner security. Bảo toàn profile native, Workspace và Chibi/voice. Không chạy artifact có Kaspersky blocker, không tắt AV, không gọi AI thật nếu chưa có ngân sách riêng, không deploy, không ghi đè bundle đã seal.
Nếu source mâu thuẫn với spec, ghi file/line/ảnh hưởng và xin quyết định riêng, tiếp tục phần độc lập. Bàn giao report theo canonical spec và evidence cho F-T4, PASS/PARTIAL/FAIL/BLOCKED theo tầng. Dừng sau báo cáo.
```
