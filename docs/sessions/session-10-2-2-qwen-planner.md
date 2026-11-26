# Session 10.2.2 — Qwen planner candidate

**Overall PARTIAL.** Follow-up ordinal selection now works against pinned video evidence. Model semantic reliability and channel-only retrieval still have failures. Candidate is staged for review and isolated testing.

## Active runtime

At the start of this session, actual active-release.json was session-10-2-1 sequence 1021 and migration 12. Both installed JAR hashes matched metadata and the production Flyway query returned 12. This differs from the request's expected 10.1.1/V11 state. This session preserves that observed state and does not downgrade it. Test services use dedicated PostgreSQL on 55440, random schemas, separate credentials and ports.

## Changes and root cause

The prior follow-up logged only PROPOSAL_SHAPE. Raw historical runtime output was unavailable, so its exact rejected field cannot be proven. Source inspection found incompatible expectations for an omitted browser, ambiguous recent evidence, and separate planner/executor SQL reads. This candidate pins a verified step UUID in the server-side work item and then in the persisted plan. Both model context and dispatch refer to that evidence. Java enforces owner, conversation, device, consent, successful result, TTL and original array order.

The model receives a list of public video titles and one-based positions. It selects a typed index, random/other selector, browser or clarification. Watch URLs and installation details are resolved by Java. Same-plan previous references remain restricted to the preceding validated search. Missing or expired evidence fails closed with a message asking for a new search.

Protocol version 2 is advertised in the prompt and validated when supplied. Version-less proposals from 10.2.1 remain compatible. Unknown versions, extra fields and duplicate JSON keys are rejected. Catalog retains all enabled registry tools with arguments, result metadata, risk and required permissions. Availability, preconditions, identity and policy are checked at execution. No phrase-based tool filtering is used.

Model review becomes opt-in with continueAfterTools. The execution loop retains the three-round and five-step bounds. A successful identical tool and arguments cannot be re-executed by a review continuation. Format repair strips a single complete JSON fence before strict validation. Full model-based repair is not implemented in this candidate. Rejected semantic proposals stay rejected.

YouTube uploads mode adds view=uploads with a channel and no query. The Agent verifies channel identity and reads the selected Videos grid. Live extraction returned NOT_FOUND despite verifying the channel. This path remains PARTIAL.

## Validation and evidence

| Area | Result | Observation |
| --- | --- | --- |
| AI-first routing | PASS for source and integration gates | No main-source legacy parser references. Provider-offline requests do not dispatch; authenticated Cancel and direct Tools remain available. |
| YouTube search/open | PASS navigation, PARTIAL playback | Live Qwen, 5 real results, correct Brave URL after 2 Approval decisions. 14,143 ms end-to-end. PLAYBACK_NOT_VERIFIED. |
| Follow-up “Mở video thứ hai.” | PASS in Windows run | Turn bdc3b837-29c8-4c15-8d4f-7a0c8d020806 opened the second URL of the latest stored list, 2,974 ms. Evidence UUID was the same in planner telemetry and tool correlation. |
| Different random item / Deny | PASS in Windows run | Proposal stayed in the pinned list, excluded the last opened URL, Deny created no execution. 2,919 ms. |
| Channel-only request | FAILED in live AI run | Qwen generated a general query and an extra opening instead of channel-only listing. Two test approvals were given. Typed uploads later verified the requested channel but returned no videos. |
| Negation | PASS for zero browser action, PARTIAL completion | “Only search” generated two searches during review, with no browser opening. |
| Battery | PARTIAL in original run | Verified real 100% on AC, but review repeated the read. Final source makes review opt-in and adds a fixture proving duplicate review is blocked. No later live rerun after Cloud budget. |
| RAM | PARTIAL in original run | Real metrics were verified twice; final model review hit the authorized test rate limit. Verified result persisted, Chat turn FAILED / CLOUD_RATE_LIMIT. Final review change covered by regression tests. |
| Holdout | 3/4 semantic and schema checks | Plus Character 3/3 assigned cases. Flash Character 0/1 with fabricated URL rejected. Different cases per model; insufficient for broad model comparison. |
| Owner/device/conversation/TTL | PASS in integration fixture | Matching pinned evidence resolves; wrong owner, conversation, device, fabricated UUID and expired evidence do not. |
| Approval/Trusted Scope/Revoke | PASS in integration fixture | AI retains mandatory Approval even with grants; Deny and revocation stop execution. Direct Tools policy stays explicit. |
| Idempotency | PASS in tested HTTP retries | Duplicate Idempotency-Key returns one turn; duplicate verified continuation blocked by fixture. |
| Restart/reconnect | NOT VERIFIED live | Durable plans and request IDs retained, but full crash/reconnect recovery was not exercised with this candidate. |
| Maven | PASS | clean verify, live suite opt-in separately. Two wake word tests skipped. See final log for counts. |
| Angular | PASS | Production build 12.6 seconds; no Agora source changes. |
| SSE/TTS | PASS fixture, NOT VERIFIED live Desktop | Existing server and playback regression tests pass. |
| Installed Desktop | PARTIAL | Installed JARVIS.exe, isolated WebView2 profile and backend, real gateway health, login UI and Chat route passed via CDP. Assets came from the installed app. Synthetic Owner was prepared directly on the isolated backend. Full candidate UI, consent, Qwen, Approval, compact/full, TTS and restart in the installed window remain unverified. |
| Migration and rollback | PASS isolated database/Server rehearsal | V11 baseline, upgrade to V12, restore V11 backup into a separate database with original probe data and V11 server health UP. Original V12 test database preserved. |

## Cost and performance

Owner approved 16 Cloud calls. Exactly 4 holdout calls and 12 Windows calls were made. No previously unauthorized structured models were retried. Windows used 38,016 input and 663 output tokens. Holdout used 11,736 input and 206 output tokens. Plus Character totals 46,835 input / 784 output; Flash Character 2,917 input / 85 output. Provider usage is actual. Under the published Singapore rates the list-price equivalent is approximately USD 0.0247, before free quota and caching. Actual quota/billing balance was not read. [Qwen pricing and model details](https://www.alibabacloud.com/help/en/model-studio/role-play).

Catalog in the measured run was 10,063 UTF-8 bytes. Holdout context was 265–277 bytes. Inference and context size per request, schema hash, finish, tokens and correlated tool request IDs are in evidence. This session used prompt-only JSON. Native Function Calling and JSON Schema mode remain NOT VERIFIED for the authorized Character models. [Function Calling](https://www.alibabacloud.com/help/en/model-studio/qwen-function-calling), [Structured Output](https://www.alibabacloud.com/help/en/model-studio/qwen-structured-output).

## Release and rollback

Suggested staged ID session-10-2-2-qwen-planner, sequence 1022, minimum/target migration 12. V12 SQL is unchanged. Source-before and source-after checksums accompany the manifest. Main active release remains the observed 10.2.1. A V11 installation must follow the independently tested V11 backup/migration path before using V12.

For rollback on the current V12 deployment, stop only the candidate's Server and Agent and restore the matching 10.2.1 pair and active-release metadata. V12 migration is unchanged. For rollback to V11, restore a verified V11 dump into a separate database, verify Flyway and content, and use the V11 JAR pair against that restored database. Preserve the V12 database for later data reconciliation. Do not run the V11 JAR against V12.

Remaining gaps are model misinterpretation of channel-only search, uploads extraction, full installed Desktop flow, final live review-policy regression and restart recovery. Overall acceptance stays PARTIAL. See [Qwen planner research](../research/qwen-planner-reliability.md).
