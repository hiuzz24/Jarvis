# Session 03B · Xác minh Qwen Cloud

Ngày kiểm tra 12/11/2026 trên Windows. **MOCK PASS · QWEN PLUS CHARACTER VERIFIED · QWEN FLASH CHARACTER VERIFIED.**

## Cấu hình và kết quả gọi thật

D:\jarvis và D:\Nexa chưa có note.env đã lưu. Lần kiểm tra lấy DASHSCOPE_API_KEY có sẵn trong môi trường và đặt QWEN_API_KEY cho tiến trình Java. scripts/start-server.ps1 hỗ trợ cả hai tên biến và có thể đọc file local được chỉ định qua -QwenEnvFile.

Region Singapore (ap-southeast-1). Base URL đã xác minh qua Chat là https://dashscope-intl.aliyuncs.com/compatible-mode/v1, gửi POST tới /chat/completions. [Base URL của Alibaba Model Studio](https://www.alibabacloud.com/help/en/model-studio/base-url) · [Tài liệu Qwen Character](https://www.alibabacloud.com/help/en/model-studio/role-play)

| Model | UTC | HTTP | Latency | Input | Output | Kết quả |
| --- | --- | ---: | ---: | ---: | ---: | --- |
| qwen-plus-character | 01:43:29 | 200 | 969 ms | 52 | 2 | QWEN PLUS CHARACTER VERIFIED |
| qwen-flash-character | 01:43:31 | 200 | 229 ms | 66 | 2 | QWEN FLASH CHARACTER VERIFIED |

Mỗi model nhận một lượt “Reply with OK.”, giới hạn 32 token đầu ra. Lượt Flash dùng ngữ cảnh Qwen đã lưu của lượt Plus trong cùng hội thoại. Hai lượt thành công và hiển thị lại sau khi đổi model rồi tải lại trang.

Owner xác nhận Free Quota Only đã bật và cả hai model còn quota trước khi gọi. Hai phản hồi báo tổng cộng 122 token. Số quota còn lại và mục billing của tài khoản chưa được đối chiếu trực tiếp. [Free Quota Only](https://www.alibabacloud.com/help/en/model-studio/new-free-quota)

## Kiểm thử

| Hạng mục | Kết quả |
| --- | --- |
| Baseline | Maven và Angular build PASS trước khi sửa. |
| Maven clean verify | **30 PASS**, 0 fail, 0 skip. PostgreSQL 16.14 tạm áp dụng V1–V4. Test bao gồm allowlist, thiếu key, payload text-only, timeout, quota, trạng thái từng model, chat persistence, CSRF, pairing, approval và regression Session 00–03. |
| Angular production build | **PASS**. |
| Windows, Edge và Agent | **MOCK PASS**. Health UP qua Angular, Agent ONLINE, chat Mock và SSE hoạt động. Deny trong cả Mock và chế độ Qwen giữ nguyên danh sách tiến trình Notepad. Lệnh Qwen được nhận diện cục bộ khi Cloud tắt. |
| Windows Allow | **PASS** qua Agent. Tool History trả SUCCEEDED và PID 30388. Windows có cửa sổ Notepad thuộc tiến trình 21048, vốn đã chạy từ Session 03. Lần này xác minh dispatch và khởi tạo tiến trình. [Bằng chứng cửa sổ mới ở Session 03](evidence/session-03-chat-notepad.json) |
| Windows Cloud | **PASS** với hai HTTP 200, cập nhật trạng thái từng model, đổi model trong cùng hội thoại và tải lại vẫn có cả hai lượt. Khi tắt Cloud, Chat hiện lỗi unavailable. |

## Bảo mật và phạm vi

- Payload Qwen chỉ chứa model, thông điệp văn bản, giới hạn token và cấu hình stream. Adapter từ chối phản hồi chứa native tool call.
- Câu lệnh Notepad khớp nguyên câu Owner gửi. Tool Registry, Policy, Approval và Dispatcher xác thực và thực thi như Session 02. Nội dung AI chỉ được hiển thị dưới dạng văn bản.
- Kiểm tra giá trị thực của key trong source thay đổi, bundle Angular và log kiểm thử cho kết quả 0 khớp. Thư mục dự án chưa có Git, nên các file thay đổi và Flyway V1–V4 được đối chiếu bằng SHA-256. Các bài kiểm thử dùng PostgreSQL tạm và Agent ghép nối riêng.
- Lỗi timeout, quota và xác thực đã được mô phỏng. Hai lượt thật xác minh hội thoại thành công. Hành vi lỗi trên tài khoản Alibaba chưa được thử trực tiếp.

## File thay đổi

- Server Chat gồm AiProvider.java, AiProviders.java, AiTurns.java, AiWorker.java, ChatController.java, ChatText.java, MockAiProvider.java và QwenCloudProvider.java. Cấu hình nằm trong application.yml.
- Angular gồm chat-service.ts, chat.html và chat.ts.
- Kiểm thử gồm AiProviderTest.java, ChatIntegrationTest.java, session-03.cjs và windows-harness.cjs.
- Khởi động và tài liệu gồm start-server.ps1, .gitignore, README.md, api-contract.md và báo cáo này.

## Đề xuất Session 04 · Cloud Voice Assistant

1. Dùng nút nhấn để nói và hiển thị transcript cho Owner duyệt. Thử qwen-audio-3.1-asr-flash-message với đoạn tiếng Việt ngắn sau khi xác nhận quyền model và quota Singapore.
2. Đưa transcript đã duyệt vào Chat hiện có. Lệnh Notepad vẫn đi qua cùng quy trình Allow/Deny.
3. Phát câu trả lời qua qwen-audio-3.1-tts-flash sau khi Owner bật phát giọng. Đo thời gian phản hồi và thử ngắt phát trước khi mở rộng sang qwen-audio-3.1-asr-flash-streaming hoặc TTS Plus.
4. Kiểm thử với audio mẫu và provider giả lập. Xác minh quyền microphone, đồng ý gửi audio, timeout, giới hạn quota và hành vi khi mất kết nối trước khi gọi thật.
