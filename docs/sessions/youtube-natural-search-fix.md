# YouTube natural search hotfix — 2026-11-16

Reported: `mở youtube ở brave tìm kiếm trực tiếp game và phát video ngẫu nhiên`.

The input is valid natural Vietnamese. Active release was session-10-11. The parser rejected `ngẫu nhiên`, and after removing the selection clause it required `kênh` or `video` before a search term. Reproduction tests failed on the original source (clarify=true; unsupported selector).

Changes: YouTubeIntent accepts unqualified text search only with an explicit YouTube prefix and a recognized selection clause. Search words remain query text, never an assumed channel. `ngẫu nhiên` has its own random selector, choosing uniformly among the returned results, while `bất kỳ` keeps the existing stable first-eligible behavior. Selection resolves before the existing Approval request; the proposed URL is persisted by the current task pipeline. Approval, permissions, Cloud consent, idempotency and playback verification remain in effect.

Changed source: YouTubeIntent.java, YouTubeSelection.java. Added YouTubeNaturalSearchTest.java and tests/e2e/youtube-natural-search.cjs.

Validation:
- New test suite: 3/3 PASS, exact reported input plus accented/unaccented variants; selector membership, missing/empty evidence, negation and existing search route.
- Targeted regression: 14 tests PASS; corpora 56/56, 18/18, 76/76, 18/18.
- Maven clean verify PASS with dedicated PostgreSQL on 55440. Server 69 tests, Agent 16 tests with 2 opt-in wake tests skipped. Production database not used by tests.
- Windows Agent E2E exact input PASS for routing/search/navigation: ungranted PERMISSION_REQUIRED with zero approvals; Deny has no execution; Allow returns 5 real public YouTube results; selected https://www.youtube.com/watch?v=7LiViHzsOnE is in those results and opened in normal Brave. Two approvals, 6423 ms total. Duplicate submission retained one Turn ID. Task PARTIALLY_SUCCEEDED / PLAYBACK_NOT_VERIFIED, not a claim that video playback succeeded.
- Angular source unchanged; no Angular build rerun for this server-only patch.

The phrase `trực tiếp game` is a general search query. To explicitly restrict results to the channel, say `tìm kênh Trực Tiếp Game`. Channel identity must still be verified from retrieval.

Release: session-10-12, sequence 1012, migration 11, same Agent binary as session-10-11. Staged only; runtime remains session-10-11 until launcher update. Run .\jarvis.cmd in D:\jarvis and choose 1. Enable YouTube entity permission in Tools for the intended device if currently disabled. Existing backup/health/update workflow applies. Evidence is in .local/session-10-12/evidence.