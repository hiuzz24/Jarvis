# Proposed 13E addendum — Managed readiness và stale targets

**Chờ Owner duyệt.** Đọc [đặc tả canonical](../../../plans/sessions/session-13e-browser-capabilities.md) và [contract addendum](../nexa-agent-contracts-revision.md). Giữ A–L và các tests/gates cũ.

- E4. Typed readiness trước binder. Retry tối đa một lần cho observation read-only trong cùng tool invocation, kiểm lại permit, tab/origin và remaining deadline. Không retry click/play/open, không chuyển mode/profile. Không attach cá nhân hoặc copy dữ liệu profile.
- File-level delta. ManagedBrowser.java, YouTubeEntities.java, existing BrowserProfilesTest và AdvancedWindowsToolsTest. ToolPolicy vẫn giữ semantics. Dùng đường dẫn đã xác minh trong canonical spec.
- E-T4. Fixture stale/closed tab, delayed renderer, empty page, blocked prompt, native URL only, cancellation trước retry. Assert one read retry maximum, no retry on denied/access-blocked or expired, no media success without progress. Test level theo canonical spec. Ghi actual IDs/evidence, test fail ngăn cửa gate tương ứng.
- Dependency và rollback. Chờ C; song song F phần offline. Native gate BLOCKED khi AV chưa clear. Rollback retry/readiness feature theo matched Agent phiên trước.
- Evidence. [Source pin và call flow](../../browser-agent-architecture-analysis.md)

Không tích hợp upstream runtime trong phiên này. Report thêm test ID, scope, no-dispatch invariant, trạng thái Owner approval và rollback.
