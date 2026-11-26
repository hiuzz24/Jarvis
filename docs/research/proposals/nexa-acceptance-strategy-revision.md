# Proposed acceptance addendum

Giữ [AG-BASELINE đến AG-RELEASE](../../plans/nexa-acceptance-strategy.md) và các U01–U10. Test IDs B-T4…G-T4 nằm ở [session overlays](nexa-master-implementation-plan-revision.md).

- **Capability admission** so planned ops và actual policy re-check. Fixture deny/revoke trong race phải có 0 side effects. Khi transport fixture nhận tool call, assert callback auto execution vắng mặt. Phần này không yêu cầu thêm Spring AI.
- **Effect gates** kiểm no second dispatch sau late/duplicated observation và receipt unknown. Redacted logs có request/turn/evidence identities, không raw source data. One-time read retry chỉ same request và deadline, cancel/revoke fail closed.
- **Browser** phân endpoint opened/submitted, managed ordered observation, playback progression. Brave discovery hoặc Chrome compatibility không coi là profile proof. Owner U07 và U04 độc lập. Không chạy suspect artifact để xác minh.
- **Runtime/rollout** không thêm framework, API calls hoặc quota; count fixture invocations và old-v3 path. ACTUAL profile, native playback và security clearance vẫn cần Owner test. Không gọi cloud khi không được duyệt. Nếu Owner duyệt trong 13G, giữ cap canonical hoặc thấp hơn.
- **Regression evidence** gate offline đạt không nâng Windows gate. Sealed bundle/candidate do Owner quyết định riêng. Với version evidence chờ kiểm, báo UNKNOWN hoặc BLOCKED, không cập nhật checksum để làm khớp.
