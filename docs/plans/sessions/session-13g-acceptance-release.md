# Session 13G — Full acceptance và release readiness

Đặc tả đã lập, chờ Owner giao phiên. Workspace `D:\jarvis`. Đọc [master plan](../nexa-master-implementation-plan.md), [ADR](../../architecture/adr-nexa-agent-core.md), [contract](../../architecture/nexa-agent-contracts.md) và [traceability](../nexa-requirements-traceability.md).

## A. Mục tiêu

Chạy matrix toàn hệ thống và bàn giao candidate/rollback có kiểm chứng sau các phê duyệt riêng.

## B. Điều kiện đầu vào

E/F offline và A–D đủ gates. A security clearance bắt buộc cho native/packaging suspect. Owner riêng cho live budget, chọn activation v4 nếu artifact/proof đạt. Release cài production cần gate Owner khác.

## C. Phạm vi

Regression, staged QA, đo latency/RSS, rollback sandbox, signing/provenance và packaging khi được phép. Không đổi chức năng, schema hoặc AV policy trong 13G. Giữ protected components và quyền ở master plan.

## D. Kế hoạch theo file

Các file dưới đây đã được xác minh tồn tại. Tạo fixture bổ sung nếu cần trong suite tương ứng. Report mới đặt dưới `D:\jarvis\docs\sessions\session-13g-acceptance-release-report.md`. Không tạo class mới nếu trách nhiệm khớp class hiện có.

| File hiện có | Trách nhiệm hiện tại | Thay đổi và lý do |
|---|---|---|
| `D:/jarvis/tests/release/session-11a-install.ps1` | sandbox recovery fixture | Dùng làm mẫu cho staged install/rollback same V14, không chạy artifact từng bị nghi ngờ. |
| `D:/jarvis/tests/e2e/windows-harness.cjs` | Windows QA harness | Tái dùng sandbox fixture state và approved clean Windows builds. Báo rõ mock vs owner machine. |
| `D:/jarvis/tests/e2e/session-11a-native.cjs` | native smoke | Tái kiểm WebView pairing, consent, SSE và Workspace/Ambient không đổi visual. Native profile evidence theo Owner thay vì test credential. |
| `D:/jarvis/scripts/seal-dev-release.ps1` | seal verification | Chỉ chạy sau Owner duyệt clean build. Inventory source/java/web và JAR assets, attestation rõ. Không sửa checksum để hợp thức artifacts. |
| `D:/jarvis/scripts/dev-update.ps1` | candidate/recovery | Dùng sandbox apply and rollback, kiểm duplicate/no approval. Không apply production. |
| `D:/jarvis/scripts/dev-release-bundle.ps1` | format-2 schema and SHA | Giữ launcher integrity; kiểm latest viable candidate. Đề xuất schema mới chỉ qua Owner nếu thật sự cần. |

## E. Thứ tự triển khai

1. G1 Chạy unit/fixtures/integration và Angular regression trên isolated copy đã được xác minh. Tập hợp gate evidence + secret-safe artifacts.
2. G2 Sau clearance, thực hiện Windows U01–U10 và đo resource. Live probes chỉ sau Owner chọn model + cap 12 network requests hoặc cap nhỏ hơn. Dừng khi không chứng minh free quota.
3. G3 Sau Owner duyệt tạo build/candidate, compute next sequence from active/registry, seal mới, verify in disposable sandbox, record recovery. Đưa review, không deploy.

## F. Data và API contracts

Manifest format 2 + source/build provenance doc, hashes đầy đủ, requiresOwnerReview true, rollback evidence trace và feature flags defaults. Browser proof/result scopes như contracts. V14 nếu không có change được duyệt.

## G. Migration và tương thích

No destructive migration. Duy trì candidate history. Rollback product artifacts theo same V14; DB snapshot bảo tồn, không restore tự động schema/database.

## H. Kiểm thử

| ID | Input | Preconditions | Behavior và evidence | Negative case | Tầng |
|---|---|---|---|---|---|
| G-T1 | Full matrix + holdout + protected UI/voice smoke | Scoped fixture instances | All targeted gates evidence readable, missing scope policy fails | Test count không thay thế UAT | CI/offline |
| G-T2 | U01–U10 + provider fixture-to-live sample | A clearance + Owner opt-in; cloud budgets verified | Native/managed/provider/profile/playback đánh dấu riêng; p95/RSS evidence | No calls khi thiếu quota hoặc auth, no uncontrolled side effects | Real acceptance |
| G-T3 | Hash tamper, no Owner confirmation, staged install and rollback | Verified clean build, disposable V14 | Rejection đúng lý do, rollback source/JAR/UI hash, không mất dữ liệu | V14 mismatch/update-pending ngăn production path | Release sandbox |

## I. Acceptance gates

AG-RELEASE PASS chỉ khi mandatory native/security/provenance/recovery có proof. BLOCKED nếu AV unresolved hoặc Owner approval thiếu. PARTIAL nếu feature vẫn có outcome unknown theo capability, cần Owner chấp thuận trước review. FAIL nếu integrity/widening/rollback lỗi.

## J. Rollback

Candidate giữ staged. Runtime rollback chọn verified baseline compatible, stop/drain đúng scope sau phê duyệt, hash restore và health. Không dùng artifact bị nghi ngờ, không reset DB.

## K. Độ phức tạp

**Large** theo số biên contract, loại evidence và độ rộng regression. Không ước lượng ngày công.

## L. Handoff report

Build hashes/source inventory, versions, tests theo tầng, UAT traces, budgets usage, p95/RSS, security clearance, rollback proofs và quyết định Owner còn chờ. Ghi version, statuses, file diff, test IDs/evidence, quyết định chưa duyệt và rollback. Không giao phiên kế tiếp thay Owner.
