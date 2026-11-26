# SENTIENT 1028 — sửa source baseline khi cập nhật

Ngày: 2026-11-17. Workspace duy nhất: D:\jarvis.

## Kết quả thực tế

Đã cập nhật production thành công sang `nexa-sentient-production-ui`, sequence **1028**, Flyway **V13**. Server UP, Agent có heartbeat đã xác thực, Web HTTP 200 và proxy health UP. Hai Desktop EXE và hai thư mục Angular assets khớp SHA-256 của release. Không còn update-pending và launcher không đề nghị lại 1028. Không gửi request kiểm thử AI API, không đổi key, credential hay reset database.

Owner đã xác nhận `UPDATE 1028` trong hai lần chạy được cung cấp. Lần sửa này tiếp tục đúng cập nhật đã được xác nhận đó.

## Nguyên nhân gốc và call chain

`start-dev.ps1` → `Install-DevRelease` (dev-update.ps1:110 trong log incident) → `Assert-DevSourcePatch` (dev-release-bundle.ps1:108) → `Assert-DevReleaseHash` (dòng 28).

Producer mặc định lấy baseline từ `.local/nexa-sentient-before-backup/source` (1027 cũ), trong khi source ở workspace chính đã được chỉnh sang SENTIENT trước khi đóng gói. `package.json` hiện tại khớp after-hash của payload `BFD50C8F0DFC35A21162C01326FA079C85DCC87929562EBFF9475C65D498C783`, nhưng bundle yêu cầu before-hash `D14AC6705B355EB583552AF73C8A4C661E574CD9F9A0F755EABF69C6FEB6930B`. package-lock và các source khác cũng đã ở trạng thái đích. Toàn bộ 65 mutation gốc gồm 49 file đã có bytes đích và 16 file đã được xóa đúng đích.

Vì lỗi phát sinh ở preflight trước Backup-DevRelease, hai lần thất bại trước không tạo pending marker và chưa dừng/restart dịch vụ. Integrity guard đã chặn đúng; không có artifact hỏng nào được hợp thức hóa.

## Sửa pipeline

- `scripts/package-nexa-sentient-candidate.ps1`: baseline mặc định là workspace cài hiện tại; vẫn cho truyền BeforeSourceRoot rõ ràng khi build từ nguồn cách ly. Các docs/test đã có ở cả hai phía được nhận diện đúng. Kiểm tra source preflight sau seal trước khi công bố gói.
- Producer chỉ ghi output mới trong project `.local`, từ chối thư mục candidate đã tồn tại; bỏ bước xóa recursive gói cũ. Gói thay thế được kiểm tra trong thư mục mới rồi mới chuyển vào vị trí discovery; bản cũ được giữ nguyên trong archive.
- `scripts/dev-release-bundle.ps1`: hỗ trợ gói chỉ cập nhật assets với source manifest `[]` và patch rỗng. Vẫn kiểm tra đầy đủ 59 file baseline Web, chặn source thêm/sửa ngoài baseline, và từ chối patch có nội dung không được liệt kê. Đọc patch bằng ReadAllText để file 0 byte không trở thành null trên PowerShell 5.1. Backup source-state serialize đúng `[]`.
- `tests/release/nexa-sentient-release.ps1`: chọn fixture theo expected SHA thay vì luôn lấy snapshot cũ; cho phép kiểm tra bundle directory riêng; thêm negative tests cho package baseline và patch ngoài danh sách.

Gói mới có **0 source mutation**, vì toàn bộ source cần thiết đã có sẵn. Chỉ triển khai assets và Desktop EXE qua pipeline bình thường, cùng các kiểm tra JAR/health. Không ghi đè source mới hơn. Các hash Server, Agent, Desktop EXE và Angular index giữ nguyên so với gói lỗi ban đầu; chỉ metadata/patch baseline được sản xuất lại sau khi xác minh source hiện tại đúng đích.

## Kiểm thử

- Windows PowerShell 5.1: **9/9 SENTIENT release checks PASS**, gồm cài filesystem cách ly (lifecycle/DB mô phỏng), checksum Desktop, schema range, discovery, source validation, đổi package.json phải bị chặn, patch ngoài inventory phải bị chặn.
- Hồi quy 1027 release/install: PASS trong fixture cách ly.
- Thực tế chạy launcher sau xác nhận: cập nhật thành công sau **68.9 giây**, exit 0; Server/Agent/Web ONLINE.
- Flyway truy vấn PostgreSQL thực tế: **13**.
- Hai EXE đã kiểm tra: `jarvis-desktop/src-tauri/target/release/JARVIS.exe`, `.local/desktop-argon-installed/JARVIS.exe`.
- Hai asset roots đã kiểm tra: `jarvis-desktop/angular`, `.local/desktop-argon-installed/angular`.
- Source baseline sau cài PASS; active sequence1028; không có pending; discovery không trả update mới.
- Không chạy lại Maven/Angular production build vì không sửa Java/Angular và các binary/assets giữ nguyên hash. Chưa nghiệm thu lại giao diện trực quan bằng thao tác Desktop trong lần sửa lỗi baseline này; xác minh triển khai dựa trên hash, health và regression cách ly.

## Bằng chứng và rollback

- Backup ngay trước cập nhật: `D:\jarvis\.local\runtime\backup-20261117-211050-057`.
- Log thực tế: `D:\jarvis\.local\runtime\launcher-20261117-211040-733.log`.
- Script cũ, gói lỗi nguyên bản và test logs: `D:\jarvis\.local\sentient-baseline-fix-20261117-210600`.
- Gói lỗi ban đầu: `original-candidate` trong thư mục sửa ở trên.
- `repackage-evidence.json`, `release-validation.log`, `production-verification.json` trong cùng thư mục ghi lại integrity, 9 checks và kiểm tra production.

Rollback UI cùng schema V13: đóng Desktop và dừng đúng các tiến trình workspace, xác minh backup inventory, phục hồi EXE theo desktop-state.json và assets theo angular-state.json, phục hồi active-release.json từ backup; kiểm tra lại checksum/health rồi mới khởi động. Gói lần này không thay source (source-state.json là []), không cần hạ schema hoặc restore database. Backup phản ánh source SENTIENT đã có trước lần cập nhật; muốn quay lại source 1027 phải dùng bản snapshot cũ phù hợp, không giả định backup lần này là source 1027.

Các warning cho session V9–V12 trong log là release cũ không tương thích database V13, không phải lỗi package hiện tại.