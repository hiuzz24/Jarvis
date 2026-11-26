# Session 13A — Baseline, security và observability

Đặc tả đã lập, chờ Owner giao phiên. Workspace `D:\jarvis`. Đọc [master plan](../nexa-master-implementation-plan.md), [ADR](../../architecture/adr-nexa-agent-core.md), [contract](../../architecture/nexa-agent-contracts.md) và [traceability](../nexa-requirements-traceability.md).

## A. Mục tiêu

Bàn giao source baseline có định danh, reproduced evidence, policy thực thi và trạng thái AV tách riêng. Điều tra H trước khi chạy artifact Windows.

## B. Điều kiện đầu vào

Owner duyệt ADR và 13A. Source dirty ở 1038; dùng snapshot read-only, không reset hoặc stash thay đổi Owner. Kaspersky đang INCONCLUSIVE. Baseline offline có thể bắt đầu.

## C. Phạm vi

Kiểm registry, source/artifact provenance, báo cáo AV và bổ sung observability tối thiểu trong fixture. Không sửa launcher để né AV, không chữa C–G, không chạy suspect artifact, không thay policy. Giữ protected components và quyền ở master plan.

## D. Kế hoạch theo file

Các file dưới đây đã được xác minh tồn tại. Tạo fixture bổ sung nếu cần trong suite tương ứng. Report mới đặt dưới `D:\jarvis\docs\sessions\session-13a-baseline-security-report.md`. Không tạo class mới nếu trách nhiệm khớp class hiện có.

| File hiện có | Trách nhiệm hiện tại | Thay đổi và lý do |
|---|---|---|
| `D:/jarvis/scripts/start-dev.ps1` | Start-DevWindow và ChildWindow | Lập process graph từ wrapper đến DB/Java/Web. So danh sách child script và biến Bypass/EncodedCommand theo source/backup. Chỉ đọc. |
| `D:/jarvis/scripts/dev-update.ps1` | Get-DevRelease / Set-DevArtifact / Install-DevRelease | Kiểm SHA và ghi inventory backup, replacement, Owner gate và pending marker. Chỉ đọc. |
| `D:/jarvis/scripts/dev-release-bundle.ps1` | Assert-DevReleaseManifest / Assert-DevSourcePatch | Liệt kê kiểm hash và current Web versus Java provenance. Đề xuất attestation có source manifest đủ, không seal release trong 13A. |
| `D:/jarvis/jarvis-agent/src/main/java/dev/jarvis/agent/tools/InstalledApplications.java` | PowerShell app discovery | Tách encoded fixed script của Agent khỏi launcher. Chỉ đọc; lưu metadata chain không export secret. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/AiTurns.java` | claim / complete | Log hiện có đã redacted nhưng thiếu stage/phase tuple ổn định. Đề xuất hoặc bổ sung capture per stage theo contract trong fixture, chưa thay branch. Chốt ownership trước B. |
| `D:/jarvis/tests/release/session-11a-install.ps1` | sandbox release fixture | Tham khảo case integrity/restore. Không execute launcher nghi ngờ. Report hồ sơ AV và test evidence trước khi mở QA Windows. |

## E. Thứ tự triển khai

1. A1 Chụp Git tracked/untracked, active sequence, registry, manifest hashes, cloud model IDs chỉ khi không cần credential. Đối chiếu snapshots và process status, không start để lấy bằng chứng.
2. A2 Lập timeline cho AV và JAR thiếu. Tìm vendor report/quarantine gốc theo Owner grant, file, process parent, detection time, signer, before/after SHA. Correlate installer pending/restart. Nếu thiếu báo cáo đánh INCONCLUSIVE.
3. A3 Định nghĩa artifact provenance stub: source inventory, commit và dirty-content digest, lockfile hash, JDK, build invocation, dependency manifest, JAR/asset hash, path normalized. Lập redacted trace tuple, negative fixture secret dropped. Chốt manifest diff/report và status offline/native riêng.

## F. Data và API contracts

Trace v1 {releaseId, turnId, planVersion, stepId?, requestId?, stage, reason?, evidenceKind?, elapsedMs?}. Mục diagnostics không dùng input/proposal thô. Provenance về sau yêu cầu inventory đủ cả Java và Web, ghi SHA không được xem là trust/signer.

## G. Migration và tương thích

Không đổi DB/protocol. Giữ staged 1038. Offline baseline dùng V14 snapshot và timestamps. Ghi manifest hash mới chỉ khi build kế tiếp có Owner duyệt.

## H. Kiểm thử

| ID | Input | Preconditions | Behavior và evidence | Negative case | Tầng |
|---|---|---|---|---|---|
| A-T1 | Manifest/hash tamper fixture, V14 snapshot, dirty-source inventory | Snapshot copy, không dùng binary suspect | Mismatch chỉ chặn đúng file, không chỉnh checksum. Output release sequence + hashes. | So hash đúng mà thiếu source link vẫn INCONCLUSIVE | Static/fixture |
| A-T2 | Report Kaspersky hoặc quét evidence còn truy cập | Owner cung cấp event nếu có | Ghi detection/action/parent hoặc gap, native BLOCKED cho tới clearance | JAR bị thiếu không tự gán nguồn AV | Investigation |
| A-T3 | Synthetic diagnostic chứa prompt/cookie/token | Redaction fixture | Chỉ có tuple known fields, correlate toàn bộ stages | No raw secret/title/url ngoài scope | Unit |

## I. Acceptance gates

AG-BASELINE PASS nếu snapshot đủ và trace được kiểm. Hồ sơ AV chỉ PASS cho native khi Owner duyệt evidence xử lý và nguồn artifact an toàn. PARTIAL nếu source-to-JAR chưa có attest. FAIL khi mismatch không giải thích. BLOCKED native nếu AV chưa rõ hoặc binary chưa có nguồn đáng tin.

## J. Rollback

Hủy commit diagnostics riêng nếu cần, giữ hồ sơ read-only. Không động vào active release, production DB hoặc quét phục hồi artifact.

## K. Độ phức tạp

**Medium** theo số biên contract, loại evidence và độ rộng regression. Không ước lượng ngày công.

## L. Handoff report

Snapshot IDs/hash, diff, Kaspersky timeline/negative search, trạng thái provenance, redaction evidence và danh sách action Owner phải duyệt. Ghi version, statuses, file diff, test IDs/evidence, quyết định chưa duyệt và rollback. Không giao phiên kế tiếp thay Owner.
