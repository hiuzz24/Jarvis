# Session 13B — Semantic core và capability contracts

Đặc tả đã lập, chờ Owner giao phiên. Workspace `D:\jarvis`. Đọc [master plan](../nexa-master-implementation-plan.md), [ADR](../../architecture/adr-nexa-agent-core.md), [contract](../../architecture/nexa-agent-contracts.md) và [traceability](../nexa-requirements-traceability.md).

## A. Mục tiêu

Đổi gánh nặng kỹ thuật từ model sang Java. Giữ query nhất quán, capability table và v3 compatibility.

## B. Điều kiện đầu vào

13A offline. Owner duyệt ADR/contract và chỉ định session. D chạy song song chỉ khi B không đổi DTO task/ChatStore/AgentTasks.

## C. Phạm vi

Planner, descriptors, strict decoder, query grounding và provider fixtures. V4 shadow/sandbox off mặc định và không thực thi. Không đổi ToolPolicy, registry permission hoặc thêm capability runtime. Giữ protected components và quyền ở master plan.

## D. Kế hoạch theo file

Các file dưới đây đã được xác minh tồn tại. Tạo fixture bổ sung nếu cần trong suite tương ứng. Report mới đặt dưới `D:\jarvis\docs\sessions\session-13b-semantic-core-report.md`. Không tạo class mới nếu trách nhiệm khớp class hiện có.

| File hiện có | Trách nhiệm hiện tại | Thay đổi và lý do |
|---|---|---|
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/SemanticPlans.java` | proposal / parse / catalog / normalizeArguments | Tách decoder v3/v4 ở parser hiện hữu. Compile action v4 sang canonical representation cùng bounds. Giữ normalizations v3 ở compatibility path. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/TaskPlan.java` | TaskPlan / Step | Thêm nullable typed source ordinal/binding trong representation dùng với C, không xóa v3 constructor. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/SemanticPrompt.java` | SYSTEM / digest | Tạo v4 prompt theo operations, bỏ ví dụ incident từ v4, khai báo output proof và supported sites. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/SearchQuerySource.java` | preserve | Giữ legacy, v4 dùng exact substring/span verify theo contract. Không normalize accent hay cắt prefix ngoài evidence. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/GeminiPlanSchema.java` | create | Build v4 semantic operation plate với primitive fields và strict Java per-op. Tránh all-tool union arguments. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/GeminiTransport.java` | interpret / submit_plan | Theo requested internal contract version, không add real calls hoặc fallback qua schema khác sau invocation. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/QwenCloudProvider.java` | interpret | Dùng cùng semantic DTO/prompt, giữ provider auth/quota và JSON fallback hiện có theo model. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/chat/GoalPolicy.java` | validate | Validate canonical op and constraints. Không bỏ checks v3. Reject contradictory scopes. |
| `D:/jarvis/jarvis-server/src/main/java/dev/jarvis/server/tools/ToolRegistry.java` | read / list | Giữ DB authority, dùng description và enabled metadata khi synthesize descriptors. |
| `D:/jarvis/jarvis-shared/src/main/java/dev/jarvis/shared/protocol/ToolCatalog.java` | definition / arguments / result validation | Nhất quán descriptor pre/post, mode/variant, visibility. Không làm rộng wire validation. |
| `D:/jarvis/jarvis-server/src/test/java/dev/jarvis/server/chat/SemanticPlansTest.java` | parser fixtures | Thêm fixtures thiếu/invalid/holdout. Tham chiếu WebsiteSearchContractTest, GeminiProviderTest, AiProviderTest cùng thư mục. |

## E. Thứ tự triển khai

1. B1 Đóng bảng operations/metadata, snapshot DTO v3 và schema capabilities.
2. B2 Thêm strict v4 parser và fixtures source spans; descriptors derive same real adapter capability. Bảo toàn v3 fallback chỉ theo config trước call.
3. B3 Golden response cho hai provider rồi compare normalized v3/v4 offline. Chuyển contract cho C, chưa enable dispatch v4.

## F. Data và API contracts

SemanticIntent v4 ở contracts mục 1, giới hạn 5 actions. Cùng SEARCH canonical cho một và nhiều vế. Compiler không infer channel nếu thiếu independent claim. TOOL_CALL v4 để sau nếu schema adapter chưa đủ, route capability retained qua v3 config trước invocation.

## G. Migration và tương thích

V14, thêm fields optional vào TaskPlan pending type. Không ghi pending v4 trước C. Feature flag mặc định legacy, không phát hai provider calls để shadow.

## H. Kiểm thử

| ID | Input | Preconditions | Behavior và evidence | Negative case | Tầng |
|---|---|---|---|---|---|
| B-T1 | 24+ holdout/synthetic, A/B/Ghost/Garrymod, no diacritics, mixed, quotes, repeated target | User request and fixture response từ cả provider | Span exact, target không đổi giữa search-only/search+open, channel chỉ explicit | Mismatch UTF-16, duplicate/unknown/injected fields và truncated target reject | Unit/contract |
| B-T2 | GOAL_SHAPE/CONTRADICTION, blank union/alias, unknown tool, literal watch URL, unsupported Google top | v3 vs v4 fixture | Valid maps deterministic, invalid no plan, unsupported rõ | Không ép fixture hợp lệ che lỗi parser | Fixture |
| B-T3 | Catalog chỉ real tools | Device/config metadata fixture | Descriptions/hậu điều kiện đúng, no invented scope | Unsupported adapter tool vẫn ẩn/reject | Unit |

## I. Acceptance gates

AG-SEMANTIC PASS đủ strict matrix hai transports và v3 regressions. PARTIAL khi TOOL_CALL v4 chưa cover nhưng v3 vẫn chạy. BLOCKED release activation trước C/F/G. FAIL validation/scope weakened.

## J. Rollback

Tắt v4 decoder flag, giữ v3 prompt/decoder và Legacy fields. Không sửa pending plans của Owner.

## K. Độ phức tạp

**Large** theo số biên contract, loại evidence và độ rộng regression. Không ước lượng ngày công.

## L. Handoff report

Schema snapshot, data flow v3/v4, test equivalence, fixture coverage và phần nào còn cần model thật. Ghi version, statuses, file diff, test IDs/evidence, quyết định chưa duyệt và rollback. Không giao phiên kế tiếp thay Owner.
