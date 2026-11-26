# Session 11B — Chibi Companion Asset Integration & Final Ambient Visual Polish

**Date:** 2026-11-18\
**Active Installed Version:** `D:\jarvis\.local\nexa-session-11b-chibi-ambient` (`sequence: 1030`, `desktopSha256: 48ED60C6BBF046359D89F3C5C7A59BA60A5B68962737DB0A9E48EC22C50523B5`, `uiIndexSha256: 091B4ABF0DB4930AC793A2B3F7C7AD64EA038A1CA403BB298F18B5E03B86A124`)\
**Packaged & Sandbox-Verified Polish Candidate:** `D:\jarvis\.local\nexa-session-11b-chibi-ambient-polish` (`sequence: 1031`, `migration: 14`, `requiresOwnerReview: true`, `automaticDeploymentAllowed: false`)\
**Production Deployment:** **Not deployed** (`Sealed format 2 bundle: nexa-session-11b-chibi-ambient-polish; 112 verified files. Not installed.`)

---

## 1. Final Visual Polish Changes (`source-manifest.json` — `5` modified files over current workspace)

| File | Polish Applied | After SHA-256 |
| :--- | :--- | :--- |
| `jarvis-web/src/app/shared/chibi-avatar.ts` | Inspected transparent asset padding (`x=214..807` = `57.9%` w, `y=57..966` = `88.8%` h); increased `heightPx` from `124` → `146` (`+17.74%` visible chibi height `~110.1px → ~129.6px`); computed `stageWidthPx = Math.round(heightPx * 0.68)` (`99px` at `146`) to trim empty horizontal padding while keeping `≥ 7px` safety margin around ears, hair, boots, and tail; aligned ground shadow (`62%` width) | `91D73804D06724065904DEB9C4DB8A00C8F8D646C304CFDAFD195EBD6AA3DC90` |
| `jarvis-web/src/app/features/ambient/ambient.ts` | Default window `384 × 154` (partial `384 × 162`, consent/approval `408 × 186`); content-driven `.companion-surface` (`min-height: 0; height: auto`), higher contrast (`rgba(15, 16, 20, 0.96)` + `backdrop-filter: blur(18px)` + `#f6f3ee` copy), removed hairline dividers on `.surface-foot`/`.surface-actions`, removed duplicated footer `"Đóng"` controls, trimmed header/body actions to state-relevant controls only (`idle` compact 2-line greeting, `listening` transcript + progress bar, `error` preserved cleanly with `Workspace` + `Thử lại`, approval/consent accessible) | `0363854766BFCF31920AF9E6E1E2D748C6A057896DD4855179FAAAA62F469DDA` |
| `jarvis-desktop/src-tauri/src/main.rs` | Updated initial & tray Ambient logical dimensions from `420 × 140` → `384 × 154` | `1B27332DA6DED720691015C3677C6CFB1015772746F91B634DDC05B6E6242F94` |
| `jarvis-desktop/src-tauri/src/gateway.rs` | Updated `/_desktop/window` `voice`/`compact`/default fallback logical dimensions from `420 × 140` → `384 × 154` | `7572BB80896A9DBD851FF0F0233FCD037F466F1EB0B494D4E6C99F2C7A64230C` |
| `tests/e2e/session-11b-chibi-native.cjs` | Added checks for `avatarRect.h === 146`, `surfaceAlpha >= 0.95`, `headCloseBtns === 1`, `dupFooterClose === 0`, content-driven panel height (`surfaceRect.h < avatarRect.h`), and generated 3-wallpaper composite readability plate (`ambient-3-wallpapers.png`) | `17BA49A19642257F8A28B77C400420873ED9AFABA4E41CCFE700371F0A3EDC9D` |

---

## 2. Before vs After Measurements (Native Windows WebView2)

Evidence preserved in `D:\jarvis\.local\session-11b-work\evidence\before-polish\` and `D:\jarvis\.local\session-11b-work\evidence\after-polish\`:

| Metric | Before Polish (`124px`) | After Polish (`146px`) |
| :--- | :--- | :--- |
| Native Ambient Window (`idle`) | `420 × 140` logical (`525 × 175` @ 125% DPI) | `384 × 154` logical (`480 × 194` @ 125% DPI) |
| Visible Chibi Height (estimated from bbox `88.8%`) | `~110.1 px` (`124 × 124` box) | `~129.6 px` (**+17.7%**, `99 × 146` box) |
| Panel Height (`idle` / `listening` / `error` / `approval`) | `108` / `122` / `119` / `124` px | **`63`** / **`87`** / **`105`** / **`118`** px (content-driven) |
| Chibi-to-Panel Gap (`gapPx`) | `-1 px` with `26 px` empty sprite margin | **`-2 px`** on `99 px` cropped stage (tucked closely beside Chibi) |
| Panel Surface Fill & Contrast | `rgba(18, 19, 22, 0.90)` | `rgba(15, 16, 20, 0.96)` + `blur(18px)` + `0.22` champagne border |
| Corners Alpha (`topLeftRgba` / `topRightRgba`) | `[0, 0, 0, 0]` / `[0, 0, 0, 0]` | `[0, 0, 0, 0]` / `[0, 0, 0, 0]` |
| Duplicated Close Buttons / Text Overflow | N/A / `false` | **`0`** duplicate footer close buttons / `false` |

**Wallpaper Legibility Verification (`ambient-3-wallpapers.png`):**
Composited real transparent WebView2 captures (`ambient-01-idle.png`, `ambient-02-listening.png`, `ambient-10-error.png`, `ambient-06-approval.png`) over bright daylight document UI, dark obsidian wallpaper, and a high-contrast visually busy code/color wallpaper — Chibi outlines, drop shadow, status badges, and Vietnamese copy remain cleanly readable across all three backdrops.

---

## 3. Canonical Character & Scope Integrity

- **Canonical Chibi Asset Preserved:** Uses `nexa-chibi.webp` (`1024 × 1024`, SHA-256 `DC63F65427B6371D3C1805590C7682FE703D276E8251B977EAEB3ECFAAA65F51`) & `nexa-chibi-transparent.png` (`SHA-256 A2039101E4BB6631B3BAFDB0E34DBB8A1F66F7EBB74A811E2B02AF7912578B8D`); master reference sheet (`1408 × 768`, SHA-256 `378D545A83D221499D7826D78FD1A882DD4ADEE60340240C86787A624C7E2770`) untouched.
- **Unmodified Systems:** Workspace (`silkCount: 2`, `chibiCount: 0`, `headerBtns: 5`), Semantic Planner, ASR/TTS, provider logic, and backend security remain untouched.
- **Animation Honesty:** Uses subtle whole-sprite CSS keyframe animations on the single static artwork (`static-sprite` mode), automatically paused when hidden, minimized (`document.hidden`), or when `reducedMotion()` is enabled (`data-paused="true"`, `animationName="none"`).

---

## 4. Verification Results & Staged Bundle Checksums

- **Contracts:** `node D:\jarvis\.local\session-11a-work\src\tests\e2e\session-11a-contracts.cjs` → **`ASSISTANT_PHASE_13_AND_SEARCH_PRESENTATION_4_CHECKS_PASS`**
- **Native WebView2 Chibi E2E:** `node D:\jarvis\.local\session-11a-work\src\tests\e2e\session-11b-chibi-native.cjs` → **`SESSION_11B_CHIBI_NATIVE_VERIFICATION_PASS`**
  - Real E2E (`realEndToEndStates`): `login`, `workspace_empty`, `ambient_native_offline` (`CHECK_1_WORKSPACE_PRESERVED_PASS`, `CHECK_2_REAL_NATIVE_AMBIENT_AND_ALPHA_PASS`).
  - Fixture-driven (`fixtureDrivenStates`): `idle`, `listening`, `cloud_consent`, `cancelled`, `waiting_approval`, `executing`, `thinking`, `speaking`, `completion`, `partial`, `error`, plus `reducedMotionCheck`, `hiddenPauseCheck`, `themeChecks` (`ethereal`, `humanized`, `monochrome`), `externalRequests: []`, `WorkingSet64` Sum `168,124,416` B active / `168,140,800` B hidden, schema cleaned (`session11b_b9706c77f1cd4e028ad79fceeea1f409`).
- **Bundle Packaging, Seal & Sandbox Install (`1031`):**
  - Restored `D:\jarvis\.local\nexa-session-11b-chibi-ambient` (`sequence: 1030`) to match `D:\jarvis\.local\runtime\active-release.json` (`107 verified files`, exact match on `desktopSha256`, `uiIndexSha256`, `sourceManifestSha256`, `bundleFilesSha256`), preventing sequence reuse.
  - Packaged polish changes cleanly as **candidate `1031`**: `D:\jarvis\.local\nexa-session-11b-chibi-ambient-polish`:
    * `stage-11b-candidate.cjs` → `SOURCE_PATCH_CHECK_PASS files=5 sequence=1031` (`git apply --check` clean).
    * `seal-dev-release.ps1` → `Sealed format 2 bundle: nexa-session-11b-chibi-ambient-polish; 112 verified files. Not installed.`
    * `tests\release\session-11a-install.ps1 -Bundle D:\jarvis\.local\nexa-session-11b-chibi-ambient-polish` → **`DISCOVERY_TAMPER_OWNER_GATE_AND_SANDBOX_INSTALL_PASS (DB AND PROCESS LIFECYCLE SIMULATED)`**

| Field (`release.json` / `SHA256.txt` — Candidate `1031`) | SHA-256 |
| :--- | :--- |
| `serverSha256` (`jarvis-server-0.0.1.jar`) | `F30B1412805C5951A83E2C4D6255D3980BF3F7A851D7EA5EC5FC4A00D50A982D` |
| `agentSha256` (`jarvis-agent-0.0.1.jar`) | `9AA7D9DBA425BDB6DC27F286EC865402A2369B5CF56769B0760DE84442A88BF3` |
| `desktopSha256` (`desktop/JARVIS.exe`) | `9C583970DBE00C2A846BA68A57F49C3E4E1CC6865A6FE34913D7F95881DABDCA` |
| `uiIndexSha256` (`angular/index.html`) | `C93C882FB6745D82E80D7E20FA977A10345438277C880D5C75181968333A3533` |
| `sourcePatchSha256` (`source.patch`) | `6C29DE276140D9B26236C1A3D3EA00511C19AF1F020C468375E552C49FF5B22B` |
| `sourceManifestSha256` (`source-manifest.json`) | `D0229A2C1AA60CE17AA03C7F45AC0FCA8E9A7ABF750AE614B2A21E1CDD2C0114` |
| `webSourceBaselineSha256` (`web-source-baseline.json`) | `D0226E4E4852FB2AF592BBF7AC95B634153ABC7E4F2FF48DF02C0A11FDE79071` |
| `bundleFilesSha256` (`bundle-files.json`) | `BBC13FB35C0D55A25285964A765B34C0B6903E1E83A2F903CBA14299CC7F1CD1` |
