# Proposed Antigravity prompt 13E

Copy sau khi Owner đồng ý áp dụng cả session và research overlay.

```text
Bạn là Antigravity Implementation Engineer. Chỉ làm Session 13E tại D:/jarvis, theo Owner assignment và research overlay đã được duyệt. Không tự bắt đầu session khác.
Đọc D:/jarvis/docs/plans/sessions/session-13e-browser-capabilities.md và D:/jarvis/docs/research/proposals/sessions/session-13e-browser-capabilities.md, canonical ADR và proposed ADR addendum ở D:/jarvis/docs/research/proposals/adr-nexa-agent-core-revision.md. Đọc handoff ở D:/jarvis/docs/research/proposals/antigravity-master-handoff-revision.md. Xác minh baseline 1038/V14, dirty tree, artifact provenance, dependency gates và exact scope trước khi sửa.
Delta E4. Typed readiness trước binder. Retry tối đa một lần cho observation read-only trong cùng tool invocation, kiểm lại permit, tab/origin và remaining deadline. Không retry click/play/open, không chuyển mode/profile. Không attach cá nhân hoặc copy dữ liệu profile.
File scope. ManagedBrowser.java, YouTubeEntities.java, existing BrowserProfilesTest và AdvancedWindowsToolsTest. ToolPolicy vẫn giữ semantics.
Kiểm E-T4. Fixture stale/closed tab, delayed renderer, empty page, blocked prompt, native URL only, cancellation trước retry. Assert one read retry maximum, no retry on denied/access-blocked or expired, no media success without progress.
Dependency/rollback. Chờ C; song song F phần offline. Native gate BLOCKED khi AV chưa clear. Rollback retry/readiness feature theo matched Agent phiên trước.
Không đổi source ngoài scope, không add runtime upstream, không đổi V14 hoặc Policy/Approval/Consent/Owner security. Bảo toàn profile native, Workspace và Chibi/voice. Không chạy artifact có Kaspersky blocker, không tắt AV, không gọi AI thật nếu chưa có ngân sách riêng, không deploy, không ghi đè bundle đã seal.
Nếu source mâu thuẫn với spec, ghi file/line/ảnh hưởng và xin quyết định riêng, tiếp tục phần độc lập. Bàn giao report theo canonical spec và evidence cho E-T4, PASS/PARTIAL/FAIL/BLOCKED theo tầng. Dừng sau báo cáo.
```
