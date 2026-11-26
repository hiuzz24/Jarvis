# Proposed 13G addendum — No auto-dispatch và proof-aware UAT

**Chờ Owner duyệt.** Đọc [đặc tả canonical](../../../plans/sessions/session-13g-acceptance-release.md) và [contract addendum](../nexa-agent-contracts-revision.md). Giữ A–L và các tests/gates cũ.

- G4. Thêm matrix rõ transport/proposal/authorization/dispatch/verification. Không có Spring AI runtime. Native profile chỉ Owner check sau clearance, separate screenshots policy. Hồ sơ parity và budgets nhớ model fixture khác actual provider.
- File-level delta. tests/e2e/windows-harness.cjs và tests/release/session-11a-install.ps1 là fixture references. Không đổi production launch policy hoặc cài upstream. Dùng đường dẫn đã xác minh trong canonical spec.
- G-T4. Mock planner returns tool request over both transports, pending Owner approval yields 0 dispatch. Verify proof source tags and capture provenance. Actual Brave/YouTube/media/UAT riêng sau clearance. Không dùng upstream test pass giả định. Test level theo canonical spec. Ghi actual IDs/evidence, test fail ngăn cửa gate tương ứng.
- Dependency và rollback. Chờ E+F, A clearance cho native, separate Owner budget và packaging. Rollback V14 matched artifact hashes.
- Evidence. [Source pin và call flow](../../spring-ai-adoption-analysis.md)

Không tích hợp upstream runtime trong phiên này. Report thêm test ID, scope, no-dispatch invariant, trạng thái Owner approval và rollback.
