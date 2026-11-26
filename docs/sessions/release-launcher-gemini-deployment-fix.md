# Release launcher & Gemini deployment repair — 2026-11-17

## Trạng thái

**PREPARED, CHƯA TRIỂN KHAI PRODUCTION.** Launcher và packaging đã sửa; release 1027 có thể được phát hiện và kiểm tra đầy đủ. Production vẫn là sequence **1025 / Flyway V12**. Việc chưa có Gemini trong Settings production lúc này là đúng: Server và giao diện Gemini chưa được kích hoạt khi Owner chưa xác nhận.

Không gọi Gemini API trong lần sửa này (0 request). Không bật Billing, AMD Token Lab, reset database, đổi credential, Java mặc định, Approval Engine hoặc security policy. Hạn mức API của lần nghiệm thu trước không được tái sử dụng.

## Nguyên nhân gốc

1. `jarvis.cmd` gọi Windows PowerShell 5.1 → `scripts/start-dev.ps1` → `Get-DevRelease` trong `scripts/dev-update.ps1`. Regex tên release chỉ cho một số session được liệt kê sẵn; ID `session-10-2-7-gemini-auto-fallback` không khớp. Điều kiện này chạy trước kiểm tra artifact nên lỗi chung `Manifest format or compatibility` che khuất nguyên nhân thực.
2. Producer cũ phát hành bundle gồm JAR + Angular + source patch, nhưng consumer format 1 chỉ cài hai JAR. Không áp dụng source patch, không triển khai Angular cạnh Desktop EXE, và không xác minh toàn bộ UI. Việc chỉ thêm ID vào regex sẽ không đưa Settings Gemini vào Desktop.
3. Lỗi sau READY nằm ở **start-dev.ps1 bản cũ, dòng 258**: `([string]$previous).Trim()`. Khi `web-opened.txt` chưa tồn tại, `$previous = if (...) {...}` không phát ra giá trị. Windows PowerShell 5.1 giữ `AutomationNull.Value` qua phép cast này; lời gọi instance `.Trim()` ném null reference. Tái hiện ở đúng dòng 258 trong script cách ly; xem `evidence/null-reproduction.log`. Log incident không có stack vì catch cũ chỉ ghi stack trong chế độ Desktop; không tuyên bố đã có stack lịch sử vốn không được ghi.

## Thay đổi

- `scripts/dev-update.ps1`: chuyển sang validator có nguyên nhân cụ thể; so release theo sequence và toàn bundle; giữ SHA-256; kiểm tra lại trước cài; chặn extended bundle khi chưa có xác nhận Owner; backup đầy đủ trước ghi pending; dừng Angular trước source activation; cài source và Desktop assets đồng bộ; chỉ commit active manifest sau các bước health/schema thành công. Extended bundle lỗi giữ pending + backup, không tự hạ JAR qua schema V13.
- `scripts/dev-release-bundle.ps1`: hỗ trợ format 1 legacy và format 2 cho extended bundle; ràng buộc tên session theo cấu trúc, không liệt kê ID; kiểm tra protocol, khoảng migration, từng migration trong JAR, hash toàn bộ file, build identity, source trước/sau, `git apply --check`; chặn đường dẫn thoát root/reparse point, file thừa và UI mới hơn.
- `scripts/start-dev.ps1`: dùng `[string]::Equals` chịu được giá trị rỗng; kiểm tra Angular process/start time trước mở browser; luôn ghi script/dòng/stack cho lỗi; yêu cầu nhập chính xác `UPDATE 1027` sau khi chọn cập nhật extended bundle.
- `scripts/seal-dev-release.ps1`: bước producer dùng lại được; xác minh các checksum đã có trước khi seal; đối chiếu assets với output build tin cậy và source dự kiến với source build; xuất inventory format 2. Không dùng để làm hợp lệ artifact đã sai hash.
- `scripts/prepare-dev-update.ps1`: chỉ preflight + backup, không dừng dịch vụ/cài source/chạy migration. Ghi trạng thái `deployment-ready.json` và chỉ ghi key-present boolean.
- `tests/release/session-10-2-7-release.ps1`, `tests/release/session-10-2-7-install.ps1`: kiểm tra âm tính và cài filesystem cách ly.
- Candidate `release.json`, `bundle-files.json`, `web-source-baseline.json`, `source-manifest.json`, `source.patch`, `SHA256.txt`, `PACKAGING-REPAIR.json`: bổ sung hợp đồng extended bundle và bảo vệ UI. Bỏ hunk `scripts/dev-update.ps1` cũ để không hạ launcher đã sửa về bản chỉ nới regex.

Không áp dụng 39 file source Gemini vào production trong lượt chuẩn bị. Không sửa source/UI mới hơn. Toàn bộ 62 file Web source và 5 file cấu hình đã đối chiếu với source build; baseline được kiểm tra lại ngay trước cài, bao gồm phát hiện file Web mới được thêm.

## Integrity và compatibility

- ID giữ nguyên; sequence **1027**, minimum V12, target V13, protocol `browser_modes_v10`; manifest format **2** là mở rộng packaging có consumer tương ứng, không đổi version để né validation.
- Cả 5 checksum gốc PASS trước repackage; 40 source payload gốc khớp after-hash và baseline trước sửa; source patch gốc áp dụng sạch.
- Server không thay bytes: `CF4214F7117E5C8494F0C1D8DED371107FB900A330E7E4AA460BD8BAA1D05BD4`.
- Agent không thay bytes: `0724ECEB8C397EC2023C8369B7CE25E17F80FC374E440736618ABAF948CBFB50`.
- Angular index không thay bytes: `2E32C6C1F3B848ABB49D238C0A56BDBCE34C9E98A950402B2B186374C063C57B`.
- 28 assets đối chiếu với build output đã kiểm thử; build metadata giữ buildId 1027. Inventory cuối gồm **73 file**, được ghim hash trong release manifest. 39 file patch còn lại được bảo vệ bằng before/after SHA và `git apply --check`.
- `GEMINI_API_KEY` User: **PRESENT**, không in/ghi giá trị. Đây không phải kiểm chứng quyền model hay Billing.
- Google provider/native functions/chat-planner độc lập/fallback/quota/consent và Qwen giữ nguyên artifact đã nghiệm thu trước đó. Không nâng chất lượng model live từ PARTIAL thành PASS chỉ vì sửa packaging.

## Test evidence

| Kiểm tra | Kết quả / giới hạn |
|---|---|
| Windows PowerShell 5.1 validator + source + corruption + approval + null/config | 14 PASS, `evidence/ps51-tests.log` |
| PowerShell 7 bộ kiểm tra trước bổ sung baseline UI | 14 PASS, `evidence/ps7-tests.log`; không gán kết quả này cho baseline mới |
| Tái hiện exception đúng biểu thức/dòng 258 | PASS, `evidence/null-reproduction.log` |
| Cài source/JAR/UI/active manifest trong thư mục cách ly, thứ tự backup → stop → install → start → commit | PASS, `evidence/install-ps51.log`; lifecycle/DB **mô phỏng**, filesystem/hash/patch/backup thực |
| Từ chối Web source mới và source conflict trước ghi đè | PASS, install test |
| Producer seal format 2 với trusted build/source | PASS, 73 file |
| Launcher thực tế, chọn Bỏ qua cập nhật, browser path có chạy | PASS, exit 0, Server/Agent/Web ONLINE, không còn null |
| Phát hiện candidate trong launcher thật | PASS, hiển thị session 10.2.7 / V13, không warning candidate 1027 |
| Backup production V12 | PASS, pg_dump + pg_restore --list + đọc toàn archive + remote/local SHA; 335 backup files được xác minh |
| Production V13, Settings Gemini trên Desktop production | **PENDING OWNER APPROVAL**, chưa PASS |

Lần chạy launcher thực tế: `.local/runtime/launcher-20261117-125937-875.log`, READY sau 10.6 giây. Các warning session cũ nêu rõ V12 nằm ngoài khoảng hỗ trợ của release cũ; không phải lỗi candidate 1027.

Nghiệm thu candidate trước sửa packaging được giữ nguyên trong `.local/session-10-2-7-gemini-auto-fallback/evidence`: Maven clean verify (Server 103 test, 3 opt-in skipped; Agent 16 test, 2 mic skipped), Angular production build, WebView2 Settings/consent trên profile cách ly, V12→V13 và restore V12 trên DB cách ly. Đây là bằng chứng trước của các JAR/UI không đổi, không phải test production vừa chạy. Không gọi lại API để làm mới bằng chứng.

## Backup và triển khai sau khi Owner xác nhận

Backup chuẩn bị cuối: **`D:\jarvis\.local\runtime\prepared-backup-20261117-130439-187`**.

Gồm `jarvis.dump`, hai JAR, active/candidate manifest, source-state (phân biệt file cũ và file mới), source đầy đủ của các module, launcher scripts, `angular-state.json` với hai đích assets, inventory SHA và `backup-complete.json`. `.env`, key và credential DPAPI không bị ghi đè. Backup bản launcher/candidate trước sửa: `.local/runtime/launcher-repair-2026-11-17T05-58-27-168Z`.

Sau xác nhận Owner: đóng Desktop để assets không bị giữ/cache; chạy `jarvis.cmd`, chọn 1 và nhập `UPDATE 1027`. Launcher preflight lại, tạo **backup mới ngay trước cài**, dừng Web/Agent/Server của đúng workspace, cài 39 source file + hai bộ assets, khởi động Server để Flyway V13, cài Agent, khởi động Web, commit manifest. Nếu phát hiện thay đổi source, dừng và rebase/rebuild; không force apply.

Sau đó phải nghiệm thu thực tế: active sequence1027/V13; health Server/heartbeat Agent/Web; mở lại Desktop, xác minh build-meta và Settings Google Gemini/Alibaba Qwen riêng, chat/planner model selectors/fallback; kiểm tra launcher không null/candidate warning. Có thể kiểm tra UI/config mà không gọi API thật. Không tự đánh dấu Gemini free-tier confirmation thay Owner.

## Rollback

1. Nếu lỗi, giữ `update-pending.txt`, backup và log. Không xóa dấu pending để khởi động tiếp khi chưa biết schema thực.
2. Dừng các tiến trình đúng workspace và đóng Desktop. Kiểm tra `Get-DevSchema`/Flyway. Khi đã V13, **không chỉ chép JAR V12 trở lại**.
3. Kiểm tra hash inventory backup; thử restore `jarvis.dump` vào **DB cách ly mới** và xác minh Flyway V12/data trước. Giữ database V13 hiện tại và xuất thêm snapshot nếu phát sinh dữ liệu mới. Phục hồi database production cần Owner phê duyệt riêng và kế hoạch bảo toàn dữ liệu sau nâng cấp; không chạy reset/drop tự động.
4. Khi DB đích V12 đã được xác nhận: phục hồi `server.jar`, `agent.jar`; phục hồi các file có beforeSha từ `source/`, chỉ bỏ đúng file mới được liệt kê `beforeSha256=null`; phục hồi từng đường dẫn assets từ `angular-state.json`; phục hồi `active-release.json` cuối cùng. Không chạm `.env`/Agent credential. Có thể dùng launcher đã sửa để khởi động bản cũ.
5. Kiểm tra hash JAR/active manifest, Server, Agent, Web, Desktop và dữ liệu. Chỉ giải phóng pending sau khi kiểm tra rollback hoàn tất. Giữ các thư mục `.pre-1027-*` và backup làm bằng chứng cho tới khi Owner nghiệm thu.

Giới hạn: chưa chạy migration/cài production vì chính yêu cầu của Owner bắt buộc xác nhận trước. Không tuyên bố acceptance production PASS.
