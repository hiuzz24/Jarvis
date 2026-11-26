# NEXA Session 12 — Owner Acceptance & Release Guide

## 1. Release Status Comparison

| Field | Active Production Release (`1037`) | Previous Sealed Candidate (`1036`) | New Stabilization Candidate (`1038`) |
|---|---|---|---|
| **Release ID** | `nexa-session-12-dependency-hotfix` | `nexa-session-12-multi-step-agent` | `nexa-session-12-stabilization-audit` |
| **Sequence** | `1037` | `1036` | `1038` |
| **Flyway Schema** | `V14` | `V14` | `V14` (minimum `V14`, no schema change) |
| **Desktop Policy** | `angular` (`desktopExeUnchanged: true`) | `angular` (`desktopExeUnchanged: true`) | `angular` (`desktopExeUnchanged: true`) |
| **Server SHA-256** | `3AB54637430F35AFF66E3396468583C9E7D8E911394AA1A57F4CDE7A1B018E00` | `61099228576A541343BB1C5AC98B9787ED8652D929B1250B8523BAA176E533BF` | `02BDAC165B0FAFFA916124CB0CDE49235B3FC21AEE7C1EE1194877CE9AA39FB0` |
| **Agent SHA-256** | `DB12EDC2DF5A0DFE7AAEC0147AA9852956AA0A6F930DD0D61CF8359192F60DA6` | `E255F87174AB626E7E709CC755143C610B95B0EE8E4937763560FB5A40804D1C` | `157D0D33C154597B64FD4BD35E2B1C77F1C91690DE606A914DB4C447CA5E9BD0` |
| **Angular Index SHA-256** | `96867D1ABA7DC997084BC8E0820D1F6D7367A49A5FAF0F48FF1F160C14090F54` | `96867D1ABA7DC997084BC8E0820D1F6D7367A49A5FAF0F48FF1F160C14090F54` | `DF86EE9346890A95A2791279D0348073D19B45BC9CE1D67E5CBEA6F5C90055FA` |
| **Bundle Directory** | `D:\jarvis\.local\nexa-session-12-dependency-hotfix` | `D:\jarvis\.local\nexa-session-12-multi-step-agent` | `D:\jarvis\.local\nexa-session-12-stabilization-audit` |
| **Bundle Status** | Active in `active-release.json` (`1037`) | Sealed (`106` files), preserved intact | Sealed (`106` files), `Get-DevRelease` detected (`1038`, `V14`), **Not deployed to production** |

---

## 2. Pre-Deployment Checklist, Kaspersky Review & Installation Command

1. **Kaspersky / Launcher Note:** `scripts\start-dev.ps1` has been audited and updated to remove `-EncodedCommand` (replaced with `-File $PSCommandPath -ChildWindow`). No obfuscated scripts or remote payload downloads exist in `scripts\`. Note that `jarvis.cmd`, `nexa.cmd`, `start-dev.ps1`, and `dev-runtime.ps1` still pass `-ExecutionPolicy Bypass -File ...` for unsigned local scripts; review Kaspersky exclusion / quarantine policy for `D:\jarvis` before launching so neither `start-dev.ps1` nor built target JARs are quarantined mid-run.
2. **Preconditions:**
   - Ensure NEXA Desktop (`JARVIS.exe` / `NEXA.exe`) is closed before updating Desktop Angular assets (`scripts\dev-update.ps1` enforces `Assert-DevDesktopClosed`).
   - Production PostgreSQL (`jarvis-postgres-1`, port `55432`) remains running at Flyway `V14`.
3. **Owner Installation Command (from `D:\jarvis` after Owner review):**
   ```powershell
   .\scripts\start-dev.ps1
   ```
   When the launcher detects `nexa-session-12-stabilization-audit (Flyway V14)`:
   - Select **`[1] Cap nhat va khoi dong`**
   - Review the prompt and enter **`UPDATE 1038`** to authorize production deployment (the launcher backs up `1037` JARs, Angular assets, and PostgreSQL dump into `D:\jarvis\.local\runtime\backup-*`).

---

## 3. Ordered Owner Acceptance Scenarios (End-to-End Desktop UI + Personal Brave Profile)

Automated CI verified unit/integration fixtures (`137/137` Server, `19/19` Agent), real YouTube DOM probes (`game team đụt` -> `CONTENT_NOT_READY`, `trực tiếp game team đụt` -> `FOUND`, empty gibberish -> `NOT_FOUND`), and bounded live `gemini-3.5-flash-lite` planning (`Cases 1–7`). Complete the following ordered end-to-end desktop acceptance scenarios after installing `1038`:

1. **Mở YouTube bằng Brave:** `mở youtube ở brave` -> Single-step `OPEN_SITE` (`https://www.youtube.com/`) in Brave.
2. **Mở Google bằng Brave:** `mở google ở brave` -> Single-step `OPEN_SITE` (`https://www.google.com/`) in Brave.
3. **Tìm kiếm YouTube với cụm từ đầy đủ:** `mở youtube ở brave và tìm trực tiếp game team đụt` -> Single-step `OPEN_RESULTS` opening `https://www.youtube.com/results?search_query=tr%E1%BB%B1c+ti%E1%BA%BFp+game+team+%C4%91%E1%BB%A5t` in Brave.
4. **Tìm và mở video đầu tiên:** `mở youtube ở brave và tìm trực tiếp game team đụt và mở video đầu tiên` -> Step 1 observes YouTube with full query `trực tiếp game team đụt`; Step 2 opens top verified video in Brave (`SUCCEEDED`).
5. **Tìm và phát video đầu tiên:** `mở youtube ở brave và tìm trực tiếp game team đụt và phát video đầu tiên` -> Step 1 observes YouTube with full query `trực tiếp game team đụt`; Step 2 launches top verified video in Brave and honestly reports `PARTIALLY_SUCCEEDED` (`PLAYBACK_NOT_VERIFIED`).
6. **Sau một tác vụ thất bại, mở lại YouTube bằng một yêu cầu mới:** Right after a failed task (such as Case 5 or an age-gated/failed lookup), send `mở youtube ở brave` -> Failed task summary/steps must NOT carry over; Brave opens `https://www.youtube.com/` in 1 step (`SUCCEEDED`).
7. **Hội thoại nối tiếp có tham chiếu rõ ràng đến tác vụ trước:** After Case 4 succeeds with verified results, send `mở video thứ 2` -> Inherits Brave and opens the 2nd video from `recentVideoList` in 1 step (`SUCCEEDED`).

---

## 4. Rollback Procedure

If rollback to `1037` is ever needed after Owner-approved installation of `1038`:
1. Stop running `jarvis-agent-0.0.1.jar`, `jarvis-server-0.0.1.jar`, Angular dev server, and `JARVIS.exe`.
2. Restore from the automatic pre-update backup (`D:\jarvis\.local\runtime\backup-<timestamp>`) created by `Install-DevRelease`:
   - `server.jar` -> `D:\jarvis\jarvis-server\target\jarvis-server-0.0.1.jar`
   - `agent.jar` -> `D:\jarvis\jarvis-agent\target\jarvis-agent-0.0.1.jar`
   - `angular-0` -> `D:\jarvis\jarvis-desktop\angular` (and any `desktop-*` angular folder from `angular-state.json`)
   - `active-release.json` -> `D:\jarvis\.local\runtime\active-release.json`
3. Verify SHA-256 hashes match release `1037` (`3AB54637...` server, `DB12EDC2...` agent, `96867D1A...` angular `index.html`). No PostgreSQL downgrade is required since both `1037` and `1038` run on Flyway `V14`.
4. Launch `.\scripts\start-dev.ps1` and choose `[2] Bo qua` if the `1038` bundle folder is still present in `.local\`, or archive `.local\nexa-session-12-stabilization-audit` elsewhere.
