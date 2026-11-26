
# Session 10.2.7 — Gemini Auto-Fallback
Date: 2026-11-17. Overall status: PARTIAL, staged only.

## Runtime audit and preservation
Observed active release: session-10-2-2-qwen-planner, sequence 1025, Flyway V12. Before hashes are in evidence/production-before.json. No production migration, runtime restart, production preference update, secret rewrite, default Java change or Windows action was performed for this session. The earlier removed daily token cap remains disabled.

To prevent the running Angular dev server hot-reloading an incomplete upgrade, candidate source is provided under the staged release with a reviewable source.patch; main runtime source/artifacts remain untouched. The three requested reports are copied to docs. Installing the candidate requires a separate acceptance/deployment action.

## Implemented
- Gemini Interactions REST transport, structured JSON and native submit_plan proposals from the real enabled Tool Registry.
- Independent Chat and Semantic Planner models, actual-model/usage tracking.
- Persistent per-project/model fallback state, conservative concurrency admission and Pacific DST-aware reset.
- Explicit Google consent and frozen allowed-model scope per turn; provider-isolated history/result evidence.
- Owner/CSRF Settings for provider, primaries, model order/enabled flags, auto/temporary fallback and quota diagnostics.
- DPAPI helper and backend environment loading; credentials removed from Agent environment.
- V13 migration only exercised on isolated PostgreSQL.
- Qwen, Policy, Approval, Trusted Scope, pairing, browser automation and existing voice code retained. No AMD integration or hardcoded Vietnamese routing.

## Verification
| Area | Result | Evidence / limits |
|---|---|---|
| Maven clean verify | PASS | Server 103 tests, 3 opt-in live tests skipped; Agent 16 tests, 2 microphone opt-ins skipped; no failures/errors |
| Angular production build | PASS | Final assets built with production Angular configuration |
| Provider parser / schema / errors / HTTP cancellation | PASS | GeminiProviderTest, including native/JSON fixtures |
| Daily/RPM/TPM/unknown 429, auth, zero quota, unavailable, all exhausted | PASS (simulation) | Typed error classifier and bounded router tests |
| Quota concurrent admission / restart / key rotation | PASS | Three PostgreSQL integration cases |
| Consent / Owner / CSRF / secret DTO / idempotency | PASS | Real backend integration with fake provider responses |
| Fallback after verified tool | PASS (fake Agent) | Same turn, three provider attempts, one approved tool request |
| Independent Chat/Planner | PASS (simulation) | Different models, combined usage and actual model |
| API model inventory | PASS | HTTP 200; all five requested IDs listed |
| Live 3.1 Flash-Lite JSON battery proposal | PASS | Correct get_battery_information proposal; no battery read dispatched |
| Live 3.5 Flash-Lite native channel proposal | PASS | Typo handled; full channel name, Brave, INDEX=1, verified-reference plan |
| Hydrogen / 3.8 live generation | PARTIAL / NOT ACCEPTED | Timeout / high demand; not daily exhaustion |
| Full live holdout / fair Qwen benchmark | NOT VERIFIED | Initial complex schema errors and service failures consumed budget |
| Desktop WebView2 | PASS (UI/API fixture scope) | Actual copied native EXE, separate profile/DB: login, settings save via CSRF, Gemini consent cancel/confirm, no live inference |
| V12->V13 and restore V12 | PASS | Separate databases, old and candidate JAR health, retained probe data |
| Real Windows battery/RAM/video execution through Gemini | NOT VERIFIED | Generation tests intentionally did not dispatch Windows actions |
| Real playback / TTS / microphone | NOT VERIFIED | No claim of playback or speech acceptance |
| Provider-confirmed actual daily exhaustion | NOT VERIFIED live | Simulation only; did not burn quota to force it |
| No billing activation / excluded models / no Qwen auto-switch | PASS code/simulation | No billing action; Carbon/Argon rejected |
| Unconditional zero paid charges | NOT VERIFIED | API key cannot prove billing linkage; Owner confirmation is required |

Initial failures are preserved: complex decoding schema produced errors; the first full Maven attempt lacked locally installed Sherpa artifacts. Existing verified SHA-256 dependencies were reused without changing wake-word code/models. Desktop tests caught inaccessible select labels, a missing CSRF wrapper and a startup provider-selection race; all were corrected. Sending now waits for a real provider selection, and the final native test passed. A dummy-secret DPAPI round trip passed after normalizing ciphertext line endings; no real key was written by that test.

## Live request ledger
Owner approved 12 requests then 4 more. Total 16: one model inventory, fifteen inference attempts. No further calls. Known successful usage is 4,321 input + 454 output = 4,775 tokens, including reported thinking. Token consumption of failed/time-out calls is not known. Account quota/billing was not independently inspected.

The reported YouTube request succeeded at the proposal/validation layer on gemini-3.5-flash-lite. This is one sample, not proof that Lite is universally better. Hydrogen remains configurable as primary but cannot be marked live PASS from this run.

## Candidate and installation boundary
Stage: .local/session-10-2-7-gemini-auto-fallback
Sequence: 1027. Minimum migration: 12. Candidate migration: 13. Current runtime stays 1025/V12.
The staged Agent is the exact active Agent artifact, preserving its existing tools/wake-word behavior. Candidate server and UI carry the Gemini changes. Source and patch are review artifacts, not automatically applied.

After acceptance: back up database, current JARs, active manifest and installed Angular assets; apply reviewed source; ensure the launcher recognizes the candidate; install V13 and the matching UI as one reviewed update; configure GEMINI_API_KEY via the DPAPI helper or User environment before starting the server (restart it after changing a credential); confirm a dedicated unbilled project in Settings; enable Gemini and give explicit per-turn consent. Do not merely replace the server while leaving the old Desktop assets installed.

Rollback after a V13 deployment requires restoring the V12 database backup plus the old matching JAR/UI/manifest; do not reset Flyway or delete V13 metadata in place. Rehearsal restored to a different database and verified V12 startup/probe preservation.

See [provider research](../research/gemini-provider-integration.md) and [fallback design](../research/gemini-quota-fallback-design.md). SHA-256, changed-file manifest, source patch and sanitized evidence are included in the candidate.


## Staged artifact hashes

Server: CF4214F7117E5C8494F0C1D8DED371107FB900A330E7E4AA460BD8BAA1D05BD4

Agent (unchanged): 0724ECEB8C397EC2023C8369B7CE25E17F80FC374E440736618ABAF948CBFB50

Angular index: 2E32C6C1F3B848ABB49D238C0A56BDBCE34C9E98A950402B2B186374C063C57B

Source patch: 14CE83CAEB8613E1F1A54D09E4C19EA3AA31379EA38D445D3FADF5B5C7D5C137

Final checks: production Flyway read-only query is V12; active manifest and production JAR hashes match the audit. The 40-file source patch passes git apply --check. The leakage scan compared both configured provider secrets without printing them. Dummy-secret DPAPI round trip PASS; no real key was saved. Final WebView2 and rollback logs correspond to the final server artifact. No source patch was applied to the running repository.
