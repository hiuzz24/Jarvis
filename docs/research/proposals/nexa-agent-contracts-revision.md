# Proposed agent contracts addendum

[Contract gốc](../../architecture/nexa-agent-contracts.md) vẫn quy định fields, current action cap 5 và v4 no review. Additive metadata nội bộ sau khi Owner duyệt. Không đổi DB enums, API cũ hoặc wire schema mặc định.

| Contract delta | Nguồn và invariant |
|---|---|
| CapabilityAvailability | `availability: AVAILABLE / UNAVAILABLE / REQUIRES_DISCOVERY`, `snapshotVersion`/timestamp nội bộ nullable. `UNAVAILABLE` khi adapter chắc chắn không có hoặc registry disabled. `REQUIRES_DISCOVERY` cho snapshot thiếu/cũ. Không gửi real grants/identity paths. Model chọn operation trong current projection. Java kiểm registry/schema/permission độc lập khi thực thi. |
| Effect classification | Derived, không đổi DB states. `NOT_DISPATCHED` chỉ khi có evidence request chưa gửi. `VERIFIED_FAILURE` từ receipt hợp lệ hoặc known policy outcome trong stage phù hợp. `UNKNOWN_AFTER_DISPATCH` khi đã/possibly sent và chưa biết effect. Reconcile chứ không tự reissue. Timeout sau send không coi là chưa dispatch. |
| Observation readiness | `NOT_READY`, `VERIFIED_EMPTY`, `VERIFIED_RESULTS`, `ACCESS_BLOCKED`, `UNKNOWN`. Mapping nội bộ từ existing result/errors nếu đủ proof. Dùng same tool request, origin/target identity, deadline và permit. Chỉ retry observation read-only một lần trước terminal nếu verification chưa ready. Không convert ACCESS_BLOCKED sang EMPTY. |
| Evidence and UI | `turnId,sourceStepId,requestId,sourceMode,selection?,evidenceKind,reasonCode`. Selection chỉ từ checked immutable ordered list. Mọi event/render phải khớp turn/generation. `goalOutcome` tách proof from UI terminal state. |
| Budget/cancel | Một logical planner invocation hiện hành và giới hạn transport retry như base. Re-observation không thêm provider calls, grants hoặc dispatch side effects. Cancel/revoke kiểm trước mọi observation retry và trước dependent actions. |

Chỉ ghi metadata JSON V14 trong phạm vi đã thẩm định. Không expose sensitive provider IDs ngoài model metadata hiện có, không log query/profile hoặc raw observations. Không nhặt structured field từ prose. Legacy evidence thiếu stage → UNKNOWN mặc định. [Evidence upstream](../nexa-adoption-recommendations.md)
