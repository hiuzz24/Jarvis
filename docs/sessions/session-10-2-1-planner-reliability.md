# Session 10.2.1 — AI Planner Reliability

## Điểm xuất phát và nguyên nhân

Candidate 10.2 gọi Qwen Character qua Alibaba Singapore, OpenAI-compatible Chat Completions, non-streaming, JSON được yêu cầu bằng prompt. Runtime chính thuộc 10.1.1 và Flyway V11.

Trong log YouTube 10.2, Qwen đã trả lời nhưng proposal bị từ chối. Không có bản ghi response body, finish reason hay hash schema của hai lượt đó. Không thể truy nguyên trường gây lỗi hoặc kết luận truncation riêng cho hai lượt. Evidence 10.2 còn giữ các mẫu synthetic sau.

| Nhóm mẫu 10.2 | Rejection quan sát được trong proposal |
| --- | --- |
| Plus Character pin, RAM, truy vấn gốm | Thiếu `dependsOn` theo contract giai đoạn đầu, dù action đơn có tool phù hợp. |
| Plus Character RAM theo process và volume | ID dạng số bị regex cũ từ chối. |
| Plus Character hàng không | Chọn appKey Brave không có trong schema, thiếu browser ở bước điều hướng. |
| Plus Character đồng hồ cơ | AppKey Firefox không có trong schema, đi qua tab không được xác minh, có chuỗi tham chiếu URL/tab tự đặt. |
| Plus Character Krita | `NO_ACTION` mang một executable step. |
| Plus Character video thứ hai thiếu ngữ cảnh | URL giả và không có verified result reference. |
| Flash Character pin | Request type và tên tool ngoài hợp đồng. |
| Flash Character hàng không | Tự tạo installation ID và fingerprint, chuỗi tabId và URL động không hợp lệ. |

Ca đã có raw là JSON hợp lệ. Lỗi gồm contract mismatch, chọn capability sai và thiếu provenance. Các log lịch sử không chứng minh lỗi adapter hay output truncation. Candidate mới lưu model, finish reason, usage, mã validator và timestamps. Runtime log không ghi nội dung người dùng, credentials hoặc proposal. Chỉ bộ synthetic có proposal lưu để phân tích.

Lượt Windows 10.2.1 đầu phát hiện thêm lỗi thực thi độc lập với model. Kế hoạch đợi browser catalog được persist ở RESOLVING, nhưng AgentTasks không chuyển sang EXECUTING sau khi tạo các bước. Worker thấy lại pending plan sau mỗi bước và append lần nữa, gây TASK_STEP_LIMIT sau hai thao tác thành công. Bản sửa tiêu thụ pending plan trong cùng transaction ghi bước, và kết thúc các trạng thái lỗi nhất quán.

## Hợp đồng model và Java

Catalog rút từ các tool enabled và schema wire thực trong ToolCatalog. Bỏ metadata lặp, liệt kê toàn bộ khả năng, không phân loại câu để lọc tool. Các trường browser identity, mode và managed tab là dữ liệu Java resolve. Step ID có thể bỏ qua. Reference `previous` ràng buộc trực tiếp bước tìm YouTube ngay trước đó. `recent` đọc evidence có scope conversation/device, TTL 15 phút. Java vẫn kiểm typed selector, provenance, kết quả, URL, identity và permissions sau khi resolve.

JSON mode chính thức cho các model được tài liệu liệt kê, cấu hình planner qua `JARVIS_AI_PLANNER_MODEL` độc lập model được chọn trong Chat. Với workspace hiện có, ứng viên chạy E2E bằng Plus Character qua prompt JSON, chưa xác nhận native tool calls. Adapter từ chối finish reason length. Repair duy nhất bỏ cặp code fence JSON đầy đủ trước strict parse, giữ nguyên tool, tham số và semantics. Nếu proposal sai cấu trúc hoặc sai quyền, không tự thử lại hay chạy parser cũ.

Giữ Approval bắt buộc cho AI. Threat model gồm prompt injection và model hiểu sai ý đồ, trong đó kết quả còn đúng schema chưa đủ để kế thừa quyền tự chạy. Model không nhận quyền quyết định grant. Các nút Tools vẫn có Trusted Scope do Owner cấp và scope được kiểm theo policy hiện hành. Test fixture xác nhận AI vẫn cần Approval với grant tồn tại, Deny không dispatch và sau revoke không tạo execution.

## Model audit trực tiếp

| Model | Request mode | HTTP | Kết quả synthetic đầu vào giống nhau |
| --- | --- | --- | --- |
| qwen-plus-character | Prompt JSON | 200 | Finish stop, 2.042 input / 56 output, 1.525 ms. Hai bước đúng tool, Brave, query và RANDOM. |
| qwen-flash-character | Prompt JSON | 200 | Finish stop, 2.029 input / 52 output, 656 ms. Thiếu query, đưa URL rỗng cùng reference và đặt RANDOM sai trường. Java từ chối. |
| qwen-plus | JSON Object, non-thinking | 403 | PROVIDER_AUTH. Không retry. |
| qwen3.7-plus | JSON Object | 403 | PROVIDER_AUTH. Không retry. |
| qwen3.8-flash | JSON Object | 403 | PROVIDER_AUTH. Không retry. |

Endpoint mặc định từ cấu hình phiên thử là `https://dashscope-intl.aliyuncs.com/compatible-mode/v1/chat/completions`. 403 không chứng minh API thiếu hỗ trợ. Workspace chưa xác nhận quyền model. Không thay đổi model production. [Alibaba Function Calling](https://www.alibabacloud.com/help/en/model-studio/qwen-function-calling), [Structured Output](https://www.alibabacloud.com/help/en/model-studio/qwen-structured-output), [Qwen Character](https://www.alibabacloud.com/help/en/model-studio/role-play).

Catalog hiện 6.651 byte, hướng dẫn 1.976 byte, context rỗng với câu thử 173 byte. Verified observations ở lượt đầu rỗng. Provider chỉ báo input token tổng, không tách từng phần. Trung bình lịch sử của Plus Character là 3.906 input token. Câu synthetic hiện 2.042 input token, giảm khoảng 48% so với trung bình lịch sử, chưa phải đo A/B trên cùng corpus. Với context và evidence từ cùng hội thoại, từng vòng Windows ghi 2.576–2.833 input token. Usage được lưu cho cả proposal bị validator từ chối.

## Windows và nghiệm thu

| Kiểm thử | Kết quả |
| --- | --- |
| YouTube Windows, JAR cuối | PASS cho validated plan, retrieval, hai Approval và mở Brave. Turn 0914ba97-16ee-4914-a39e-44e8bfa9f0f6, 5 kết quả, mở URL có ID MdTbK1p0-X8 trong 10,35 giây. Task chỉ có 2 bước SUCCEEDED và kết thúc PARTIALLY_SUCCEEDED. Playback NOT VERIFIED. |
| YouTube owner | Query tổng quát, model không yêu cầu giới hạn kênh, nên không thể tuyên bố tất cả kết quả thuộc một kênh cụ thể. Java xác minh URL là phần tử của bộ kết quả Agent. |
| Pin/RAM, review và consent | PASS ở Windows. Logs giữ từng round model, tool evidence và usage. |
| Follow-up | FAILED ở live. Lượt fixture kiểm nguồn typed reference, chưa thay cho live follow-up. |
| Offline, invalid output, Approval và Trusted Scope/Revoke | PASS trong test tích hợp. Không có dispatch trước Approve. |
| Maven | BUILD SUCCESS, Server 74 test, live suite chạy riêng. Agent 16 test, 2 wake word opt-in bỏ qua. |
| SSE/TTS | Regression fixture PASS. Desktop TTS live NOT VERIFIED. |
| Candidate rollback | PASS database và Server độc lập, V11 -> V12 giữ probe data, pg_dump V11 phục hồi vào database riêng, JAR V11 health UP và probe vẫn có. DB V12 nguyên trạng. |
| Desktop executable | NOT VERIFIED. CUA lỗi kernel assets, chưa thử app đã cài với candidate. |

Bài thử trên database riêng sử dụng Qwen thật, Owner riêng, Agent thật. Kiểm tra Idempotency-Key không tạo thêm một turn, consent tắt trả 400 trước Cloud. Pin 100% trong 3,30 giây, RAM 13,5/15,8 GiB trong 4,42 giây. Mỗi tác vụ dùng hai lượt model và một Approval. SSE/TTS qua regression fixture, chưa chạy TTS live trên Desktop.

Câu nối tiếp chọn video thứ hai bị từ chối tại validation trước dispatch. Proposal gốc của runtime không được lưu. Vì vậy nguyên nhân trường cụ thể của lượt follow-up chưa xác định và kiểm thử follow-up vẫn FAILED. Một phép thử model riêng dùng query chưa thấy trong unit fixture kiểm provenance của `previous`, không được tính như live holdout.

Desktop executable NOT VERIFIED. Công cụ computer-use lỗi khởi tạo kernel assets. UI và runtime chính không được dùng trong bài thử. Tổng thể PARTIAL, giữ 10.1.1 hoạt động.

Đã dùng 12 lượt Qwen đã được đồng ý. Ba lượt HTTP 403 không trả usage. Chín lượt HTTP 200 ghi 21.531 input và 447 output token. Quota, cache và phí ghi nhận cần đối chiếu trong Model Studio.

## Stage và rollback

Manifest `session-10-2-1`, sequence 1021, Flyway V12, tương thích nâng từ V11. V12 giống candidate 10.2. Server/Agent SHA-256 trong manifest. Candidate là bản thử, không tự nâng runtime chính hay database.

Thử trên môi trường riêng. Sau khi có backup V11, quy trình rollback là dừng Server/Agent của candidate, phục hồi dump sang database riêng, kiểm tra schema và dữ liệu, rồi trỏ đúng cặp artifact V11 vào bản đã phục hồi. Giữ database V12 để đối chiếu dữ liệu phát sinh. Source trước thay đổi và SHA của source mới nằm cạnh manifest.
