
# Gemini quota and fallback design
Date: 2026-11-17.

## State and policy
GeminiModelRouter is independent of the semantic validator and Windows executor. Default order:
gemini-4-hydrogen -> gemini-3.8-flash -> gemini-3.6-flash -> gemini-3.5-flash-lite -> gemini-3.1-flash-lite.
The Owner can reorder/disable models, select separate Chat/Planner primaries, disable automatic fallback, and opt into temporary fallback.

Only explicit daily quota metadata confirms daily exhaustion. Google states that limits are per project and daily reset is midnight Pacific; see [rate limits](https://aistudio.google.com/docs/rate-limits). GeminiQuotaStore therefore uses a stable configured project reference, not API-key identity. This reference is an operator label, not an API-verified project ID. Rotate keys without resetting it for the same project.

| Signal | Handling |
|---|---|
| 429 with structured per-day quota metric/ID | Persist DAILY_QUOTA_EXHAUSTED until next America/Los_Angeles midnight; try next approved model |
| Daily metric with quota value 0 | Persist ZERO_DAILY_QUOTA; never treat the UI dashboard as permission to call it repeatedly |
| RPM / TPM metadata | Respect retry metadata, allow at most one bounded same-model retry; temporary fallback only if explicitly enabled |
| 429 without reliable metadata | RATE_LIMIT_UNKNOWN; never mark exhausted for the day |
| 401 / 403 | Stop with authentication failure; no cross-provider fallback |
| 404 | Persist model unavailable with finite cooldown; no model-ID invention |
| 400 schema / invalid proposal | Stop; no model switch to evade validation |
| 402 / failed precondition | Stop; do not activate billing |
| 5xx | Bounded retry within deadline; not a daily quota event |
| Transport timeout / cancellation | Cancel locally; no Windows dispatch from an incomplete proposal |

Each inference invocation has at most five attempts by default and a 30-second total budget. Transient retry requires a short provider wait fitting the remaining budget. A three-round semantic limit remains. Model fallbacks do not create a new turn or reset that limit.

## Persistence and concurrency
V13 adds gemini_preferences, gemini_model_state and gemini_attempts plus actual_model/cloud_scope on ai_requests. Every attempt is recorded before the HTTP request. Admission uses a PostgreSQL transaction-level advisory lock for the configured project, observes in-flight reservations and applies conservative RPM/TPM forecasts. Owner-supplied RPM/TPM/RPD values are estimates; RPD forecasts never become a provider-confirmed exhaustion signal. Limits across models are not summed into a guaranteed account quota.

An expired RUNNING attempt becomes INTERRUPTED after a grace interval; its prior usage is not silently erased. Confirmed daily state survives restart and API-key rotation. Actual response usage replaces reservations when available. Unknown token consumption remains unknown.

America/Los_Angeles is used with ZonedDateTime, not a fixed UTC offset. Tests cover winter, summer and the DST transition. The API returns UTC reset instants; the UI uses Intl for Pacific and +07:00 for Vietnam.

## Safe continuation
All model attempts within an invocation use the same immutable sanitized context and pinned verified result references. Only after a valid proposal is obtained does Java start or advance AgentTasks. A fallback after a completed tool receives current verified evidence. Existing duplicate-step guards, request IDs, Approval and reconciliation remain intact.

Integration evidence: a synthetic approved tool completed once; the next Hydrogen review hit simulated daily quota; Flash continued that same task. Three provider attempts produced one tool request, not duplicate dispatch. Idempotent replay did not issue another provider request. Separate tests verify provider-specific consent and prohibit Qwen video evidence from becoming Gemini context.

On backend restart, unfinished inference is failed safely by the existing worker; it is not blindly reissued. Waiting tool tasks retain the existing reconciliation path. Unknown external side effects are not inferred as success.

## Settings and privacy
Only Owner-authenticated, CSRF-protected /api/v1/ai/gemini/settings can change configuration. The API never returns credentials. Settings display primary and last successful model, per-model forecasts, confirmed provider blocks and last errors. Quota forecasts are explicitly labeled estimates. No heartbeat-driven model polling was added.

## Remaining boundaries
Actual RPD exhaustion was not forced on the live account: fallback evidence is simulated. Provider metadata variants not recognized by the classifier fail as unknown temporary limits, not false day exhaustion. The client cannot verify billing linkage from an API key; free-only operation relies on the dedicated unbilled project and Owner confirmation described in the integration report. No new live calls are authorized after the recorded 16.
