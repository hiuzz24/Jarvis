# Tác động nghiên cứu lên ADR và Master Plan

**Đề xuất, chưa được Owner duyệt.** Option B vẫn là lựa chọn chính. Giữ baseline 1038/V14, plan hiện có và điều kiện Kaspersky. Các tài liệu canonical vẫn là baseline bàn giao. Những thay đổi dưới đây là overlay để Owner duyệt, không tự trở thành instructions đang hiệu lực. [Bản đề xuất](proposals/README.md)

## So sánh lại năm hướng

| Option | Kết luận từ evidence |
|---|---|
| A. Stabilize existing planner | Giữ cho 13A/13D và legacy compatibility. Projection có thể làm trước parser. A đơn độc vẫn giữ overlap goal + per-tool args + alias/union. |
| B. Simplified semantic planner | Chọn. O cho thấy evidence type, admission và runtime metadata có thể tách model. Dùng Java hiện có. Giảm nghĩa trùng và terminology site-specific. |
| C. Bounded iterative tool-calling agent | Hoãn. O/BU có tool-feedback loop, nhưng scope NEXA cần dedup across approval/restart, proof và hard call budget riêng trước. Chưa có UAT chứng minh cần mở ngay. |
| D. External Agent Runtime | Loại khỏi Core. O và L cho thấy cost gateway/runtime, operational hooks và authority mới. BU/BH là hai lớp cùng dependency, thêm Python/CDP. |
| E. Hybrid selected libraries | Chấp nhận reuse Playwright hiện có. Spring AI 1.1.x là spike transport tiềm năng, 2.x đòi Boot migration theo version. Không thêm dependency vào 13A–13G. |

## Session impact

| Phiên / phân loại | Trước | Overlay đề xuất, source và file-level impact | Dependencies, tests, security và rollback |
|---|---|---|---|
| 13A UNCHANGED | Baseline/provenance/security/observability | Giữ nguyên. Research không thêm nhiệm vụ uptake hay launcher. | Gate offline riêng. AV INCONCLUSIVE, Windows artifact BLOCKED. Prompt START-HERE canonical giữ nguyên. |
| 13B EXTEND | V4 typed intent, catalog, source spans | O policy projection + Spring 1.1 constraints. `SemanticPlans.java`, `ToolRegistry.java`, `ToolCatalog.java` phân capability admission, schema open mode và dispatch validation. No new SDK. | Sau 13A, song song D. Fixture proposal for unavailable tool, contradictory scope/URL. V3 unchanged, disable v4 shadow. |
| 13C EXTEND | Typed binding, lifecycle, idempotency | O retry/receipt separation. `AgentTasks.java`, `ToolResults.java`, `ToolDispatcher.java`: classify effect boundaries, duplicate batch/restart, failed prereq. | Sau B+D. No auto reissue. Redact errors. Mixed v3 old records rollback, no schema migration. |
| 13D SIMPLIFY | Projection và completion | L current-turn correlation, O settlement. `AgentTasks.java`, `IntelligenceAnswer.java`, `search-presentation.ts`, `search-results.ts`: one source, presentation only, tránh thêm judge/model calls. | Sau A, trước C. Test late event/duplicate, item mismatch at UI/TTS. DTO nullable/legacy view rollback. |
| 13E EXTEND · Windows BLOCKED | Native/managed, ordering, proof | BH readiness/target, BU limits. `ManagedBrowser.java`, `YouTubeEntities.java`, tests adapter. Re-observation read-only dưới cùng deadline, giữ native launch. | Sau C, song song F. Typed test empty/not-ready/stale, profile Owner NOT TESTED. No background attach. Capability flag/scoped rollback. |
| 13F EXTEND | Context/consent/restart | O+L contextual ownership, Spring memory advisor không thay ACL. `SemanticRuns.java`, `VerifiedVideoLists.java`, `workspace-state.ts`: bind evidence generation với Owner/provider/consent và UI turn. | Sau C. Case late before newer turn, revision revoked/regranted. No history wipe, fallback v3 đọc scope an toàn. |
| 13G EXTEND · Windows BLOCKED | Full tests/acceptance/release | Source review thêm tests no-auto-dispatch, proof capability/timeouts, exact DAG (không thay governance). Không tích hợp upstream. | Chờ E/F và clearance. Hồ sơ dependency/provenance, blocked live nếu Owner chưa đồng ý. Seal/recovery sandbox đã được duyệt, no prod deploy. |

Không giảm 7 session. D cần giao sớm vì có thể chứng minh offline. E/G có gate Windows riêng, 13A giữ phạm vi điều tra. Giữ ordering `13A → 13D+13B → 13C → 13E+13F → 13G`. Contract mới hữu ích là **admission ≠ authorization, observation ≠ goal proof, retry transport ≠ reissue side effect**. Không thêm stage engine hoặc framework.

## Nguồn và phần còn thiếu

[OpenClaw: tool, lifecycle](openclaw-architecture-analysis.md) · [Spring AI: versions](spring-ai-adoption-analysis.md) · [Browser: source mode](browser-agent-architecture-analysis.md) · [LobsterAI: turn reconciliation](desktop-and-character-architecture-analysis.md) · [Adoption matrix](nexa-adoption-recommendations.md).

**Owner approvals.** Duyệt overlay, giao từng session, giữ gate AV/provenance, cloud budget hiện mặc định 0, extension/permissive profile access cần ADR riêng. Duyệt activation/candidate/production riêng. Brave cá nhân, playback UAT và cost/perf đều NOT TESTED. Không sửa production hoặc chạy artifact trong phiên nghiên cứu.
