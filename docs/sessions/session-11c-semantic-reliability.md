# Session 11C — Semantic Intelligence & Execution Reliability

Candidate 1032/V14, PARTIAL. Baseline thực tế 1031/V14. Manifest 1030 và 1031 qua validator, payload 1031 khớp source và git apply --check --reverse của patch 1031 thành công. Candidate bảo toàn asset, animation và geometry Chibi. Không có migration mới.

## Sự cố và thay đổi

Log launcher-20261118-114756-982.log ghi active 1030 và turn 659c4a9f-81f3-4b0f-9014-e38ed0a22a36. Gemini gemini-3.5-flash-lite trả ACTION, tool browser_search_web và argumentFields query, searchEngine. Java dừng với GOAL_SHAPE trước Policy / Approval / Agent. Log đã lọc không lưu giá trị goal hoặc câu gốc, nên không thể gắn turn này tuyệt đối với câu được trích dẫn hoặc xác định chính xác trường lịch sử bị sai. Fixture thiếu allowPlayback tái hiện nhánh GOAL_SHAPE.

Proposal trong log:
```json
{"requestType":"ACTION","steps":[{"tool":"browser_search_web","argumentFields":["query","searchEngine"]}]}
```

Schema Gemini cũ không buộc các trường con của goal, trong khi Java yêu cầu đủ. Schema mới yêu cầu version và toàn bộ tám trường khi có goal. Validator ghi đường dẫn trường lỗi. Parser riêng cho phản hồi Gemini CHAT chấp nhận schema chat không có version, sau đó kiểm CHAT và không có plan.

Proposal QA đã qua kiểm tra:
```json
{"version":3,"requestType":"ACTION","message":"","goal":{"action":"SEARCH","browser":"brave","searchTarget":"game team đụt","searchContext":"youtube","output":"OPEN_RESULTS","allowOpenVideo":false,"allowPlayback":false,"ambiguous":false},"steps":[{"tool":"browser_open_in","arguments":{}}]}
```

Java sinh URL UTF-8 cho YouTube/Google từ typed goal, chỉ dùng browser_open_in đã đăng ký, chặn video reference, playback và browser sai. Agent dùng browser managed để kiểm HTTP 2xx và URL đích. Policy và Approval vẫn đứng trước dispatch. Kết quả xác minh trang điều hướng, không xác minh thứ hạng của kết quả. Bổ sung ngữ cảnh search thành công gần nhất theo Owner, hội thoại, thiết bị, provider và consent revision. Chỉ đưa browser, website và từ khóa làm reference cho lượt tiếp theo. Không thêm repair gọi Cloud. Invalid proposal kết thúc an toàn và có diagnostics, không tự chạy lại tác vụ.

Workspace trước đây hiển thị boilerplate reply và alert lỗi cùng lúc. UI mới chỉ hiển thị một thông báo cho lỗi đó và để mã trong chi tiết. WorkspaceState dùng chung ánh xạ lỗi với Ambient. Source và checksum từng file xem source-manifest.json, release.json, SHA256.txt.

| Hạng mục | Trạng thái | Bằng chứng |
|---|---|---|
| Maven clean verify / Agent | PASS | 112 Server gồm 3 skip và 17 Agent gồm 2 skip. 124 chạy thành công |
| Semantic planner fixture | PASS | game team đụt, game team dut, Minecraft + mods, Valorant, query có dấu &, Brave/Edge/Chrome enum, Google và YouTube. Từ chối thiếu trường, browser sai, playback ngoài scope và website ngoài danh sách |
| Security regression | PASS | Suite hiện có kiểm Owner/CSRF, consent revision, approval allow/deny, tool policy và voice replay |
| Brave và Edge thật | PASS phạm vi adapter | Probe qua ManagedBrowser kiểm executable đúng, tab ID, cùng URL và HTTP 200 cho game team đụt. Chrome không xuất hiện trong catalog |
| Angular, Tauri, Native WebView2 | PASS | 11A contracts và 11B Chibi native. Login, Workspace và cửa sổ Ambient thật, các phase còn lại theo fixture |
| Release | PASS sandbox | Hash, tamper, Owner gate, discovery và cài thử. DB/lifecycle giả lập |
| Gemini/Qwen thật | PARTIAL | 0 API calls thật. Mock regression PASS. Chưa đo cách diễn giải câu nguyên văn và follow-up với provider thật |
| Các phần còn lại | NOT TESTED | Toàn chuỗi live qua Approval, Google qua Agent, Chrome thực, playback thực, nút thử lại và ma trận câu hội thoại nhiều lượt theo yêu cầu |

## Release và rollback

Candidate nằm trong D:\jarvis\.local\nexa-session-11c-semantic-reliability. Rollback sau lần cài được duyệt: đóng Desktop, dừng đúng instance và xác minh hash của backup 1031. Khôi phục JAR, EXE, Angular, source và active manifest từ cùng backup. Khởi động và xác minh health, Agent, UI và Flyway V14 trước khi xử lý pending marker. Không có migration mới trong 11C nên rollback này không cần hạ schema.
