# Session 11B — Prototype Audit Findings (`stitch_nexa_desktop_ai_companion (1)(1).zip`)

**Audit Date:** 2026-11-18\
**Supplied Archive:** Uploaded attachment copied to [stitch_nexa_desktop_ai_companion (1)(1).zip](file:///d:/jarvis/docs/design/stitch-reference/stitch_nexa_desktop_ai_companion%20(1)(1).zip) (SHA-256 `04C6425B756A665E89674D0CBA064893A359A7ADA330337A1263636F77F9040F`)\
**Note on Location:** `D:\jarvis\docs\design\stitch-reference\` did not pre-exist in the workspace; the archive was retrieved from the Owner's uploaded attachment (`media_1794973717481_0f97590f.zip`) and extracted cleanly under `D:\jarvis\docs\design\stitch-reference\stitch_nexa_desktop_ai_companion\`.\
**Machine-Readable Audit Evidence:** `D:\jarvis\.local\session-11b-work\evidence\prototype-audit.json`

---

## 1. Archive Inventory & Character Authority

| Artifact inside ZIP | Dimensions / Size | SHA-256 | Session 11B Role |
| :--- | :--- | :--- | :--- |
| `full_body_standing_adorable_chibi_anime_cat_girl_nexa_as_a_desktop_pet/screen.png` | `1024 × 1024` RGB PNG (`874,466` B) | `C839CE0AF04D063628E67B32AB5FECE82A1091D992C3F89681AAB658B35416B9` | **Canonical chibi source** for Ambient companion asset |
| `master_character_reference_sheet_for_nexa_the_anime_cat_girl_ai_companion/screen.png` | `1408 × 768` (`~1.2 MB`) | `378D545A83D221499D7826D78FD1A882DD4ADEE60340240C86787A624C7E2770` | Preserved unmodified as future anime/chibi design reference sheet (not extracted into Ambient/Workspace) |
| `nexa_ambient_mode_chibi_companion_states/code.html` | `368` lines | — | Audited structural reference only (not copied wholesale) |
| `nexa_ambient_mode_chibi_companion_states/screen.png` | `1600 × 1280` | — | Blank dark export (reproduced uniform RGB `[18, 19, 23]` across every pixel) |
| `obsidian_sanctuary/DESIGN.md` | `261` lines | — | Color palette/elevation reference (`Champagne #E8D5B5`, `Terracotta #D98A6C`, `Celadon #7E9086`, `Obsidian #121316`) |

---

## 2. Reproduced Bugs & Defects in `nexa_ambient_mode_chibi_companion_states/code.html`

Headless Chromium verification (with external hosts aborted to verify offline desktop safety) directly reproduced every prototype defect:

1. **Blank Exported Screenshot (`screen.png`):** Pixel scan of `nexa_ambient_mode_chibi_companion_states/screen.png` (`1600 × 1280`) confirmed `isBlankUniformDark = true` (`firstPixel: [18, 19, 23]` uniformly across all pixels).
2. **External Image Dependencies (`googleusercontent.com`):**
   - Character `<img alt="NEXA Chibi Cat Girl">` points to `https://lh3.googleusercontent.com/aida-public/AB6AXuAY_luKGvX...` instead of the local Stitch chibi PNG. When blocked offline, `naturalWidth === 0`.
   - Desktop backdrop `<div style="background-image: ...">` points to a second `https://lh3.googleusercontent.com/aida-public/AB6AXuACPTBxl...` URL.
3. **External Network Fonts & Tailwind CDN:**
   - Attempts external requests to `https://cdn.tailwindcss.com/`, `https://fonts.googleapis.com/css2?family=Newsreader...`, and Google Material Symbols stylesheet. Without internet, throws `ReferenceError: tailwind is not defined` in page console.
4. **Missing DOM IDs & Runtime Crash in State Switching:**
   - Calling `dismissCompanion()` (or `switchState('idle')`) throws `TypeError: Cannot read properties of null (reading 'classList')`.
   - Inspected DOM confirms `7` referenced IDs are missing from HTML: `btn-state-idle`, `btn-state-listening`, `btn-state-completed`, `content-idle`, `state-dot`, `state-title`, and `status-bar`.
5. **Simulated Microphone & Dismiss Controls:**
   - `toggleMute()` only toggles `document.getElementById('mic-icon').innerText` between `'mic'` and `'mic_off'`; no audio stream or backend voice API is connected.
   - `dismissCompanion()` only invokes `switchState('idle')` (which immediately throws the `TypeError` above) instead of hiding a native window or cancelling a backend voice session.
6. **Mock Windows Taskbar Shell:**
   - `<footer>` renders a hardcoded fake Windows taskbar (`window`, `search`, `folder`, `public`, `terminal` icons, fake Wi-Fi/volume/battery tray icons, hardcoded `24/10/2024` date and `#taskbar-time` script clock).
7. **Unrelated Browser-Extension CSS Pollution:**
   - `code.html` embeds **3 duplicate `<style type="text/css">` blocks** targeting `#tudienjp` (Vietnamese-Japanese dictionary Chrome extension stylesheet).
8. **No Live2D Model Present:**
   - No `.model3.json`, `.moc3`, Pixi/Cubism runtime, or sprite sheet exists in the archive; only static PNG artwork (`screen.png`) was supplied.

---

## 3. Production Remediation Applied in Session 11B

- Extracted and matted the canonical `1024 × 1024` chibi PNG locally with real alpha transparency (`nexa-chibi-transparent.png` and `nexa-chibi.webp`), embedded offline via `@angular/build` assets (`/assets/chibi/...`).
- Built an extensible Angular `NexaChibiAvatarComponent` (`chibi-avatar.ts`) typed with `ChibiRendererMode = 'static-sprite' | 'sprite-sheet' | 'layered' | 'live2d'` so future sprite/Live2D upgrades plug in without altering Ambient business wiring.
- Scoped changes exclusively to Ambient Mode (`ambient.ts`, `chibi-avatar.ts`, `angular.json`, `main.rs`, `gateway.rs`) and connected all interactive controls directly to Session 11A `VoiceSessionService`, `WorkspaceState`, `ChatService`, `SpeechService`, `ToolService`, and Tauri loopback window management (`/_desktop/window`), leaving Workspace and its `NexaSilkEntityComponent` completely untouched.
