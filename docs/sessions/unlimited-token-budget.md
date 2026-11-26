# Unlimited daily token usage — 2026-11-16

Requested explicitly by the owner: remove the local daily token limit.

Default jarvis.ai.limits.cloud-tokens-per-day is now 0 (unlimited). Environment override JARVIS_AI_LIMITS_CLOUD_TOKENS_PER_DAY accepts 0 or a positive cap up to 1000000. AiUsage skips the daily sum/admission check for 0, while recording usage and reservations as before. The requests-per-minute limit, output length, context bounds, tool permissions and Approval remain intact. No database reset, migration, provider quota/billing change or live Qwen call.

Files: AiUsage.java, AiSettings.java, application.yml, AiUsageTest.java, README.md.

Tests: 4 focused unit cases cover unlimited admission despite arbitrary recorded daily usage, usage insertion, rate limiting, optional positive-cap boundary and invalid negative configuration. Full server regression/build result and deployment evidence are in .local/session-10-2-2-qwen-planner/evidence/runtime-fix/unlimited-verify.log and deployment log.

Applied successfully: release sequence 1024, same Flyway V12. Maven server verify PASS (83 tests, 1 opt-in skipped). Server artifact default daily cap 0 verified inside the installed JAR; artifact checksum matches active-release.json. Server and Desktop gateway health UP, Agent authenticated heartbeat restored. Backup: .local/runtime/backup-20261116-163821-727; deployment: .local/runtime/launcher-20261116-163812-651.log. No live Qwen requests were needed for this change.
