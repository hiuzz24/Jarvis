# ADR NEXA Agent Core

**Trạng thái:** Đề xuất chờ Owner duyệt, 25/11/2026. **Quyết định đề xuất:** B, simplified semantic planner trên engine hiện có. Dùng A cho projection và baseline trước khi thay contract. Hoãn vòng lặp mở rộng C.

## Bối cảnh và lựa chọn

Runtime được cài là 1038/V14. Lỗi goal, argument, dependency và context cho thấy nhiều lớp biểu diễn cùng một intent. Bước chọn video đã dùng observation có thật nhưng text, cards và completion chưa dùng một projection duy nhất. Xem [bằng chứng](../audit/nexa-incident-root-causes.md).

| Tiêu chí | A. Ổn định tại chỗ | B. Đơn giản hóa contract | C. Iterative agent |
|---|---|---|---|
| NLU và tổng quát hóa | Cải thiện fixture nhanh, alias và prompt đặc thù còn nhiều | Operation, constraint và source span độc lập ngôn ngữ, dùng cùng flow với truy vấn chưa biết | Linh hoạt trước observation mới, khó nhất khi goal ngầm thay đổi |
| Reliability và security | Ít thay đổi, giữ Policy, còn drift giữa goal/args và text | Một canonical goal, typed binding, policy từng bước và hậu điều kiện từ receipt | Nhiều nhánh failure/replay hơn, cần capability budget ở mỗi vòng |
| Bảo trì và mở rộng tool | Thêm ngoại lệ phải sửa nhiều lớp | Catalog có schema, pre/postconditions, risk, adapter và verifier. Java sinh metadata | Registry vẫn cần, cộng thêm evaluation/observability cho nhiều vòng |
| Độ phức tạp và migration | Thấp, phù hợp xử lý kết quả hiển thị ngay | Trung bình đến lớn, chia theo contract và lazy migration v3 | Cao nhất, cần giới hạn state, tokens, inject/replan và quan sát mới |
| API và latency | Một lượt lập plan và retry/review hiện hành | Mục tiêu một planner call, can đo token giảm. Không thêm gọi mặc định | Latency và chi phí tăng theo vòng, dễ làm cạn quota |
| Hardware và providers | Hợp 16 GB RAM, GTX 1650 4 GB, Gemini/Qwen như hiện tại | Tương tự A, không cần GPU/cloud mới. Giữ adapter JSON của hai nhà cung cấp | Chi phí chính là session Chrome/Java giữ lâu và calls cloud, không cần GTX mới nhưng cần đo RAM |
| Testability và quan sát | Fixture legacy, raw logs rời rạc | Contract fixture cho hai provider, execution record nối từ step đến UI | Phải mô phỏng graph nhiều chuyển trạng thái, run budget và cancellation |
| Rollback | Đổi JAR/UI cùng V14 | Canary theo server flag, v3 đọc được, không rewrite DB | Khó nếu pending task có state review mới, yêu cầu compatibility riêng |

## Quyết định và hệ quả

1. Giữ Java 21, Spring Boot, PostgreSQL V14, Angular, Tauri, tool adapters, DPAPI, WebSocket và SSE. Không thay engine, UI visual hoặc stack voice.
2. Backend sở hữu mọi action có hiệu lực. Model quyết định intent/slots hợp lệ. Dùng SemanticPlans làm điểm normalize/compile với hai decoder trong giai đoạn chuyển, GoalPolicy và ToolPolicy tiếp tục kiểm tra độc lập. Không cho model ghi danh tính executable, UUID, URL kết quả, permission, outcome hoặc retries.
3. Dùng một record có kiểu chiếu từ task step/receipt để trình bày và đánh giá goal trước khi thay planner. Sửa nhất quán theo evidence, xây dựng hai nhánh v3/v4 hướng tới cùng executable representation.
4. Default vẫn serial. Review hiện hành v3 còn chạy trong scope cũ sau khi thêm bound action/capability và consent revision. Tắt review cho v4. Mọi đề xuất iterative có failure recovery là ADR riêng sau 13G.
5. Arch gate 13A xác minh provenance. Gate chạy artifact Windows tách riêng và đang BLOCKED. Native playground nhận PID chỉ xác nhận gửi URL. Extension, media integration mới, kế hoạch gọi AI thật, schema migration ngoài V14 hoặc cài production đều cần quyết định Owner riêng.
6. Quyết định rollout dựa trên gate theo tầng, fixtures với Qwen/Gemini, kết quả chống widening, UAT Windows và đo latency/RAM. Cùng V14 dùng rollback artifact/feature flag, không reset DB. Xem [contract](nexa-agent-contracts.md) và [kế hoạch](../plans/nexa-master-implementation-plan.md).
