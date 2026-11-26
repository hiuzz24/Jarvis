# YouTube channel target and first video — 2026-11-17

Status: PARTIAL. Agent extraction and typed first-item resolution are verified; complete AI interpretation of the original ambiguous sentence and actual playback are not accepted.

## Production evidence
Turn 18704dc5-6a93-4a10-9a1b-6dfeffd24781 on device HIU:
- Owner said: mở youtube ở brave tìm trực tiếp game và bật video đầu tiên.
- Owner clarified that Trực Tiếp Game is a channel name.
- Saved search arguments were query=game, with no channel. This loses the requested entity before the Agent executes.
- The Agent returned unrelated general game results. The browser opened the second URL in that returned list, while the owner requested the first.
- The original model selector was not retained after argument resolution, so there is insufficient evidence to assign the ordinal error to a specific raw proposal field. Java's INDEX=1 resolver selects array position zero in regression tests.
- PLAYBACK_NOT_VERIFIED is a separate limitation: opening a normal Brave URL does not prove media playback.

## Changes
- SemanticPrompt: preserve complete proper names and query phrases; use channel uploads for named creators; ask clarification on genuine ambiguity; clarify INDEX=1 for first, use RANDOM only when requested, provide a channel-first-video schema example.
- SemanticPlans catalog: advertise only relevance order, which the Agent supports.
- SemanticPlans format repair: may append one missing outer JSON object brace only when all inner brackets and quoted strings are complete. Full strict parsing, tool schema checks and Approval still apply. No tool names/arguments/intent are rewritten.
- YouTubeEntities: support modern lockupViewModel videos in the verified channel's selected Videos tab, alongside legacy videoRenderer. Require video content type and matching watch endpoint/content ID, ignore shelves, playlists, wrong tabs and explicit foreign-owner legacy entries.
- SemanticPlansTest: missing outer brace, invalid/truncated plans and exact first/second selection.
- ChatIntegrationTest: retain complete enabled capability/argument coverage and assert supported order metadata.
- ChannelPlannerLiveTest and frozen holdout: opt-in, max four calls per run, fail semantic acceptance when any expected case fails; normal regression skips the live test.
- channel-extraction-test.cjs and a sanitized public page fixture: old/new layouts, order, foreign owner, endpoint mismatch, playlist/shelf/wrong tab and public snapshot.

No hardcoded production mapping for Trực Tiếp Game, no arbitrary URL generation, permission grants, Approval bypass, migration, database reset, wake-word change or return of the daily token cap.

## Verification and limits
Eight authorized Qwen calls total: 20,254 input + 524 output tokens. No Windows action or playback was dispatched.
- First four: two correct generic cases; original sentence lost its entity and chose youtube_find incorrectly; explicit channel sentence preserved the channel but emitted malformed JSON.
- Second four: two correct generic cases; original sentence again reduced to game; explicit channel sentence preserved channel and INDEX=1 but missed the outer closing brace.
- A preparation error prevented the additional channel-example prompt edit from entering the second live run. It was corrected afterward. The final prompt and outer-brace repair have offline regression coverage, not a fresh live Qwen acceptance run. No more than eight calls were made.
- Public YouTube read with a separate headless Edge profile confirmed channel UCc_gMV4N9vJtpy7GcMUHaVw, handle @tructiepgame-official, title Trực Tiếp Game. Old extraction returned no uploads. Updated extraction returned the channel's actual video list.
- Sanitized snapshot verifies first entry c-yjx9kWWuE at observation time; this is a snapshot, not a permanent channel/video mapping.
- No watch page opened or played in these tests. No guarantee that the original shorthand now resolves correctly.
- Maven final build and deployment evidence are stored with the staged release. Earlier interrupted build stopped during Agent shading and must not be marked PASS.

Run the offline extraction regression from repository root:
node tests/e2e/channel-extraction-test.cjs


## Deployment — 2026-11-17
Final Maven clean verify PASS: Server 86 tests, 2 opt-in Cloud tests skipped; Agent 16 tests, 2 opt-in microphone tests skipped; no failures/errors. The first rerun failed because Docker Engine/test PostgreSQL were stopped; starting the existing test container resolved that environment failure. Published offline extraction regression PASS from D:\jarvis.
Applied release sequence 1025 with Flyway V12 unchanged. Both running artifact hashes match active-release.json. Server and Angular health UP; launcher confirmed Agent authenticated heartbeat. Backup: .local/runtime/backup-20261117-083144-172. Deployment log: .local/runtime/launcher-20261117-083134-362.log. Daily token cap remains 0 (disabled). No additional Qwen calls, video playback or Windows tool dispatch were performed during deployment verification. Overall semantic/end-to-end acceptance remains PARTIAL for the reasons above.
