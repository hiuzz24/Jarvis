# Handoff riêng — Session 13B Semantic Core offline

Bạn là kỹ sư triển khai Session 13B tại D:/jarvis. Chỉ bắt đầu khi Owner đã duyệt checkpoint và giao phiên riêng, kèm commit checkpoint trên nhánh nexa/session-13b-semantic-core. Nếu thiếu một trong hai điều kiện, dừng và báo lại. Xác minh repo, HEAD, những thay đổi ngoài phạm vi và active manifest 1038/V14 trước khi sửa.

Đọc canonical 13B, ADR/master handoff hiện hành và hai tài liệu review. Giữ Option B — Simplified Semantic Planner và canonical DAG 13A–13G. Phạm vi chỉ B1–B3, B-T1–B-T3 offline.

1. B1 chốt bảng operations, metadata, snapshot DTO v3 và schema capability theo tool/adapter thực.
2. B2 thực hiện strict v4 parse và xác minh exact source spans, giữ semantics tương thích v3. Descriptor lấy capability của adapter. V4 chỉ shadow và không dispatch.
3. B3 dùng golden fixtures Gemini/Qwen để đối chiếu normalized v3/v4 offline. Ghi kết quả strict validation, holdouts, compatibility và các gap trong canonical session report. Ghi cách rollback về v3 theo canonical spec.

Giữ Java execution engine, Policy, Approval, Windows Agent, Gemini/Qwen adapters và Spring Boot. Hoãn B4/B-T4. OpenClaw chỉ dùng làm tài liệu tham khảo. Giữ Trace helper ngoài runtime đến khi P1 được xử lý và review. Không chạy Cloud API, launcher, release deployment hoặc DB migration trong phạm vi này.

Dừng ở báo cáo Session 13B. Session 13C cần đạt cả gate 13B và 13D và có giao phiên riêng từ Owner.

[Đặc tả 13B](../../plans/sessions/session-13b-semantic-core.md) · [Review 13A](../../reviews/session-13a-codex-review.md) · [Readiness 13B](../../reviews/session-13b-readiness.md)
