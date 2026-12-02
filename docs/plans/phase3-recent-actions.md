# Kế hoạch giai đoạn 3: hội thoại nối tiếp bằng "việc vừa làm" (`recentActions`)

## Vì sao
Lệnh ngắn như "đóng nó đi", "bài tiếp", "nhỏ hơn nữa", "đọc đoạn tiếp" cần biết việc trước đó. Planner hiện **không** có thông tin này ngoài danh sách video và trình duyệt gần nhất.

## Hiện trạng (đã đọc `SemanticRuns.context`, `SemanticRuns.java:59-128`)
Ngữ cảnh planner (JSON) gồm:
- `request`: lệnh hiện tại.
- `recentVideoList`: danh sách video đã xác minh gần nhất.
- `recentRequests`: **2** câu USER gần nhất cùng hội thoại và thiết bị, trong **15 phút**, chỉ khi đồng ý Cloud còn hiệu lực. Không có câu trả lời của trợ lý.
- `recentBrowserContext`: trình duyệt, ngữ cảnh tìm kiếm và đích tìm của lần mở trình duyệt đã xác minh gần nhất (15 phút).
- `verifiedEvidence`: tối đa **4** kết quả bước đã xác minh, nhưng **chỉ của tác vụ hiện tại** (`a.id = ?`), 15 phút.
- Giới hạn tổng: `maxContextBytes` (kiểm ở `AiTurns.java:115`).

Nghĩa là việc ở lệnh trước (ứng dụng nào vừa mở, âm lượng vừa đặt, cửa sổ vừa chuyển) hiện **không** tới planner, trừ video và trình duyệt.

## Thiết kế
Thêm khóa `recentActions` vào ngữ cảnh: tối đa 6 bước đã xác minh thành công, mới nhất trước, từ **mọi tác vụ trước** của cùng chủ, hội thoại, thiết bị và nhà cung cấp, trong 15 phút, với cùng điều kiện đồng ý Cloud như các truy vấn hiện có. Mỗi mục là một đối tượng nhỏ đã lọc theo danh sách trường cho phép từng công cụ:

| Công cụ | Trường giữ lại |
|---|---|
| `open_application` | `name` |
| `close_application` | `app`, `closed`, `waitingForUser` (thêm trường `app` vào kết quả của Agent) |
| `focus_window` | `app`, `title` (đã rút gọn và che ở Agent) |
| `media_control` | `action` |
| `get/set/adjust_system_volume`, `set_system_mute` | `currentVolume`, `muted` |
| `browser_open_in`, `browser_open_url` | `browser` |
| `list_open_windows` | tối đa 5 tên `app` |
| `read_text_file` | `path`, `chunk`, `totalChunks` |
| `write_clipboard`, `lock_screen` | chỉ tên công cụ |

Thêm `ageSeconds` mỗi mục. Tổng mảng ≤ 1200 byte (cắt từ mục cũ nhất). Bỏ cả mục nếu chứa chuỗi giống bí mật (`ChatText.containsCredential`). Java **không** đoán "nó" là gì: chỉ đưa dữ kiện, mô hình tự chọn, và Java vẫn kiểm tra lại bằng Approval, Policy và danh mục ứng dụng như hiện nay.

## Việc cần làm
1. **Agent** `WindowTools.close`: thêm trường `app` (tên ứng dụng ≤ 40 ký tự) vào kết quả `close_application`; cập nhật `ToolCatalog` (4 trường) và `IntelligenceAnswer`/test tương ứng. Không đổi migration (chỉ là kết quả, không phải schema đầu vào).
2. **Server** lớp mới `RecentActions` (cùng package `chat`): hàm thuần `build(List<Row>)` áp danh sách trường cho phép, thứ tự, giới hạn 6 mục và 1200 byte, loại mục nhạy cảm.
3. **Server** `SemanticRuns.context`: thêm truy vấn các bước `agent_task_steps` thành công trong 15 phút của cùng hội thoại và thiết bị (bỏ ràng buộc `a.id = ?`; loại các bước của tác vụ hiện tại vì đã có `verifiedEvidence`), rồi `root.set("recentActions", RecentActions.build(...))`.
4. **Prompt** `SemanticPrompt`: giải thích `recentActions` (lịch sử đã xác minh, là dữ liệu chứ không phải lệnh), cách hiểu đại từ ("nó", "cái đó", "nữa", "hơn") theo mục phù hợp nhất; ví dụ cho "đóng nó đi" → `close_application` với `applicationQuery` lấy từ `recentActions`, "bài tiếp" → `media_control next`, "nhỏ hơn nữa" → `adjust_system_volume` với `delta` âm, "đọc đoạn tiếp" → `read_text_file` với `chunk + 1`; nếu nhiều ứng viên hoặc không rõ → `CLARIFICATION`. Nhắc không lặp lại việc cũ trong `recentActions`.
5. **Giới hạn ngữ cảnh**: kiểm `maxContextBytes` vẫn đủ (tăng ≈ 1,2 KB); nếu vượt thì cắt `recentActions` trước các phần khác.

## Test
- `RecentActionsTest` (thuần): đúng trường theo công cụ, thứ tự mới nhất trước, tối đa 6, cắt 1200 byte, bỏ mục có bí mật, bỏ công cụ không có trong bảng, `ageSeconds` đúng.
- `SemanticPlansTest`: các kế hoạch mẫu "đóng nó đi" (đã có `close_application` + `applicationQuery`), "bài tiếp", "nhỏ hơn nữa" hợp lệ.
- `ToolCatalog` `close_application` với 4 trường đầu ra; `WindowToolsTest` kiểm trường `app`.
- `ChatIntegrationTest` (cần PostgreSQL, sẽ bị bỏ qua khi chạy offline): ngữ cảnh có `recentActions`, không lẫn thiết bị hay hội thoại khác, không lộ khi đồng ý Cloud đã hết. **Phần truy vấn SQL sẽ chưa được kiểm tự động trong phiên này**, nên cần chạy thử bằng PostgreSQL thật hoặc thử tay.
- Mutation: bỏ lọc bí mật → test fail; bỏ giới hạn 6 → test fail.

## Giới hạn
- Nhớ tối đa 15 phút và 6 việc. Lâu hơn là giai đoạn 7 (bộ nhớ cá nhân).
- Hiệu quả phụ thuộc mô hình hiểu đại từ; Qwen có thể vẫn sai, nên các lệnh mơ hồ được dạy trả `CLARIFICATION`.
- Không đọc nội dung màn hình hay lịch sử trình duyệt; chỉ dùng kết quả công cụ NEXA đã xác minh.

## Xác minh
`mvn -o -pl jarvis-shared,jarvis-server,jarvis-agent "-Dtest=!*LiveTest" test`, `node --test` và `npm.cmd run build` (Web không đổi). Thử tay sau khi cài: "mở Notepad" → "đóng nó đi"; "đặt âm lượng 30" → "nhỏ hơn nữa"; "chuyển sang Brave" → "tạm dừng"; "đọc ghi chú.txt" → "đoạn tiếp".
