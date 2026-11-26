# NEXA search intent and query preservation

## Root cause

Production was 1034 on Flyway V14. The launcher log `launcher-20261118-140751-427.log` identifies Gemini 3.5 Flash-Lite for turn `b9abc1eb-695b-4934-8f04-f88fe8f2ff7c`. A read-only PostgreSQL check found the accepted `semantic_runs.safety_goal.searchTarget` was `game team đụt`. The persisted `browser_open_in` URL encoded that same short query. Its successful Windows Agent receipt included `launchPid` and echoed the exact dispatched URL. The raw cloud response was unavailable. In 1034, `AiTurns` bound `plans.goal(reply.text())` and `SemanticPlans` passed that target directly to `BrowserDestination.search`. This locates the omission at planner interpretation, upstream of URL generation and native browser launch.

## Changes

`SemanticPrompt` gives Gemini and Qwen the same distinctions between site, browser, action, literal query, named channel and live content. `SearchQuerySource` preserves explicit quoted terms in a recognized search clause and restores the ambiguous leading phrase for a bare search when the planner selected the matching remaining suffix. It only runs for validated search-results proposals and preserves browser and output scope. `AiTurns` binds the same search goal that supplied the URL. `AgentTasks` and `IntelligenceAnswer` display the decoded query from the verified receipt. No policy, permission or Windows Agent changes were needed.

## Fixture outcomes

| Scenario | URL query or tool arguments |
| --- | --- |
| YouTube in Brave with the incident phrase | `trực tiếp game team đụt` |
| Quoted search on YouTube | `trực tiếp game team đụt` |
| Named channel search | `channel=Trực Tiếp Game`, `query=game team đụt` |
| Java Spring Boot in YouTube via Brave | `Java Spring Boot` |
| Minecraft livestream search | `livestream Minecraft` in ordinary YouTube results |
| Direct search for the keyword Java on Google | `Java` |

All six scenarios used synthetic model responses. The fixtures for searches without a named browser provide an established browser. The live fixture keeps the content-type term in the query. A dedicated live filter is outside the supported search destination contract. Further cases cover accented text, exact internal whitespace, special URL characters, conflicting browser identity and mismatched preliminary lookups. Native receipt fixture wording only reports submission.

Windows Maven `clean verify` passed with 132 tests passed and 6 skipped. Angular production build passed. The launcher sandbox validated discovery, SHA-256 tamper rejection, Owner confirmation and simulated installation. The format 2 candidate has 106 verified files and uses the existing Agent binary. No real cloud call or post-fix native launch was made.

## Release

`nexa-session-11c-query-preservation` is candidate 1035 on Flyway V14. Source changes already reside in this checkout, so the local runtime bundle carries an empty source patch. Production stays on 1034 until Owner approval. Run the launcher, select candidate 1035 and confirm `UPDATE 1035`.
