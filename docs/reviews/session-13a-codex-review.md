# Review độc lập Session 13A

**Quyết định Owner** — PARTIAL. Active manifest 1038/V14. Bàn giao của Session 13A cung cấp bằng chứng baseline và phân tích bảo mật. Attestation nối source, dependencies và build đến JAR đang vận hành vẫn còn thiếu. Git checkpoint chỉ xác nhận tập source đã review.

## Bằng chứng và giới hạn

- Active manifest xác định sequence 1038, migration 14. SHA-256 manifest là 1040523967f2d3382331ba545a6ec29c03b868e3ab455e091b526e1d29a65662. Đây là xác minh tệp cục bộ. Phiên chuẩn bị checkpoint không chạy launcher, JAR hoặc Windows Agent.
- Báo cáo 13A đối chiếu script launcher hiện tại và bản lưu. Điểm dùng EncodedCommand cũ của launcher và invocation của InstalledApplications là hai vị trí riêng. Bằng chứng AV và tình trạng artifact thiếu chưa chứng minh chung một nguyên nhân nếu thiếu bằng chứng liên kết.
- Trace helper có fixture redaction nhưng invariant tại biên serialization còn mở. Cần kiểm tra cả DTO được tạo trực tiếp trước khi nối helper vào runtime.
- Metadata deployment đã cũ cần được đối chiếu với active manifest trong follow-up riêng.

## Backlog bảo mật

| Mục | Điều kiện hoàn thành |
| --- | --- |
| P1 Trace serialization invariant | Loại bỏ đường bypass khi tạo DTO trực tiếp. Ràng buộc enum, code và ID đã xác thực tại biên serialization. Review P1 trước khi nối Trace helper vào runtime. |
| P2 Trace negative-test coverage | Bổ sung trường hợp sentinel có hình dạng hợp lệ, dữ liệu lồng và DTO tạo trực tiếp. Chứng minh trường nhạy cảm bị từ chối hoặc redacted ở biên. |
| P2 Canonical path và reparse points | Xác minh containment sau resolve, junction/symlink, thay đổi đường dẫn giữa check và use, và cleanup chỉ trong root đã xác thực. |
| Source-to-JAR provenance | Lập attestation với commit, dependency inputs, quy trình build, hash và artifact cụ thể. |
| Windows signing và AV posture | Đối chiếu chữ ký, nguồn artifact và sự kiện quarantine trước nghiệm thu native. |
| InstalledApplications EncodedCommand | Review invocation và script đóng gói dùng cho discovery ở phiên riêng. |
| Deployment metadata cũ | Đối chiếu metadata 1027/V13 với active manifest 1038/V14 và đề xuất xử lý riêng. |

[Báo cáo Session 13A](../sessions/session-13a-baseline-security-report.md) · [Gate canonical 13A](../plans/sessions/session-13a-baseline-security.md)
