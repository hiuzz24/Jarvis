# NEXA Architecture — Observation-Driven Multi-Step Execution

## 1. End-to-End Pipeline

```text
User Natural Language Request
  └─> AiTurns.claim() (loads owner/device/consent scope, recentBrowserContext, recentVideoList, verifiedEvidence)
        └─> Gemini / Qwen Provider (SemanticPrompt v3 + GeminiPlanSchema / ToolCatalog)
              └─> SemanticPlans.proposal()
                    ├─ Single-step search only (output=OPEN_RESULTS) -> SearchQuerySource.preserve() -> browser_open_in(search URL)
                    └─ Multi-step observation + selection (output=OPEN_VIDEO / list) ->
                         Step 0: youtube_entities(query, channel?, _browser) -> SearchQuerySource.preserve()
                         Step 1: browser_open_in(browser, resultReference={source:"previous"|"recent", selection})
              └─> GoalPolicy.validate() & SemanticRuns.bindGoal()
                    └─> AgentTasks.start() -> agent_tasks & agent_task_steps (dependency linked)
                          └─> AgentTasks.advance()
                                ├─ Resolve resultReference via YouTubeSelection (from step 0 verified_result or VerifiedVideoLists)
                                ├─ Evaluate ToolPolicy & ToolRequests.propose() (per step, per device, per browser identity)
                                ├─ Dispatch via ToolDispatcher -> Windows Agent
                                ├─ ToolResults validation (fresh sampledAt, schema check, scope check)
                                └─ AgentTasks.reconcile() -> Next READY step OR finish() -> IntelligenceAnswer -> Workspace / Ambient
```

---

## 2. Phase B Architecture Audit & Before/After Evolution

| Capability | Existing Before Session 12 | Limitation Identified | Action | After Session 12 | Remaining Limitations |
|---|---|---|---|---|---|
| **Single-goal planner** | Supported `SEARCH` -> `OPEN_RESULTS` with `browser_open_in` | Did not distinguish results-page navigation from multi-step search+open | **Extend** | Preserved intact while cleanly coexisting with `OPEN_VIDEO` multi-step goals | Live cloud prompt adherence depends on Gemini/Qwen following updated `SemanticPrompt` |
| **Multi-step planner & GoalPolicy** | Supported `resultReference` + `dependsOn` in schema/parser | `GoalPolicy` rejected `action=SEARCH` when `allowOpenVideo=true`; `GeminiPlanSchema` exposed `id`/`dependsOn` and union `arguments` caused `DEPENDENCY` & `TOOL_ARGUMENTS` failures on real `gemini-3.5-flash-lite` proposals | **Extend & Harden (`1037`)** | Separates Semantic Plan from Java-normalized Executable Plan: `GeminiPlanSchema` omits `id`/`dependsOn`; `SemanticPlans` deterministically assigns step IDs, resolves unambiguous `previous` dependency provenance, and cleans union-schema blank/echo slots while strictly rejecting conflicts, ambiguity, self-deps, literal watch URLs, and unknown arguments | General multi-site DOM automation beyond YouTube remains out of capability scope |
| **Query preservation** | `SearchQuerySource` preserved leading words (`trực tiếp`, `livestream`) for single-step `OPEN_RESULTS` | Stopped matching when trailing follow-up clauses appeared; Unicode `\b` failed on `mở`; skipped on `youtube_entities` | **Extend** | Preserves queries with trailing follow-up clauses in both `OPEN_RESULTS` and `youtube_entities` using Unicode boundaries | Still relies on the model not dropping non-prefix words inside the phrase |
| **Sequential execution & dependency graph** | `AgentTasks` persisted ordered `agent_task_steps` with `dependency` FK and `position` | No `_selectedTitle` carried into native launch receipts; `NOT_FOUND` on step 0 showed generic selection prompt | **Extend** | Propagates `_selectedTitle` into `verified_result` for human-readable receipts; reports `"Không tìm thấy video phù hợp..."` when search yields `NOT_FOUND` | Strictly sequential execution graph (no parallel fan-out needed for current tools) |
| **Browser observation & selection** | `YouTubeEntities` extracted `videoRenderer`/`channelRenderer` in isolated Playwright context | Did not filter sponsored ads or unrequested Shorts before indexing top candidates; `YouTubeSelection` only matched exact title | **Extend** | Skips ads (`ad=true`), prioritizes standard videos/livestreams unless `"short"` is requested, supports exact + unambiguous substring title match | Managed Playwright context is separate from personal Brave/Chrome logged-in tabs (by design) |
| **Browser mode separation** | Native launch (`mode=normal`, PID) vs Playwright managed mode (`tabId`) | Same, plus `_browser` on `youtube_entities` wasn't populated by `SemanticPlans` for non-legacy proposals | **Extend** | Populates `_browser` from `goal.browser` on `youtube_entities` so `"mở video thứ 2"` inherits Brave cleanly | Cannot inspect or read DOM inside an already-open personal Brave tab without an approved browser extension |
| **Approval orchestration & Policy** | Per-step `ToolPolicy`, `AutomaticScope`, CSRF, `ToolPermissions` | `youtube_entities` had no default `ALWAYS_ASK` fallback in `ToolPermissions.allowed` | **Extend** | `youtube_entities` allowed by default in `ALWAYS_ASK` (still requires approval unless explicitly granted read-only `TRUSTED_SCOPE`); explicit `BLOCKED` always wins | Each dynamic `browser_open_in` URL still checks policy at resolution time unless matched by a valid `TRUSTED_SCOPE` |
| **UI progress & errors** | `NexaTaskSummaryComponent` + `NexaSearchResultsComponent` + `WorkspaceState` | Omitted per-step tool names, counts, receipts, and `browser_open_in` status badges on video cards; blamed user on `SEMANTIC_PROPOSAL_INVALID` | **Extend** | Shows step totals (done/running/waiting/failed), Vietnamese tool titles, receipts, card badges (`Đã gửi tới trình duyệt`), and diagnostic-specific error reasons | — |

---

## 3. Shared Multi-Step Contract (`Gemini` & `Qwen`)

Both cloud providers share one backend contract (`SemanticPrompt.SYSTEM` + `SemanticPlans.proposal` + `GoalPolicy.validate`):
1. **`ACTION` goal fields (all 8 required):** `action`, `browser`, `searchTarget`, `searchContext`, `output`, `allowOpenVideo`, `allowPlayback`, `ambiguous`.
2. **Search Results Only:** `action="SEARCH"`, `output="OPEN_RESULTS"`, `allowOpenVideo=false`, `allowPlayback=false`, 1 step (`browser_open_in` with pinned `browser`, no `url` — Java generates search URL).
3. **Search + Select + Open/Play Video:** `action="OPEN_VIDEO"` (or normalized `SEARCH` with `resultReference`), `output="OPEN_VIDEO"`, `allowOpenVideo=true`, `allowPlayback` matches user request, 2 steps:
   - Step 0: `youtube_entities` with preserved `query` (and `channel` when constrained).
   - Step 1: `browser_open_in` with pinned `browser` and `resultReference: { source: "previous", kind: "videos", selection: "INDEX"|"RANDOM"|"RANDOM_OTHER"|"ANY"|"SINGLE"|"TITLE", index?, title? }`.
4. **Url Resolution:** Models may never supply `https://www.youtube.com/watch?v=...` directly without `resultReference`; Java resolves the actual candidate URL solely from Agent-verified `verified_result` JSON in Step 0 or an owner/device/provider/conversation-scoped `VerifiedVideoLists` record within 15 minutes.

---

## 4. Security & Privacy Invariants Preserved

- **Prompt Injection Defense:** Observed page titles/channels are filtered for credentials (`ToolCatalog.sensitive`), HTML-escaped/rendered safely, and never inspected for downstream commands; `YouTubeSelection` only extracts verified `https://www.youtube.com/watch?v=...` URLs.
- **Native Profile Isolation:** Managed Playwright observation runs in an isolated `BrowserContext` without copying cookies, tokens, history, or remote-debugging ports from the Owner's personal Brave/Chrome/Edge profile. Final native launch passes only the verified HTTPS URL to the verified browser executable (`ToolCatalog.browserIdentity`).
- **Mid-Task Revocation & Cancellation:** Every step evaluates `ToolPolicy.evaluate()` independently right before dispatch. Revoking a tool or disconnecting/revoking the device stops subsequent steps with `PERMISSION_REQUIRED` / `AGENT_OFFLINE` and records `PARTIALLY_SUCCEEDED`.
- **Truthful Receipts:** Native launches (`launchPid`) report `"Đã gửi video “<title>” tới Brave."` and never falsely claim in-page video playback; requested playback on native browsers honestly reports `PARTIALLY_SUCCEEDED` (`PLAYBACK_NOT_VERIFIED`).
- **Stabilization Hardenings (`1038`):**
  - **`OPEN_SITE` & Failed-Turn Context Boundary:** Opening a homepage (`"mở youtube ở brave"`) maps to single-step `OPEN_SITE` (`searchTarget=""`, `allowOpenVideo=false`, `allowPlayback=false`). `SemanticRuns.context()` limits `recentRequests` to `r.status='SUCCEEDED'` with matching `consent_revision` so failed/aborted turns cannot bleed into subsequent standalone prompts.
  - **Anti-Split Channel Guard & Index Echo Normalization:** `SemanticPlans` raises `CHANNEL_SCOPE_CONFLICT` if `youtube_entities` slices a non-`@handle`/`UC...` `channel` directly out of `goal.searchTarget` while keeping an incomplete query fragment; tolerates safe `title` echoes paired with deterministic `INDEX` `resultReference`; and propagates `_playbackRequested` when `goal.allowPlayback=true` on native `browser_open_in` steps without `youtube_media`.
  - **YouTube Extraction vs Age-Gate Readiness:** `YouTubeEntities` cross-checks `lockupViewModel` (`LOCKUP_CONTENT_TYPE_VIDEO`), `backgroundPromoRenderer` sign-in/age-gate prompts (`hasSignInPromo`), and rendered DOM watch anchors (`domWatchCount`), raising `ToolFailure(Error.CONTENT_NOT_READY)` instead of misreporting `NOT_FOUND` when signed-out results are blocked or unextracted.
