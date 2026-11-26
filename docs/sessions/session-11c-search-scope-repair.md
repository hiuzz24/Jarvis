# Session 11C — YouTube search proposal validation

## Incident

Active NEXA was release 1032 on Flyway V14. The launcher log `.local/runtime/launcher-20261118-133527-034.log` records one Gemini 3.5 Flash-Lite turn with `SEMANTIC_PROPOSAL_INVALID` and diagnostic `SEARCH_SCOPE`. The redacted proposal shows `youtube_entities(query)` followed by `browser_open_in(browser)`. Argument values are redacted. The validator required a single browser step for the search results goal and rejected the two-step shape before dispatch.

## Change

`SemanticPlans.java` normalizes a YouTube search results goal with an exact matching preliminary lookup into one browser action. Java constructs the YouTube results URL and applies the existing argument, browser identity and goal validation. The preliminary step is discarded. The parser rejects conflicting queries, browser destinations, video references, playback and tool continuation. The change is based on the model's structured goal. It works with arbitrary query text.

`SemanticPlansTest.java` verifies the incident shape, an explicit step dependency, a second arbitrary query with URL-sensitive characters, and invalid combinations. The release also contains the staged changes from [Session 11C permission persistence and browser profiles](session-11c-permission-profiles.md), so it can be applied directly from 1032.

## Verification

- Maven clean verify with separate PostgreSQL on Windows passed. 128 passed and 6 optional cases skipped. All 13 SemanticPlans tests passed.
- Angular production build and Windows Tauri release build passed.
- The source patch applied in dry-run against the active source. Format 2 integrity verification covered 133 files.
- Launcher sandbox verification rejected a modified asset and required Owner confirmation. It installed the approved bundle successfully with simulated database and process lifecycle.
- Launcher discovery selected 1034 on Flyway V14. The production active manifest remains 1032.
- Brave received the requested public YouTube results URL directly. That launch is separate from NEXA verification. Live Gemini and the complete NEXA search were not rerun.

## Installation

Run the launcher from the project root, select candidate `nexa-session-11c-search-repair` and approve with `UPDATE 1034`. The launcher backs up the current release and database. Review its update log before retrying the search in NEXA.
