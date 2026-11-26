# NEXA Master Implementation Plan

Bản đề xuất 25/11/2026 cho Owner duyệt. Workspace duy nhất `D:\jarvis`. Đọc [ADR](../architecture/adr-nexa-agent-core.md), [hợp đồng](../architecture/nexa-agent-contracts.md), [truy xuất](nexa-requirements-traceability.md) và [acceptance](nexa-acceptance-strategy.md).

## Baseline bàn giao

Artifact active 1038/V14, mới nhất trong registry. Server `02BDAC165B0FAFFA916124CB0CDE49235B3FC21AEE7C1EE1194877CE9AA39FB0`, Agent `157D0D33C154597B64FD4BD35E2B1C77F1C91690DE606A914DB4C447CA5E9BD0`, Angular index `DF86EE9346890A95A2791279D0348073D19B45BC9CE1D67E5CBEA6F5C90055FA`. 106 bundle files, 71 Web source manifest, patch 0 byte và inventory source `[]` đều khớp. PostgreSQL container stopped và không xác định có production JVM hiện hành. V14 xác nhận từ snapshot và log. Java source của checkout chưa chứng minh build reproducible → release. Dirty tree thuộc Owner, không dùng Git HEAD làm bản sao đầy đủ. [AS-IS](../audit/nexa-architecture-audit.md)

## Thứ tự và quản lý workstream

```mermaid
flowchart LR
  A["13A Baseline, security"] --> D["13D Projection và completion"]
  A --> B["13B Semantic contract"]
  D --> C["13C Execution"]
  B --> C
  C --> F["13F Context và permissions"]
  C --> E["13E Browser offline"]
  F --> G["13G Acceptance"]
  E --> G
  S["Owner chốt AV và provenance"] --> N["Windows acceptance ở 13E và 13G"]
  N --> G
```

| Session | Workstream giao | Dependency và giới hạn thực thi |
|---|---|---|
| [13A](sessions/session-13a-baseline-security.md) | Baseline, provenance, security investigation, redacted diagnostics | Bắt đầu sau Owner duyệt. Offline có thể PASS dù native gate BLOCKED. |
| [13D](sessions/session-13d-observation-goal-evaluation.md) | Sửa presentation G và chuẩn hóa evidence/completion | Là lát cắt triển khai đầu. Dùng v3 hiện tại. Xong trước khi C đổi AgentTasks. |
| [13B](sessions/session-13b-semantic-core.md) | Contract v4, descriptor, source grounding, fixtures, v3 adapter | Có thể song song với D sau A ở code scope riêng. Contract v4 chỉ offline/shadow hoặc sandbox. |
| [13C](sessions/session-13c-execution-engine.md) | Typed binding, lifecycle, lock/idempotency | Chờ B contract và D projection. Chạm AgentTasks sau khi D merge. |
| [13F](sessions/session-13f-context-permissions.md) | Context modes, consent revision, stale UI, trust diagnostics | Chờ C. Live v4 activation còn tắt. Không đụng browser adapter. |
| [13E](sessions/session-13e-browser-capabilities.md) | Native/managed evidence, adapter và feasibility | Sau C, offline có thể song song F. Không chạm UI context/Policy. Phần chạy artifact thật BLOCKED khi chưa qua AV gate. |
| [13G](sessions/session-13g-acceptance-release.md) | Full matrix, đo hiệu năng, rollback, candidate sau duyệt | Sau F/E. Windows UAT và release readiness BLOCKED khi AV/provenance chưa đạt. Live provider cần ngân sách Owner riêng. |

Giữ bảy session vì D tách được khỏi parser ngay, E có gate riêng và A cần tách khỏi feature work. Thực thi từng session theo prompt riêng. Hàng song song chỉ cho phép khi Owner giao scope riêng. Chốt ownership trước khi chia. Không chạy nhiều tác vụ sửa cùng file, đặc biệt AgentTasks, ChatStore/DTO và test tích hợp. Nếu vượt ranh giới, report discrepancy và chờ quyết định. Các phase về UI redesign, Chibi/Live2D, voice persona, wake word/ASR/TTS, provider mới và database redesign nằm ngoài scope.

## Gate chung và đường chuyển đổi

1. Snapshot đường file + SHA, Git diff riêng có untracked source, manifest và schema evidence. Không ghi đè file Owner hoặc copy backup toàn bộ đè repo. Không bao gồm secret/profile/DB dump trong handoff hay source bundle.
2. Mỗi session có gate offline và phần thật nếu áp dụng. PASS chỉ theo tầng bắt buộc đã xác minh. Có thể bàn giao offline PARTIAL/BLOCKED mà không kích hoạt bước live. Giữ candidate sealed nguyên vẹn. Không chuyển session khác nếu chưa có quyết định của Owner.
3. Phát hành D theo kiểu additive. B/C phát triển v4 có compatibility v3 và flag default legacy. Giữ pending plan, scope và receipts trên V14. Không migrate mặc định. Study migration riêng nếu không thể đáp ứng invariants bằng cột hiện có.
4. Cần Owner duyệt ADR, từng session, native gates theo hồ sơ 13A, ngân sách model thật, browser extension/quyền mới nếu đề xuất, activation v4 và production installer. Không tự chọn sequence hoặc kích hoạt lần lượt. Nếu rebaseline khác 1038, ghi file/line và functional delta trước khi thực hiện.
5. Rollback chủ yếu v3 flag và matched server/Agent/UI bundle. Drain/cancel ở ranh giới đã biết, đưa unknown vào reconciliation. Giữ DB V14 và consent/DPAPI. Snapshot database chỉ dùng phục hồi có Owner review, không lùi production history mặc định.

## Deliverables của mỗi phiên triển khai

Biên bản gồm baseline/Git, scope, file diff, schema/compatibility, test ID và evidence, bỏ qua/blocked theo tầng, risk còn lại, rollback và Owner decision. Artifact Windows/pass bằng screenshot profile là dữ liệu Owner bảo quản. Report public chỉ lưu mode, ID, status và timings. Xem [handoff](../handoff/antigravity-master-handoff.md).
