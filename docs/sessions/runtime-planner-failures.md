# Runtime planner failures — 2026-11-16

## Evidence from production (read-only)
Active release: session-10-2-2-qwen-planner, sequence 1022, Flyway V12.
Device: HIU. No credentials or database rows were modified during diagnosis.

- e7bb2ddf-27c4-4ce1-9566-86fdc4dcd986: battery request failed SEMANTIC_PROPOSAL_INVALID at 09:10:44 UTC. Provider reported 2,958 input + 25 output tokens. Historical validator diagnostic/proposal was not retained by the launcher. Exact invalid field is unknown; do not infer it from token count.
- 311784d1-60fa-4501-8689-ff1966e8043e: valid youtube_entities(query=game) -> browser_open_in(Brave, RANDOM, playback requested). Search failed PERMISSION_REQUIRED; browser step was skipped. youtube_entities was subsequently enabled at 09:12:21 UTC. This repair does not change permissions.
- 679e226d-0b93-471d-9a84-cb45f4fbbaff: CLOUD_TOKEN_BUDGET at 09:12:40 UTC before a provider call. Daily recorded usage was 9,342 tokens; no unresolved usage reservations. Limit defaults to 20,000/day. The planner reserves UTF-8 input bytes plus maximum output tokens conservatively. Last comparable request reserved 13,613, so 9,342 + 13,613 exceeds 20,000. This is an internal admission limit, not proof Alibaba free quota is exhausted.

## Changes
- SemanticPlans: keep all enabled tools and argument constraints; use tool names as concise purposes, result field names as arrays, omit policy-owned permission metadata and redundant argument-object defaults. Actual validator still rejects undeclared arguments.
- SemanticPrompt: explicitly state that undeclared argument properties are invalid.
- AiTurns: explain that remaining daily budget cannot fit the next reservation, instead of implying the provider quota is exhausted.
- start-dev.ps1: retain redacted planner schema/usage/validator diagnostic lines in launcher logs. No raw prompt or proposal argument values are retained.
- ChatIntegrationTest: verify every enabled tool remains represented, argument fields remain present, unknown battery arguments are rejected, and the reported production admission case fits without raising the daily cap.

Final catalog: 6,778 bytes, down from 10,063. Conservative replay upper bound including an extra prompt allowance: 10,428; 9,342 + 10,428 = 19,770 <= 20,000. This is not a tokenizer and can still reject future requests before actual usage reaches the cap. No budget reset, quota change, model change, parser bypass, automatic permissions or retry loop.

## Verification
Four authorized provider calls, no Windows dispatch:
- Baseline: both reported sentences returned valid proposals. Battery selected get_battery_information; YouTube selected query=game then random playback in Brave. Thus the historical battery failure is NOT reproduced and is NOT marked fixed.
- Intermediate compact catalog (7,503 bytes): both cases passed machine validation and explicit semantic assertions.
- Final redundant-schema-default removal (6,778 bytes): offline integration/regression only; no additional live calls beyond the four authorized.
- Live usage: baseline 5,984 input + 82 output; intermediate candidate 4,972 input + 82 output; total 11,120 tokens. Separate isolated test schema/provider calls; production ai_usage is unchanged. Actual Alibaba billing/quota was not inspected.
- Final Maven clean verify and deployment results are recorded in runtime-fix evidence alongside this report.
- Launcher PowerShell AST parse passed.
- No claim of final end-to-end Windows battery reading, video playback or native UI acceptance.

Files: jarvis-server/src/main/java/dev/jarvis/server/chat/{SemanticPlans,SemanticPrompt,AiTurns}.java; jarvis-server/src/test/java/dev/jarvis/server/chat/ChatIntegrationTest.java; scripts/start-dev.ps1; this report.

## Final deployment and limitations
Maven clean verify PASS: Server 79 tests (1 opt-in live test skipped); Agent 16 tests (2 microphone opt-in tests skipped); no failures/errors. No Angular source changes in this repair.
Applied via existing start-dev.ps1 update flow: release sequence 1023, Flyway remains V12. Backup D:\jarvis\.local\runtime\backup-20261116-162946-597. Server SHA-256 61B9C7FBD3318FBBE40BE5E0EB4C8E5654A890A2210630DDAE5292925A3F4A16; Agent hash unchanged. Hashes match active-release.json. Health UP on 8081 (Server), 8080 (Desktop gateway), 4200 (Angular); authenticated Agent heartbeat confirmed by launcher. Deployment log: .local/runtime/launcher-20261116-162940-080.log.
The YouTube live assertions establish a valid two-step plan with Brave/random selection, not full language fidelity: both proposals used query=game and did not preserve the phrase 'trực tiếp game'. Channel identity/live-content intent is not verified. Playback was not dispatched. Historical battery validator failure remains unreproduced. These must not be presented as fully fixed end-to-end cases.
No additional Qwen calls were made after the authorized four. Daily production cap and usage records were not changed. The conservative budget guard can still block another request when its full reservation does not fit the remaining allowance.
