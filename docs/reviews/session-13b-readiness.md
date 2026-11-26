# Session 13B — Readiness review

**Quyết định Owner** — CONDITIONAL GO cho B1–B3 offline. Session 13A giữ PARTIAL. Owner duyệt chính xác danh sách checkpoint trước khi tạo branch, stage hoặc commit. Việc thực thi 13B bắt đầu sau khi checkpoint hoàn tất và Owner giao phiên riêng.

## Phạm vi đã duyệt

- Giữ Option B — Simplified Semantic Planner, Java execution engine, Policy, Approval, Windows Agent, Spring Boot và Gemini/Qwen adapters hiện có.
- B1 chốt operations, metadata, snapshot DTO v3 và capability schema. B2 xây strict v4 parse, exact source span và descriptor dựa trên capability của adapter. B3 so sánh normalized v3/v4 bằng fixtures của cả hai provider, giữ mặc định v3 và v4 shadow không dispatch. Nghiệm thu B-T1–B-T3 theo canonical spec.
- Giữ canonical DAG 13A–13G và ưu tiên 13B. Session 13C chờ gate của cả 13B và 13D.
- Giữ P1 trace serialization ở backlog 13A. Trace helper chỉ vào runtime sau khi P1 được xử lý và review.

## Research overlay

| Nguồn | Bài toán và phần đã có | Phần mới, module và độ phức tạp | Tác động bảo mật và nghiệm thu | Quyết định |
| --- | --- | --- | --- | --- |
| OpenClaw effective policy và tool bundle preparation | Planner chỉ thấy capability thực. B1–B3 đã có descriptor dựa trên adapter, strict parse và shadow không dispatch. | B4 chiếu admission theo ToolRegistry, ToolCatalog và snapshot từng thiết bị, thêm freshness, REQUIRES_DISCOVERY và bằng chứng theo mode. SemanticPlans, registry/catalog và provider fixtures. Độ phức tạp trung bình. | Snapshot thiếu hoặc cũ có thể làm planner thấy capability sai. Policy và Approval vẫn quyết định tại dispatch. B-T4 kiểm tool disabled, thiếu device advertisement, snapshot cũ, revoke sau parse và không phát sinh side effect. | Hoãn B4/B-T4 để Owner duyệt riêng. Giữ B-T3. OpenClaw dùng làm tài liệu tham khảo kiến trúc. |

## Gate bàn giao

Owner duyệt candidate manifest và NUL list đã xác minh trên đĩa. Checkpoint ghi nhận source đã review. Phiên riêng nhận commit checkpoint, prompt bàn giao và giới hạn B1–B3 offline. Trạng thái hiện tại chưa cấp quyền triển khai, chạy Cloud hoặc deploy.

[Đặc tả 13B](../plans/sessions/session-13b-semantic-core.md) · [Đề xuất B4/B-T4](../research/proposals/sessions/session-13b-semantic-core.md) · [Phân tích OpenClaw](../research/openclaw-architecture-analysis.md)
