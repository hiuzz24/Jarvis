# Hợp đồng NEXA Agent Core

Đặc tả đề xuất, áp dụng theo gate của [kế hoạch](../plans/nexa-master-implementation-plan.md). Các tên DTO mới bên dưới là kiểu nội bộ đề xuất. Tái sử dụng class và API hiện có khi triển khai.

## 1. Provider DTO và canonical goal

Giữ v3 decoder để rollback. V4 dùng một envelope strict với giới hạn 16.000 ký tự JSON, tối đa 5 actions, duplicate/unknown keys lỗi, null optional phải bỏ. Không nhận internal keys bắt đầu bằng dấu gạch dưới. Type ngoài ACTION là CHAT, NO_ACTION hoặc CLARIFICATION, message không rỗng và actions rỗng. ACTION có message rỗng, chỉ executable data. Gemini submit_plan và Qwen JSON phải biểu diễn cùng schema. Nếu structured dialect chỉ hỗ trợ grammar phẳng, dùng một mảng action với primitive optional, Java kiểm tổ hợp chính xác theo bảng. Không ghép union args của toàn bộ tool.

```json
{
  "version": 4, "requestType": "ACTION", "message": "", "contextMode": "FRESH",
  "actions": [
    {"operation":"SEARCH","site":"youtube","browser":"brave","targetText":"trực tiếp game team đụt"},
    {"operation":"OPEN_RESULT","sourceAction":0,"selector":"INDEX","index":1}
  ]
}
```

- Target input là chuỗi lưu sau strip như ingress hiện hữu. Model phải gửi exact evidence substring, `targetText` và tùy chọn `targetStart`/`targetEnd` đồng thời theo index UTF-16 [start,end) của Java String. Java kiểm hai index, không cắt surrogate, kiểm source equality. Nếu không có index, exact match duy nhất cho phép infer. Nhiều match không tự chọn khi khác scope. Không dùng fuzzy lowercase/strip dấu để khớp hoặc xóa token. Ngoặc kép được biểu diễn bằng nội dung trong ngoặc, giữ khoảng trắng bên trong. Kiểm ISO controls, giới hạn byte/size của capability và URL trước execution. Nếu query literal dài hơn tool limit, trả validation có hướng giải thích, không truncate.
- `channelText` khi Owner chỉ định channel cần span riêng và không chồng query. Handle/ID cũng phải từ nguồn hợp lệ. Không suy channel từ một đoạn của target. Không chép query từ prior sang FRESH. Tool argument query lấy canonical text đã kiểm.
- Hai dạng search dùng cùng `SEARCH(site,browser,target)`. SEARCH cuối chuỗi mở results page. SEARCH có action tiếp tham chiếu output thì yêu cầu capability OBSERVE_RESULTS, hiện cho YouTube. Google SEARCH đơn được hỗ trợ, chọn Google result tự động trả NO_ACTION/unsupported trong compiler. Nếu compiler thấy thiếu capability sau model ACTION hợp lệ, trả code domain, không tự chọn platform.
- Model không được nêu tool metadata. Chỉ operation TOOL_CALL nhận `capability` và `arguments` dictionary checked theo ToolCatalog. Giữ các tool v3 đang hỗ trợ nhưng CHỈ cho v4 roll out các operation đã có coverage. TOOL_CALL v4 cung cấp contract type riêng ở adapter khi provider dialect đáp ứng, hoặc rollout v3 cho capability đó theo allowlist trước gọi provider, không fallback tự động giữa một lượt đang chạy.

| Operation | Field riêng | Compiler output và proof |
|---|---|---|
| OPEN_SITE | site, browser | Resolve allowlisted home URL. Native receipt SUBMITTED. |
| OPEN_APP | targetText/span | Resolve existing app catalog identity; ambiguous thì hỏi. Giữ policy risk hiện có. |
| SEARCH | site, browser, target, optional channel span | Website results URL nếu terminal và no channel. Nếu cần item, YouTube public observation có ordered result. Explicit channel search chọn capability lookup public. |
| OPEN_RESULT | sourceAction hoặc evidenceRef, selector và tùy chọn index/title | Bind VIDEO/CHANNEL từ snapshot hợp lệ. Browser kế thừa từ action nguồn, conflict thì dừng. Native submission. |
| PLAY_RESULT | cùng field OPEN_RESULT | Yêu cầu media progress. Khi plan chỉ có native, được gửi URL theo mode hiện có và đánh PARTIAL + playback unknown nếu receipt không có proof. Không tự đính managed player hoặc bypass approval. |
| TOOL_CALL | capability, arguments | Dùng schema chính xác, mode và decoded typed binding theo registry. Tool effect cần proof đã mô tả. |
| CANCEL hoặc RETRY | UI/request-level action với task/turn ID có quyền | Dùng cancel route hiện có. Retry tạo idempotency key mới, không nhân đôi effect uncertain và không cấp trust thêm. Planner không phát cancel tùy ý từ web observations. |

Selectors v4 ban đầu INDEX 1–5, TITLE exact/unambiguous và RANDOM theo existing policy, không để provider tự điền URL. TITLE có provenance từ request hoặc snapshot, item ID luôn lấy server-side. Adapter v3 giữ selectors còn dùng. Tối đa một nguồn cho action, sourceAction là index nhỏ hơn index hiện tại. Không suy nhiều predecessor. Context mode FOLLOW_UP hoặc CORRECTION cần evidenceRef được backend đưa vào turn và kiểm lại khi bind. Với câu mới thiếu evidenceRef, chỉ cho operation có đủ nguồn trong turn, hoặc hỏi cụ thể. Retry/cancel chỉ dùng API local tương ứng.

## 2. Capability descriptors

Tái sử dụng ToolCatalog (schema, execution support), ToolRegistry (enable/risk/name/description/timeout tại DB) và ToolPolicy (quyền thực). Không chuyển authority sang provider. Descriptor được synthesize từ chúng và adapter mapping Server: `code, description, inputSchema, outputVariants, preconditions, sideEffects, risk, permissionKind, platforms, timeoutFromRegistry, verificationKind, failureCodes`. Ví dụ browser_open_in có native outcome `{url,browser,applicationId,launchPid}` và managed outcome `{url,browser,applicationId,tabId,status}`. Không công bố tabId cho native. Không công bố thứ tự newest/oldest của YouTube cho model khi adapter chỉ có relevance. Descriptor cấm Ops yêu cầu mode thiếu support. Console/API hiển thị tool enabled theo DB nhưng ToolPolicy vẫn kiểm device grant. Thêm tool theo trình tự adapter + schemas + registry seed + verifier/policy khi cần. Không thêm câu mẫu NLU.

## 3. Execution và result authority

```text
CompiledStep { serverStepId, ordinal, toolCode, checkedArgs,
               sourceOrdinal?, bindingKind?, selector?, expectedEvidence }
Selection { sourceStepId, sourceMode, ordinal1Based, kind, itemId, title, url }
StepObservation { stepId, requestId, dispatchStage, evidenceKind,
                  checkedResult, receivedAt, selection? }
GoalOutcome { state, requestedAction, actualEvidence, reasonCode, selectedItem? }
```

- UUID bước hiện do AgentTasks cấp khi ghi DB. Chỉ dùng ordinal trong plan pending, chuyển thành UUID lúc persist. Lưu dependency current predecessor và binding reference riêng; v4 serial. Đọc task row dưới lock hiện có và chỉ plan một lần. Bước mới resolve binding và kiểm prereq dưới lock, ToolRequests.propose + update step tương ứng trong transaction. Lưu thứ tự danh sách đã xác minh, không sort lại. Bind snapshot step ID và item identity trước khi dispatch. Raw Agent receipt ở tool_executions. Checked/enriched projection từ step. Không ghi tên/title khác URL nếu không có chứng cứ cùng item.
- V14 tận dụng `semantic_runs.pending_plan/safety_goal`, `agent_tasks`, `agent_task_steps.arguments/verified_result`, `tool_requests` và `tool_executions`. 13D derive selection từ verified source + resolved locator hiện có cho lịch sử. 13C giữ binding metadata server-only khi update argument, đủ source/ordinal để tránh rescan tác vụ mới. Missing history marker → selection nullable với reason LEGACY_UNAVAILABLE, không đoán theo text. Không thêm migration mặc định.
- API task/turn giữ DTO fields cũ, thêm nullable `goalOutcome` trên task và `selectedResult`/ `observationSource` khi có evidence. Không đổi meaning của `SUCCEEDED` lịch sử. Metadata projection server redacts fields chưa có quyền. Angular đọc structured result; prose legacy chỉ là prose. TTS dùng cùng backend summary, không tự suy media player.
- Outcome state ACHIEVED/PARTIAL/FAILED/UNKNOWN/CANCELLED. Evidence types SUBMITTED, NAVIGATION_VERIFIED, RESULTS_VERIFIED, MEDIA_PROGRESS_VERIFIED, STATE_READBACK, NONE. Native requested open kết thúc đạt mức submission được ghi rõ. Video play needs media progress. Empty verified list cho observe là result hợp lệ, nhưng zero candidate cho open. Failure trước effect là FAILED. Chưa có xác minh sau effect là UNKNOWN hoặc PARTIAL nếu đã biết bước trước thành công. Reason codes không thay legacy codes tùy tiện.

## 4. Safety và giới hạn

- Mỗi step đi qua owner/device, catalog, argument, scope, identity, revocation và approval. Dispatch lock hiện có phải giữ. Tool result gắn request + connection, schema, identity và hậu điều kiện. Consent cho cloud khác approval cho Windows. Dùng consent revision hiện hành khi claim/review/evidence reuse, ownership cả ở UI refs và backend. Discard raw website instructions.
- Serial max 5 bước cumulatively cho v4 và tôn trọng max task config hiện có nếu thấp hơn. V4 không mở review hoặc gọi thêm model để repair. Planner một logical invocation mỗi turn, transport internal retries vẫn dùng config snapshot và budget hiện có. Không tăng max attempts hoặc timeout trong phase. V3 giữ giới hạn 3 rounds thực tế và khóa phạm vi khi review. Không chạy Option C trước quyết định riêng, nên budget bổ sung mặc định **0 provider calls, 0 replans, 0 chi phí incremental**.
- Step timeout = min(thời gian còn lại của task, timeout registry của tool), không reset khi retry. Mặc định không retry side effect đã dispatch. Cho retry thủ công khi đã biết chưa dispatch/không có effect và kiểm lại quyền mới. Reconciliation coi UNCERTAIN là terminal cần user review, không tự replay sau restart. Cancel trước dispatch có thể chặn, sau dispatch chỉ cooperative. Không trình bày proof đã hủy nếu effect chưa rõ.
- Log `turnId,planVersion,operation,stepId,toolCode,requestId,state,reason,evidenceKind,elapsed,durationBucket,budget`. Không ghi raw input/proposal, cookie, token, profile path hay nội dung file. Query/text chỉ gửi cho Owner theo API hiện có. Các phần phí 0 trong audit và fixtures, live opt-in có cap tại [acceptance](../plans/nexa-acceptance-strategy.md).
