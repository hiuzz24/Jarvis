# Session 10.2 — AI-first candidate

Trạng thái nghiệm thu **PARTIAL**. Candidate thay đường nhận diện của Chat bằng Qwen. Những tác vụ được Automation/Tools gửi bằng tool code và arguments vẫn qua API công cụ của Owner. Runtime chính và database sản xuất chưa được nâng cấp.

| Hạng mục | Trạng thái | Bằng chứng |
| --- | --- | --- |
| Audit và loại nhánh rule-first | PASS | Parser cũ chỉ nằm trong test source. Tìm call site trong main Server, Agent, Shared và Angular. Quick command chuyển sang Chat để Owner gửi với consent. |
| Proposal và validation | PASS | Strict JSON, từ chối duplicate keys và field lạ, kiểm tra registry, tham số, dependency và nguồn YouTube. Test fixture từ chối shell, tham số giả và trường nội bộ. |
| Policy, Approval, Owner và CSRF | PASS cho hồi quy kiểm thử | Từ chối proposal sai. Deny tạo zero dispatch trong fixture, Allow xác minh WebSocket result. AI proposal dùng Approval bắt buộc trong candidate, kể cả nơi đã có Trusted Scope. Direct Tools giữ policy cũ. Cần nghiệm thu lại Trusted Scope cho AI. |
| Offline, cancel và retry | PASS cho kiểm thử tích hợp | Provider disabled và Mock không tạo tool request. Endpoint cancel ngắt lượt đang chờ model. Idempotency trả cùng turn. Khi app catalog đang chuẩn bị, lưu plan để tiếp tục mà không gửi lại model. |
| Vòng suy luận | PARTIAL | Tối đa ba vòng và năm bước, persist usage từng lần. Bước sau lấy evidence đã xác minh. Không có vòng repair tự sửa tham số; chưa kiểm đủ recovery và multi-round trên thiết bị thật. |
| Context | PARTIAL | Owner/conversation/device, tối đa ba yêu cầu gần đây và bốn kết quả, 15 phút. Gửi đúng consent và bỏ kết quả nhạy cảm. Chưa kiểm thử đủ follow-up, correction, tóm tắt nội dung trang và vòng chọn khác. |
| Qwen gọi thật | PASS cho đường gọi | 20 lượt Character ban đầu, dữ liệu giả lập. Bản đầu Qwen Plus Character đúng 6/12 holdout, Flash Character đúng 2/4 development. Các kết quả dựa trên schema và route, không suy rộng sang toàn bộ khả năng ngữ nghĩa. |
| Qwen Plus | FAILED | Sáu thử nghiệm trả PROVIDER_AUTH. Owner xác nhận chưa có quyền model. Không có dữ liệu chất lượng planning từ model này. |
| Windows Agent pin | PASS | Turn 493abfb4-d152-4b8c-8b11-f7ec25b8f4dc dùng hai lượt Qwen, một Approval, xác minh pin 96% đang sạc. End-to-end 2736 ms. Poisoning/consent/zero dispatch có bằng chứng fixture. |
| Windows YouTube | FAILED | Cả lượt đầu và lượt với JAR cuối đều nhận phản hồi Qwen nhưng proposal bị từ chối SEMANTIC_PROPOSAL_INVALID. Không có Approval hay dispatch. Playback chưa được kiểm thử trên candidate. |
| Maven và Angular | PASS | Maven clean verify trên PostgreSQL riêng. Server 71 test với một live suite chạy riêng, Agent 16 test với hai bài wake word opt-in bỏ qua. Angular production build 11,4 giây. |
| Desktop executable và Voice | NOT VERIFIED | Công cụ computer-use lỗi khởi tạo kernel assets. Đường Chat qua API, Angular build và SSE/TTS tests được kiểm tra, executable và luồng microphone chưa được nghiệm thu. |
| Production readiness | PARTIAL | Candidate có SHA và đường cập nhật. Cần xác minh model reliability, Desktop, playback và rollback trên bản sao trước khi cập nhật runtime chính. |

Qwen Plus Character dùng 62.493 input và 1.378 output token trong 16 lượt đầu, trung bình 1.237 ms. Flash Character dùng 15.576 input và 454 output trong bốn lượt, trung bình 1.016 ms. Theo giá niêm yết Singapore, tổng 20 lượt đầu tương đương khoảng USD 0,0341 trước quota hoặc cache. Giá và hạn mức tài khoản cần đối chiếu trong Model Studio. [Giá Qwen Character](https://www.alibabacloud.com/help/en/model-studio/role-play).

## Phát hành

Candidate `session-10-2-ai-first`, sequence 1020, Flyway V12, tối thiểu V11. Migration tạo `semantic_runs` và cho phép nhiều dòng usage theo turn, giữ số liệu lịch sử. JARs và SHA ở release manifest. Source trước cập nhật nằm trong `source-before`. Evidence giữ cả kết quả lỗi và thành công.

Để thử trên bản sao có database và credential riêng, chuẩn bị launcher và chọn candidate, bật Cloud với `-Cloud -NoBrowser` nếu cần. Với runtime chính, chỉ lên V12 sau khi đã kiểm thử trên bản sao và có backup đã xác minh. Consent trong Chat áp dụng cho mọi câu Qwen. Runtime offline vẫn có Cancel và thao tác trực tiếp do Owner chọn trong Tools.

Nếu cần quay lại V11, dừng Server/Agent của candidate. Dùng bản dump V11 do launcher tạo để khôi phục sang database riêng, kiểm tra schema và dữ liệu, rồi chuyển cấu hình tới bản phục hồi cùng đúng cặp JAR và metadata release V11. Giữ database V12 làm bản đối chiếu để xử lý dữ liệu phát sinh sau update. Không dùng JAR V11 trực tiếp với schema V12. Source rollback cần đối chiếu checksum để tránh ghi đè các chỉnh sửa sau đó.

Xem [audit](../research/hardcoded-nlu-removal-audit.md) và [quyết định kiến trúc](../research/ai-first-agent-architecture.md).
