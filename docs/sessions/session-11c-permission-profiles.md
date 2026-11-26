# Session 11C — Quyền theo phạm vi và profile trình duyệt

Candidate **1033/V14**, trạng thái **PARTIAL**. Baseline thực tế là active 1032/V14. Manifest và SHA-256 của 1032 được xác minh. Cài 1033 trong sandbox, production giữ active 1032.

## Nguyên nhân

Cloud Consent ALWAYS lưu theo Owner, provider, policy, phạm vi và revision. Nó bỏ hỏi lại ở composer khi provider khớp. Điều đó không quyết định quyền trên máy. Windows Tool Approval xét tool, thiết bị, cấu hình và đối số. Settings 1032 cấp URL tin cậy cho browser_open_url, còn planner chỉ định Brave gọi browser_open_in. Phạm vi browser_open_in cũ chỉ nhận chính xác YouTube home ở normal mode. Vì vậy native/managed và website khác công cụ là hai đường phải phân biệt. Không có trace loại popup lịch sử đủ để kết luận đó là Cloud Consent, Tool Approval hay duplicate presentation ở lượt cụ thể.

1032 cố tình để search vào managed mode. ManagedBrowser đưa executable thật vào Playwright launch rồi tạo BrowserContext riêng. Context này tách phiên đăng nhập, dù binary vẫn là Brave. Native launch truyền URL trực tiếp vào executable đã được xác minh. Không ép user-data-dir, incognito, guest hay remote debugging lên profile cá nhân.

## Hành vi và quyền

Lượt chỉ mở website hoặc mở search results bằng browser chỉ định, trong danh sách đích đã hỗ trợ, dùng native mode. YouTube/Google nhận URL search do Java sinh. Hợp đồng giữ nguyên searchTarget của model, gồm cụm “trực tiếp” nếu nó là một phần từ khóa. Các workflow cần tab automation tiếp tục dùng managed. Generic browser tools chưa được chuyển sang native. Biên nhận native gồm browser, URL và PID launch. NEXA hiển thị “Đã gửi URL tới ...” và không suy ra page load, phiên đăng nhập hoặc playback. Context lượt sau có thể tham chiếu tới đích đã gửi hoặc đã xác minh, theo giới hạn quyền hiện có.

Trong hộp thoại duyệt Workspace, “Cho phép lần này” chỉ duyệt request đang chờ. “Luôn cho phép trong phạm vi này” lưu scope và duyệt một lần trong cùng transaction. Backend dùng request hiện hữu, không cho model hoặc client cung cấp lại nội dung scope cho endpoint trust. Kiểm tra Owner, CSRF, thiết bị, trạng thái chưa hết hạn, risk và Policy trước ghi scope. Scope website home khớp URL chính xác. Scope search khớp browser, application ID, fingerprint, native mode và endpoint YouTube hoặc Google. Từ khóa sau có thể khác trong cùng dịch vụ. Scope ứng dụng từ hộp thoại gắn với ID và fingerprint ứng dụng đã xác minh. Ambient tiếp tục có hai lựa chọn một lần và từ chối, giữ layout hiện có.

Mỗi tool có một scope đang lưu trên mỗi thiết bị. Lưu scope mới thay scope cũ cho cùng tool. Settings hiện scope browser và cho chuyển sang Luôn hỏi hoặc Chặn. Các thao tác grant/reset/block được ghi audit theo Owner/device. Việc dùng grant giữ audit TOOL_TRUSTED_QUEUED và ID của grant trên request, bao gồm kiểm tra thu hồi trước dispatch. Quyền Cloud và Windows tách riêng. Không đổi schema, engine voice, Chibi, asset hoặc cấu hình production.

## Chọn profile

Sau khi candidate được cài có phê duyệt, mở PowerShell bằng cùng tài khoản Windows chạy Agent. Lệnh liệt kê tên thư mục có profile sẵn, không đọc nội dung tài khoản:

    .\scripts\set-browser-profile.ps1 -Browser brave

Ví dụ chỉ khi thư mục đúng của bạn là Profile 2:

    .\scripts\set-browser-profile.ps1 -Browser brave -Profile 'Profile 2'

Dùng -Reset để trả quyền chọn profile mặc định cho Brave. Cấu hình nằm trong browser-profiles.properties ở Agent state. Nếu không có mục cấu hình, NEXA để Brave quyết định profile theo hành vi thông thường. Để xác nhận đúng profile, Owner tự đối chiếu Profile Path trong brave://version ở tab nhận URL. Không gửi profile path, cookie, mật khẩu hay token trong log.

## Kiểm thử thực tế

| Hạng mục | Kết quả | Bằng chứng và giới hạn |
|---|---|---|
| Windows Agent, Brave đang chạy | PASS mức launch | Native launch trả PID cho YouTube home, YouTube search và Google search. Query decode đúng “trực tiếp game team đụt”. Chưa xác minh tab đã tải xong hay tài khoản YouTube |
| Brave chưa chạy, profile cá nhân | NOT TESTED | Không đóng trình duyệt của Owner, không kiểm tài khoản hay đường dẫn profile đang dùng |
| Nhiều profile | PASS fixture | Unit kiểm đúng tham số profile, chặn profile không tồn tại và traversal. PowerShell kiểm list, save, replace, reset |
| Brave không khả dụng | PARTIAL | Giữ Browser Resolver và không fallback cho browser pin. Không gỡ Brave để kiểm thử thực tế |
| Quyền browser qua PostgreSQL | PASS | Integration kiểm CSRF, trust từ pending, duplicate 409, Agent reconnect, scope tự động và thu hồi. Scope sai browser, fingerprint, endpoint, video, managed mode bị loại |
| Restart Server QA | PASS | Absolute volume scope tồn tại qua server restart cùng schema. Gemini ALWAYS, Qwen ASK. Reset scope có hiệu lực |
| Approval hai cửa sổ | PARTIAL | Native Workspace/Ambient và fixture Chibi PASS. Backend chặn quyết định lặp. Chưa chạy hai cửa sổ đồng thời với cùng approval thật |
| Maven, Angular, Tauri | PASS | 114 Server + 18 Agent, 5 skipped, 127 chạy qua. Không gọi Gemini/Qwen thật |
| Release | PASS sandbox | Manifest và SHA, tamper rejection, Owner gate, patch và cài thử filesystem. DB/process lifecycle giả lập |

## Gói và rollback

Gói D:\jarvis\.local\nexa-session-11c-permission-profiles. Xem SHA256.txt và source-manifest.json để đối chiếu binary và file sửa. Các log chính nằm trong evidence. Nếu cần rollback sau lần triển khai được duyệt, dừng đúng tiến trình NEXA, phục hồi JAR, EXE, assets, source và active-release từ backup 1032 đã xác minh, rồi kiểm health và Flyway V14. Kiểm tra riêng các quyền đã cấp sau thời điểm backup. Không hạ schema.
