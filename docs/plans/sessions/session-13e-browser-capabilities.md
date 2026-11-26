# Session 13E — Browser capability, profile và playback

Đặc tả đã lập, chờ Owner giao phiên. Workspace `D:\jarvis`. Đọc [master plan](../nexa-master-implementation-plan.md), [ADR](../../architecture/adr-nexa-agent-core.md), [contract](../../architecture/nexa-agent-contracts.md) và [traceability](../nexa-requirements-traceability.md).

## A. Mục tiêu

Xác nhận ranh giới native/managed, ổn định observation order và báo đúng khả năng playback.

## B. Điều kiện đầu vào

C/D complete. F có thể song song, E không đổi permission code. Native Windows và artifact thực BLOCKED đến security gate A. Extension/quyền mới cần Owner duyệt độc lập.

## C. Phạm vi

Browser adapters và fixtures, feasibility, Owner profile verification sau clearance. Không copy cookies, không thêm remote debugging, không thực thi extension, không bắt native chuyển managed. Giữ protected components và quyền ở master plan.

## D. Kế hoạch theo file

Các file dưới đây đã được xác minh tồn tại. Tạo fixture bổ sung nếu cần trong suite tương ứng. Report mới đặt dưới `D:\jarvis\docs\sessions\session-13e-browser-capabilities-report.md`. Không tạo class mới nếu trách nhiệm khớp class hiện có.

| File hiện có | Trách nhiệm hiện tại | Thay đổi và lý do |
|---|---|---|
| `D:/jarvis/jarvis-agent/src/main/java/dev/jarvis/agent/tools/BrowserProfiles.java` | command | Giữ launch args cho Owner profile; kiểm missing profile, không silent incognito fallback. Test selected đúng identity. |
| `D:/jarvis/jarvis-agent/src/main/java/dev/jarvis/agent/tools/InstalledApplications.java` | withBrowser / openBrowser | Giữ signed identity/fingerprint verification, revoke checks và native command boundaries. Cause detail không leak path. |
| `D:/jarvis/jarvis-agent/src/main/java/dev/jarvis/agent/tools/ManagedBrowser.java` | openIn / entities / media | Giữ context riêng. Tách native PID, verified DOM navigation, managed media progress theo existing proof. Dừng trên sign-in/age gate. |
| `D:/jarvis/jarvis-agent/src/main/java/dev/jarvis/agent/tools/YouTubeEntities.java` | filterVideos / validateExtraction / EXTRACT | Giữ insertion order sau declared filters. Test ads/shelves/livestream/Shorts/duplicates. Nếu không thể xác định class đáng tin, signal unsupported hoặc unknown. Không nâng shortFallback thành first ordinary. |
| `D:/jarvis/jarvis-shared/src/main/java/dev/jarvis/shared/protocol/BrowserDestination.java` | search / navigation | Giữ SHA-independent allowlists, Unicode encode/decode. Kiểm reject arbitrary host/native unstable URLs. |
| `D:/jarvis/jarvis-agent/src/test/java/dev/jarvis/agent/tools/BrowserProfilesTest.java` | native argv fixture | Thêm unknown/missing profile cases. Dùng AdvancedWindowsToolsTest và tests/e2e/channel-extraction-test.cjs cho fixtures adapter. |

## E. Thứ tự triển khai

1. E1 Khoanh mode/proof và profile tests offline. Kiểm observation thứ tự, absence và inaccessible states.
2. E2 Sửa adapter filter chỉ nơi fixture chứng minh lỗi và contract đã chốt. Nếu cần type filter mới, ghi proposal riêng trước thay schema. Mở native chỉ verified URL, không nói media played.
3. E3 Đánh giá extension scoped gesture vs Windows media proof và managed API trong tài liệu. Sau A clearance, Owner test profile/native/managed riêng theo U01–U04/U07.

## F. Data và API contracts

Native receipt chỉ SUBMITTED. Observation source MANAGED_PUBLIC hoặc NATIVE_SUBMISSION phân biệt. Managed tab media proof gắn tabId + actual URL + progress. Ordinary-first không lấy Shorts chỉ vì empty. Unsupported loại nội dung báo rõ. Không yêu cầu API/web tool mới mặc định.

## G. Migration và tương thích

Giữ Agent protocol and V14. Nếu type filter mới bắt buộc đổi wire contract, dừng báo discrepancy và cần Owner duyệt backward compatibility, không âm thầm thêm.

## H. Kiểm thử

| ID | Input | Preconditions | Behavior và evidence | Negative case | Tầng |
|---|---|---|---|---|---|
| E-T1 | Profile valid/missing; native YouTube home/search/play URL | Local argv fixture, no browser execution | Same identity và profile args, PID proof understood | No guest/incognito/profile fallback và no token | Adapter unit |
| E-T2 | Ad/card/shelf, duplicates, Shorts, ambiguous order và sign-in promo | Synthetic structured DOM | Ordered eligible IDs, no results vs CONTENT_NOT_READY khác nhau | Ads/Shorts không tự chọn ngoài scope, fake IP/domain rejects | Adapter fixture |
| E-T3 | Owner profile và managed playback state | A clearance + Owner approval | Owner tự xác nhận profile và tab, managed media evidence independent | Native PID does not satisfy playback | Windows UAT |

## I. Acceptance gates

AG-BROWSER offline PASS fixture. Native UAT BLOCKED nếu A chưa đạt, PARTIAL nếu thiếu playback capability, FAIL nếu switch profile/mode hoặc sai ID.

## J. Rollback

Giữ profile file hiện có, quay adapters cùng artifact trước đó. Native submission vẫn hợp lệ, không bật integration mới.

## K. Độ phức tạp

**Medium** theo số biên contract, loại evidence và độ rộng regression. Không ước lượng ngày công.

## L. Handoff report

Mode/receipt table, fixtures order, Owner profile status, play proof và feasibility decision nếu cần. Ghi version, statuses, file diff, test IDs/evidence, quyết định chưa duyệt và rollback. Không giao phiên kế tiếp thay Owner.
