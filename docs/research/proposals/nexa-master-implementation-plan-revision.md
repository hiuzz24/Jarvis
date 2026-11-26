# Proposed Master Plan addendum

[Master Plan canonical](../../plans/nexa-master-implementation-plan.md) giữ nguyên thứ tự và gates. Áp dụng overlay sau Owner duyệt. Scope thiết kế không có production execution hoặc upstream adopt tự động.

1. [13A baseline/security](../../plans/sessions/session-13a-baseline-security.md) giữ nguyên. STOP với artifact nghi ngờ. Chốt evidence và file ownership.
2. [13D projection](sessions/session-13d-observation-goal-evaluation.md) và [13B semantic](sessions/session-13b-semantic-core.md) có thể song song sau A. D owns presentation/AgentTasks, B owns parser/catalog, không sửa chung.
3. [13C execution](sessions/session-13c-execution-engine.md) sau B+D, chốt effect stage và binding. Không mở parallel dispatcher.
4. [13E browser](sessions/session-13e-browser-capabilities.md) và [13F context](sessions/session-13f-context-permissions.md) song song nếu không sửa chung. E native vẫn BLOCKED, offline gate có thể đạt.
5. [13G acceptance](sessions/session-13g-acceptance-release.md) nhận toàn bộ evidence E/F và A clearance. Host UAT, live calls và candidate chỉ riêng theo Owner grant.

[Gate addendum](nexa-acceptance-strategy-revision.md) · [Traceability addendum](nexa-requirements-traceability-revision.md). Không gộp session copy/paste hoặc rename kiến trúc. Không xóa gate khi thêm fixture. Proposed code changes chỉ ở file paths xác định trong base specs và overlay. Không thêm dependency runtime, migration, shell/plugin/browser extension hoặc Desktop redesign. Rollback giữ V14, same versioned artifacts, flags có rollback, không replay unknown.
