# Bàn giao NEXA cho Antigravity

**Chờ Owner duyệt.** Working tree duy nhất `D:\jarvis`, active artifacts 1038/V14, registry latest 1038. Git import `1f9206c` và dirty source hiện tại là baseline. Docker NEXA PostgreSQL dừng tại lần audit 25/11/2026, V14 từ log + snapshot. Có [source/artifact evidence](../audit/nexa-architecture-audit.md) và [provenance/AV gate](../audit/nexa-security-follow-up.md).

## Owner quyết định

- Duyệt [ADR Option B](../architecture/adr-nexa-agent-core.md), sau đó giao một session trong [master plan](../plans/nexa-master-implementation-plan.md).
- Duyệt native security clearance bằng hồ sơ 13A. H còn INCONCLUSIVE và artifact Windows UAT đang BLOCKED. Không chạy launcher hoặc binary từng bị nghi ngờ để thu bằng chứng.
- Duyệt riêng cloud provider/model/quota/cap/cost, extension hoặc quyền browser mới, schema khác V14, activation v4, đóng gói candidate và production installation. Một quyền không tự suy ra quyền khác.

## Trình tự

Bắt đầu 13A. Sau gate offline, 13D và 13B có thể triển khai với file ownership riêng. 13C chờ cả hai. 13E và 13F sau C, có thể song song ngoài Windows gate. 13G sau E/F và các gate liên quan. Không tự chuyển phiên. Baseline đổi thì ghi discrepancy, file/line, tác động và đề xuất Owner duyệt.

## Bảo toàn

Giữ Session 11B Chibi Ambient, Workspace design, wake word, Vosk offline ASR, TTS, voice persona, DPAPI, Owner/CSRF/Tauri origin, consent, ToolPolicy, Approval, native profile, PostgreSQL records và sealed candidates. Không xây framework mới, không viết case NLP cho câu Owner. Không giảm tests và validation để đạt PASS. Không dùng D:\Nexa. Không push hoặc gửi data ngoài phạm vi được giao.

## Báo cáo và giới hạn

Giao per-session report theo spec gồm evidence ID + status, commands đã chạy, gaps, scope, file diff, rollback và approval cần thiết. Không lưu raw input/proposal, key, cookie, session path hoặc DB blob trong report/phát hành. Chấm riêng offline/managed/native/provider/profile/playback và version. Một request xác nhận search không cấp quyền media. Không chạy cloud thật, update production, đổi antivirus hay copy profile secrets theo mặc định.

Owner mở [START-HERE](antigravity-prompts/START-HERE.md) để copy nguyên khối prompt bắt đầu. Các prompt về sau chỉ dùng khi dependency gate đã đạt và Owner giao việc. Đọc [contract](../architecture/nexa-agent-contracts.md), [traceability](../plans/nexa-requirements-traceability.md) và [acceptance](../plans/nexa-acceptance-strategy.md).
