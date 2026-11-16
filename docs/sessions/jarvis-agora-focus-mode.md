# JARVIS — Agora-Inspired Immersive Focus Mode UI Redesign

**Date:** 2026-11-13  
**Scope:** Angular Frontend (`jarvis-web`) — Phase 1 Focus Mode Experience (`/`), Global Focus Shell (`OwnerLayout`), Conversation Drawer (`ConversationDrawer`), Navigation & Status Popovers, and `/chat` header alignment. Backend (`jarvis-server`), Windows Java Agent (`jarvis-agent`), and PostgreSQL schemas remain unmodified.

---

## 1. Design Shift & Agora Principles Applied

The previous centered-sphere revision still behaved like a technical dashboard: a persistent 224 px sidebar, multiple stacked header status badges, permanently visible quick-action pills, inline model picker, explicit conversation footer link, disabled voice button at rest, and an expandable technical card crowded around the orb.

Studying Agora's conversational AI patterns (`AgentVisualizer`, `SessionTranscript`, `SessionChatInput`, `MicButton`, and drawer-separated transcripts in `agent-uikit` and `agent-quickstart-nextjs`) drove a single rule implemented purely with Angular 21 Signals (zero external React/Agora libraries installed):

> **Show less by default. Reveal more on demand.**

### Core Structural Rules Enforced
1. **Orb First (`Screen A`):** At idle load, the viewport contains only a quiet 56 px header, the centered Canvas Particle Sphere (`jarvis-orb`, `size="focus"`), a single natural-language status line (`"Sẵn sàng hỗ trợ bạn"`), and one prominent rounded composer capsule.
2. **Event-Driven Active States (`Screen B`):** `"Hủy lượt này"`, `"Dừng phát"`, `"Yêu cầu xác nhận"`, concise outcome strip (`"Chi tiết"`, `"Sao chép"`, `"Nghe lại"`), contextual Cloud consent bar, and error guidance appear only when a real turn, tool, speech job, or HTTP validation event requires them.
3. **Orb Preserved Alongside Conversation (`Screen C`):** Opening `Hội thoại` docks a 420 px right transcript drawer while flexing `.focus-stage` so the Particle Sphere remains live and centered in the remaining space without wiping the composer draft.
4. **Navigation & System Health On Demand (`Screen D`):** Navigation moves behind a modal slide-over `NavigationDrawer`, device/backend/SSE/Cloud/Voice telemetry moves into `ConnectionStatusPopover`, and quick computer shortcuts collapse behind the composer `+` (`QuickActionsPopover`).

---

## 2. Before vs. After Resting Clutter Reduction

| Metric (`1366×768` Idle Resting State) | Previous Centered UI (`centered-home-idle-1366.png`) | Agora Focus Mode (`screen-a-idle-focus-1366.png`) |
| --- | --- | --- |
| Permanent left sidebar | Visible (9 interactive links/buttons) | Removed (`#nav-menu-btn` slide-over `NavigationDrawer`) |
| Visible interactive resting controls | **24 controls** (9 sidebar + 4 topbar + 5 quick-action chips + model select + chat link + textarea + disabled voice btn + send + expandable card toggle) | **8 controls** (`#nav-menu-btn`, brand link, `#conv-drawer-toggle`, `#status-popover-btn`, `#owner-menu-btn`, `#quick-actions-btn`, `#focus-command`, `#focus-send-btn`) |
| Header height | Stacked badges bar (~60 px + 224 px left column) | Single sticky **56 px** translucent bar |
| Visible `<select>` dropdowns at rest | 1 (`Mock (Local)`) | **0** (moved into `ConversationDrawer` & `/chat`) |
| Visible checkboxes at rest | 0 on Home (permanent checkbox previously on `/chat`) | **0** (`CLOUD_CONSENT_REQUIRED` handled contextually inline on Qwen HTTP 400) |
| Visible technical status cards | 4 badges/accordion (`Device`, `Qwen Cloud`, `Voice`, `Thông số hệ thống`) | **1 consolidated pill** (`#status-popover-btn` + contextual details popover) |
| Hero Orb dimensions (`1366` / `1728` / `1920`) | 260 px fixed | **292 px** (`1366×768`) · **344 px** (`1728×960` & `1920×1080`), **0 px** horizontal center delta |

---

## 3. Progressive Disclosure Map (Where Hidden Controls Live)

| Capability | Default Idle Screen | Revealed On Demand |
| --- | --- | --- |
| Page routing (`Trợ lý AI`, `Trò chuyện`, `Công cụ`, `Ứng dụng`, `Lịch sử`, `Cài đặt`, `Thiết bị Agent`, `Đăng xuất`) | `#nav-menu-btn` (`☰`) icon only | `NavigationDrawer` (`#jarvis-nav-drawer`, `aria-modal="true"`, Escape closes & restores focus) |
| Windows Agent status, Device picker, SSE stream health, Qwen Cloud status, Voice config status, Backend & PostgreSQL health | Single consolidated pill (`• Sẵn sàng` / `• Đang thực thi` / `• Agent ngoại tuyến`) | `ConnectionStatusPopover` anchored to `#status-popover-btn` with manual Refresh & `/devices` + `/settings` links |
| Account username, Cài đặt, Thiết bị Agent, Đăng xuất | Compact user avatar button (`#owner-menu-btn`) | Dropdown menu anchored to top-right |
| Quick tasks (`Mở ứng dụng`, `Mở website`, `Kiểm tra máy tính`, `Xem công cụ`) | Composer `+` button (`#quick-actions-btn`) | `QuickActionsPopover` above `+` |
| Full scrollable chat transcript, conversation switcher / create / delete, Model selector (`Mock`, `Qwen Plus`, `Qwen Flash`), markdown replies, message copy/replay, `"Mở toàn trang"` `/chat` | Hidden on fresh load (`focusTurnId`/`focusToolId` start `null`) | `ConversationDrawer` toggled via `Hội thoại` (`#conv-drawer-toggle`) or `"Xem đầy đủ"` |
| Raw Windows Agent JSON output, timestamps, tool execution breakdown | Single-line / concise summary (`"CPU 86.8% · RAM 94.5%"`, `"Đã đặt âm lượng 40%"`) | `ExecutionDetailSheet` modal opened via `"Chi tiết"` |
| Qwen Alibaba Cloud consent | None shown (local commands bypass consent in `AiTurns.java`) | Contextual `.consent-bar` (`Đồng ý & gửi tới Qwen` / `Hủy`) triggered only when backend returns HTTP 400 `"Confirm sending conversation text to Qwen."` |
| Tool approval (`PENDING_APPROVAL`) | None when idle | `ApprovalDialog` auto-opens via `seenApprovalIds` effect + inline `"Yêu cầu xác nhận — Xem & Duyệt"` pill if closed undecided |
| Voice Stop / Replay | Hidden unless voice configured/completed | `Dừng phát` during `activeSpeechJob()`, `Nghe lại` when voice enabled & turn completed |

---

## 4. Modified & New Frontend Files

- **Shell & Global Focus Chrome**
  - [`owner-layout.ts`](file:///D:/jarvis/jarvis-web/src/app/layout/owner-layout.ts): Replaced persistent sidebar and multi-badge topbar with 56 px Focus header (`#nav-menu-btn`, brand link, conditional `Hội thoại` toggle on `/`, consolidated `#status-popover-btn`, `#owner-menu-btn`), plus focus restoration back to `#nav-menu-btn`, `#status-popover-btn`, and `#conv-drawer-toggle` on drawer/popover close.
  - [`navigation-drawer.ts`](file:///D:/jarvis/jarvis-web/src/app/layout/navigation-drawer.ts): Modal slide-over navigation drawer (`role="dialog"`, `aria-modal="true"`) focusing `#closeBtn` on open and closing on Escape.
  - [`connection-status-popover.ts`](file:///D:/jarvis/jarvis-web/src/app/layout/connection-status-popover.ts): Anchored telemetry popover pre-fetching health without flashing `CHECKING` on revisit and supporting multi-device selection, SSE state, Qwen Cloud summary, Voice state, Backend (`UP`/`UNAVAILABLE`), and PostgreSQL (`UP`).
- **Focus Experience (`/`)**
  - [`dashboard.ts`](file:///D:/jarvis/jarvis-web/src/app/features/dashboard/dashboard.ts), [`dashboard.html`](file:///D:/jarvis/jarvis-web/src/app/features/dashboard/dashboard.html), [`dashboard.scss`](file:///D:/jarvis/jarvis-web/src/app/features/dashboard/dashboard.scss): Immersive centered Focus stage with instant `chatThinking` feedback on submit, safe draft clearing (clears only if unchanged on HTTP `next`), separate `cancellableTurn` (`QUEUED`/`RUNNING`) vs `turnActive` (`QUEUED`/`RUNNING`/`WAITING_TOOL`) so `[× Hủy lượt này]` never lingers alongside completed outcomes, concise tool/turn outcome strip, contextual Qwen consent bar, and full-viewport clean centering without `--accent-indigo` fallback bugs.
  - [`conversation-drawer.ts`](file:///D:/jarvis/jarvis-web/src/app/features/focus/conversation-drawer.ts): Docked 420 px desktop / overlay mobile transcript drawer with live SSE `toolHistory` merge, conversation CRUD, model selector, markdown rendering, copy/replay, and Escape close.
  - [`execution-detail-sheet.ts`](file:///D:/jarvis/jarvis-web/src/app/features/focus/execution-detail-sheet.ts): Native `<dialog>` wrapping `<jarvis-execution-card [request] [showRawOutput]="true">` on `"Chi tiết"`.
  - [`quick-actions-popover.ts`](file:///D:/jarvis/jarvis-web/src/app/features/focus/quick-actions-popover.ts): Anchored `+` command menu.
- **Core State, Visual Core & Route Alignment**
  - [`workspace-state.ts`](file:///D:/jarvis/jarvis-web/src/app/core/services/workspace-state.ts): Concise natural Vietnamese state labels (`aiStateInfo`, `describeRunningAction`) + shared `conversationDrawerOpen`, `focusTurnId`, `focusToolId`, and `activeRunningTool` signals.
  - [`particle-sphere.ts`](file:///D:/jarvis/jarvis-web/src/app/shared/particle-sphere.ts): Selector alias `jarvis-orb`, `focus` size preset (`clamp(280px, 38vh, 344px)` desktop / `228px` compact mobile, 600 particles), golden-ratio star color distribution, and `closest-side circle` halo radial gradient removing outer circular box clipping.
  - [`icon.ts`](file:///D:/jarvis/jarvis-web/src/app/shared/icon.ts): Added `'menu'`, `'more'`, `'expand'`, `'panel-right'` icons.
  - [`chat.scss`](file:///D:/jarvis/jarvis-web/src/app/features/chat/chat.scss): Updated `.chat-core-shell` height calc from `52px` to match the new `56px` sticky header.

---

## 5. Verification, Performance & Regression Results

All verification runs executed after the final frontend edit (`npm.cmd run build` on `D:\jarvis\jarvis-web`, real `jarvis-server`, `jarvis-agent`, PostgreSQL 16 on port `55432` with isolated E2E schema, and real Microsoft Edge Chromium via Playwright).

1. **Production Build (`npm.cmd run build --prefix D:\jarvis\jarvis-web`)**
   - Passed cleanly in `3.676s` (`0` errors, `Initial total: 400.74 kB`, lazy `dashboard` chunk `51.20 kB`).
2. **Focus Mode E2E Suite (`verify-agora-focus-e2e.cjs`) — `VERIFICATION_PASSED`**
   - **Multi-viewport fit (`0` horizontal overflow):**
     - `1366×768`: `scrollWidth = 1366`, Orb `292×292 px`, center delta `0 px`, header `56 px`, **8 resting controls**
     - `1728×960`: `scrollWidth = 1728`, Orb `344×344 px`
     - `1920×1080`: `scrollWidth = 1920`, Orb `344×344 px`
   - **Real Animation Continuity:** `85` `requestAnimationFrame` steps in ~650 ms (`pixelsChanged: true`), smooth particle drift & palette shifts (`idle` -> `thinking` -> `executing` -> `offline` -> `idle`).
   - **Keyboard & Focus Management:** Escape closed `ConnectionStatusPopover`, `NavigationDrawer`, `QuickActionsPopover`, and `ConversationDrawer` and returned focus cleanly to `#status-popover-btn`, `#nav-menu-btn`, `#quick-actions-btn`, and `#conv-drawer-toggle` respectively (`true` for all 4 checks).
   - **Tool Permissions, Approval & Real Execution:** Confirmed disabled `get_system_metrics` displays `.composer-error` with contextual `Mở Công cụ` link (`403` handled cleanly), enabling permission triggers auto-opened `ApprovalDialog` (`PENDING_APPROVAL`) -> `Cho phép` -> live Windows CPU/RAM readout -> `ExecutionDetailSheet` raw payload -> real Trusted Action `"Đặt âm lượng thành <vol>%"` transitioning through live cyan `"Đang điều chỉnh âm lượng..."` (`executing`) to `"Đã đặt âm lượng <vol>%"` with cancel pill hidden cleanly upon finish.
   - **Conversation Drawer & Cloud Consent:** Composer draft (`"Bản nháp đang viết dở khi mở Hội thoại"`) preserved while toggling `ConversationDrawer`; model selection (`qwen-plus-character`) + non-local prompt triggered contextual `.consent-bar` without any permanent checkbox; `Hủy` preserved user text.
   - **Network & SSE Efficiency:** `1` single `EventSource` connection (`/api/v1/devices/events`); `0` `GET /permissions` polling calls during 16 s idle heartbeat stream; offline -> online Agent recovery verified cleanly; `0` unhandled `pageerror` exceptions and `0` HTTP `>=500` responses.
3. **Secondary Routes Smoke Test (`verify-secondary-routes-smoke.cjs`) — `SECONDARY_SMOKE_PASSED`**
   - Navigated via `NavigationDrawer` across `/devices`, `/tools`, `/tools?tab=apps`, `/history`, `/settings`: `0` `pageerror`, `0` 5xx responses, `0` horizontal overflow at `1366×768`, **`toolsPermGets: 0`** during 12 s idle on `/tools`, and **`sseCount: 1`**.

---

## 6. Visual & Animation Artifacts

- **Before Comparison:**
  - Centered pre-simplification baseline (`1366×768`): [centered-home-idle-1366.png](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-centered/centered-home-idle-1366.png)
- **Agora Focus Walkthrough Recording (`.webm`, `1366×768`):**
  - [jarvis-agora-focus-walkthrough.webm](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/jarvis-agora-focus-walkthrough.webm)
- **Captured Screens (`1366×768`, `1728×960`, `1920×1080`):**
  - Screen A (Idle Focus): [1366×768](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-a-idle-focus-1366.png) · [1728×960](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-a-idle-focus-1728.png) · [1920×1080](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-a-idle-focus-1920.png)
  - Screen B (Active / Approval / Outcomes): [Thinking](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-b-thinking-1366.png) · [Executing](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-b-executing-1366.png) · [Approval Dialog](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-b-approval-dialog-1366.png) · [CPU/RAM Outcome](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-b-outcome-metrics-1366.png) · [Volume Outcome](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-b-volume-outcome-1366.png) · [Detail Sheet](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-b-detail-sheet-1366.png) · [Contextual Cloud Consent](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-b-cloud-consent-1366.png)
  - Screen C (Conversation Drawer Open): [1366×768](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-c-conversation-drawer-1366.png) · [1728×960](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-c-conversation-drawer-1728.png)
  - Screen D (Popovers & Drawer): [Status Popover](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-d-status-popover-1366.png) · [Navigation Drawer](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-d-navigation-drawer-1366.png) · [Quick Actions `+`](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-d-quick-actions-1366.png)
  - Additional Verified States: [Offline Agent Recovery State](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-offline-focus-1366.png) · [`/chat` Full Page](file:///C:/Users/hieup/.gemini/antigravity/brain/384a3280-e340-44f5-a36c-11f74bb1210f/screenshots-agora/screen-chat-page-1366.png)

---

## 7. Known Scope Boundaries & Honest Limitations

1. **Voice / TTS Live Audio Playback (`NOT VERIFIED IN HEADLESS E2E`):** The Focus Mode UI binds `Dừng phát` and `Nghe lại` directly to `WorkspaceState.activeSpeechJob()` and `SpeechService.stop()` / `SpeechService.replay()`. Live Qwen TTS synthesis requires a configured external Qwen TTS API key and active Windows audio output, so end-to-end audio speaking state transitions could not be synthesized in the keyless E2E database (`speechStatus: "NOT CONFIGURED IN HEADLESS E2E"`).
2. **Legacy Repository E2E Selectors (`tests/e2e/*.cjs`):** Pre-existing test scripts such as `tests/e2e/tools-permissions-refresh.cjs` and `session-06.cjs` were not edited in this UI phase; they still query the pre-Focus permanent sidebar link `nav('Devices')` (`getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name: 'Devices' })`) and old `h1: "JARVIS"` heading, both replaced by `#nav-menu-btn` -> `"Thiết bị Agent"` and the minimal 56 px brand bar.
3. **Secondary Screens (`/tools`, `/history`, `/settings`, `/devices`):** Intentionally kept functional without redesign in this phase per design-first scope; zero-regression routing, horizontal fit, and SSE stability were verified via `verify-secondary-routes-smoke.cjs`.

