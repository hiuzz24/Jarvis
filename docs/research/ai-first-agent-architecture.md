# Quyết định kiến trúc AI-first — Session 10.2

## Luồng xử lý

```mermaid
flowchart LR
    A[Chat / Desktop / transcript] --> B[Owner, consent, quota]
    B --> C[Qwen semantic proposal]
    C --> D[Java schema and registry validation]
    D --> E[Persisted task and scoped evidence]
    E --> F[Policy and Approval]
    F --> G[Windows Agent]
    G --> H[Verified result]
    H --> I[Chat and TTS]
    H --> C
```

Qwen nhận capability catalog từ Tool Registry và ngữ cảnh đã giới hạn, trả về CHAT, ACTION, CLARIFICATION hoặc NO_ACTION. Java xác minh kiểu, giới hạn, tool registry, dependencies và tham chiếu, sau đó điều phối tuần tự. Native function calling không cần thiết với hợp đồng này. SQL trạng thái, quyền, model response và tool evidence là các dữ liệu khác nhau. Các bước chi phối trạng thái thực được xác minh từ Agent.

## Nguồn và quyết định

| Nguồn | Snapshot và license | Áp dụng |
| --- | --- | --- |
| LangChain4j | [ToolService và tests](https://github.com/langchain4j/langchain4j/tree/f77caec1f39b4cdc30f489bb180cd557a1962362/langchain4j), Apache-2.0. [PR 6973](https://github.com/langchain4j/langchain4j/pull/6973), [issue 6974](https://github.com/langchain4j/langchain4j/issues/6974) | Tách tool execution, lỗi và lưu context khỏi model. Scope context do ứng dụng quyết định. |
| Spring AI | [DefaultToolCallingManager và tests](https://github.com/spring-projects/spring-ai/tree/4cce4caa9653092624b20ae1113633b3ad97d256/spring-ai-model), Apache-2.0. [Issue 4348](https://github.com/spring-projects/spring-ai/issues/4348), [commit sửa](https://github.com/spring-projects/spring-ai/commit/b059cdf91229a2ff34cbfecf2dbe113cb2f073d6) | Tool name phải đi qua resolver và output ở role dữ liệu. Giữ Java validation và Approval do ứng dụng sở hữu. |
| MCP Java SDK | [SDK](https://github.com/modelcontextprotocol/java-sdk/tree/79c74be6cd72cc68bca777b57678f40efc828111), MIT. [PR 420 có source và integration tests](https://github.com/modelcontextprotocol/java-sdk/pull/420/files) | Tách discovery và execution. Registry có schema và metadata, transport Windows hiện có phục vụ điều phối. |
| Browser Use | [Agent service](https://github.com/browser-use/browser-use/blob/4b5b1b0aa0ab45a1d6a2a31984d37d3e748c0134/browser_use/agent/service.py), MIT. [PR 6418 có judge tests](https://github.com/browser-use/browser-use/pull/6418/files) | Tuyên bố hoàn tất phải dựa trên evidence. Phân biệt điều hướng thành công với playback đã xác minh. |
| LangGraph | [ToolNode và tests](https://github.com/langchain-ai/langgraph/tree/41fb001df9313d5edb5aaac32851d894b1750a1b/libs/prebuilt), MIT. [Issue 6626](https://github.com/langchain-ai/langgraph/issues/6626), [PR 9698](https://github.com/langchain-ai/langgraph/pull/9698/files) | Approval có điểm dừng bền vững. Giới hạn vòng và giữ sự kiện theo từng turn. |

Giữ Spring Boot, Task Planner và Windows protocol hiện tại giảm số lớp vận hành. Đổi lại Java chịu trách nhiệm cập nhật schema, kiểm thử model và kiểm soát giới hạn. Không nhập mã nguồn hoặc dependency từ các repo nghiên cứu.

## Qwen

Hai model Character đều gọi được ở endpoint cấu hình khi key được trim trong tiến trình. Tài liệu Character không xác nhận JSON Schema hoặc native function calling. Tài liệu structured output nêu hỗ trợ JSON Object cho Qwen Plus ở chế độ non-thinking. Sáu lượt `qwen-plus` trả lỗi xác thực trên credential hiện tại, nên quyền truy cập và chất lượng planning của model đó chưa được xác minh. Các bản ghi Character dùng hợp đồng JSON qua prompt và Java strict validation. [Qwen Character](https://www.alibabacloud.com/help/en/model-studio/role-play), [Alibaba structured output](https://docs.modelstudio.console.alibabacloud.com/en/model-studio/qwen-structured-output).

| Model Singapore | Context | Giá niêm yết triệu token input/output |
| --- | --- | --- |
| qwen-plus-character | 131.072 | USD 0,50 / 1,40 |
| qwen-flash-character | 32.768 | USD 0,05 / 0,40 |

Giá là mức công bố. Quota thực tế và số tiền ghi nhận cần đối chiếu trong workspace Alibaba. [Thông số và giá Character](https://www.alibabacloud.com/help/en/model-studio/role-play).
