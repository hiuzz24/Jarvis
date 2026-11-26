
# Session 10.2.7 — Gemini integration research
Date: 2026-11-17. Runtime audited: sequence 1025, Flyway V12.

## API and models
Use the official Gemini Interactions REST API with JDK 21 HttpClient, x-goog-api-key authentication, Api-Revision 2026-05-20, explicit timeouts, bounded response size and no redirects. There is no SDK automatic tool execution. See [Interactions reference](https://aistudio.google.com/api-reference/interactions-api).

| Model | Official model ID / documented function and JSON support | Actual project evidence |
|---|---|---|
| Hydrogen | [gemini-4-hydrogen](https://aistudio.google.com/docs/models/gemini-4-hydrogen) | Listed by API; inference timed out or failed during initial schema tests |
| Flash | [gemini-3.8-flash](https://aistudio.google.com/docs/models/gemini-3.8-flash) | Listed; timeout / high-demand response; not accepted |
| Previous Flash | [gemini-3.6-flash](https://aistudio.google.com/docs/models/gemini-3.6-flash) | Listed; initial schema rejected; final schema not re-tested live |
| Flash-Lite | [gemini-3.5-flash-lite](https://aistudio.google.com/docs/models/gemini-3.5-flash-lite) | Native function call produced valid channel/Brave/INDEX=1 plan |
| Earlier Flash-Lite | [gemini-3.1-flash-lite](https://aistudio.google.com/docs/models/gemini-3.1-flash-lite) | Structured JSON produced valid battery plan with minimal catalog |

Carbon and Argon are excluded from the application allowlist. A model inventory response is not evidence of successful generation or remaining free quota. The five model IDs were returned by one authenticated ListModels request (HTTP 200).

## Planning contract
Gemini receives the actual enabled registry catalog and sanitized provider-scoped context. Native mode declares one submit_plan function whose arguments are the entire ordered semantic decision. This is a proposal function, never an execution function. JSON mode uses the same outer contract in response_format.

The first grammar combined a per-tool anyOf with bounded nested arrays; live requests failed with schema errors/timeouts. Google documents [schema complexity limits and simplification](https://aistudio.google.com/docs/function-calling#best-practices). The final grammar uses a tool-code enum and a union of public argument names/simple types derived from the registry, without per-tool branching or array bounds. Exact constraints, maximum five steps, identities, reference ownership and permission checks remain authoritative in SemanticPlans / ToolCatalog. No user-language parser or entity mapping was added.

Native function arguments and structured text both feed the same Java validator. Unknown functions, mixed outputs, truncated responses, duplicate JSON keys, wrong model IDs and sensitive output fail closed. Schema/proposal failures never cause model hopping.

The requested Chat model and configured Planner model are independent. A valid CHAT classification can be answered by the separately selected conversation model; that second result must still be CHAT with zero executable steps. Its model and usage are tracked. Verified tool reviews do not regenerate completed operations through the Chat responder.

## Transport and usage
Requests disable server-side interaction storage (store=false), omit previous_interaction_id and do not request thought summaries. Thinking level and output budget are configurable. This does not exempt Free Tier data from Google's terms. Usage aggregates reported total_tokens minus input as output, including reported thinking/tool token totals; raw thinking content is not persisted. Per-attempt thought counts remain separate diagnostics.

Header waits and body reads share a deadline. Cancellation cancels the pending HTTP future. Request bodies/keys are never logged. Error diagnostics in the opt-in live evaluation are sanitized and bounded.

## Secrets and consent
The launcher supports a Windows DPAPI credential written by scripts/set-gemini-key.ps1, then User environment fallback; a process-level override takes precedence. The Agent launcher removes Gemini and Google credentials before starting the Agent. Credential files are under ignored .local/secrets. No key is included in frontend DTOs or this report.

Each Gemini turn needs explicit Gemini consent. When Gemini is the default, API requests must also explicitly name provider=gemini; an omitted provider is rejected rather than sent to Qwen or treated as Google consent. Its approved model scope is snapshotted in ai_requests.cloud_scope. Qwen consent/history is not treated as Google consent: recent requests and verified video lists are isolated by provider. Disabling a model or Gemini during a request still stops new calls; settings changes cannot expand that turn's saved scope.

Google describes Free Tier data handling in its [additional terms](https://aistudio.google.com/docs/terms). The UI discloses potential use to improve products.

## Billing boundary
No billing API, tier upgrade, payment action or automatic Gemini-to-Qwen switch exists. Gemini is disabled by default and requires Owner confirmation that the configured project has no linked billing account. An API key alone does not let this client verify Cloud Billing linkage, and the inference request has no implemented provider-enforced free-only switch. Consequently unconditional prevention of charges after an external project billing change is NOT VERIFIED. Use a dedicated unbilled project; disable Gemini before linking billing. See [Google billing](https://aistudio.google.com/docs/billing).

## Live comparison limits
Owner authorized 12 requests, then 4 additional requests. Exactly 16 were claimed in a persistent ledger: one inventory and 15 generation attempts. Final simpler schema produced two verified proposals: battery on 3.1 Flash-Lite and the reported misspelled YouTube channel request on 3.5 Flash-Lite. Reported successful usage totals: 4,321 input + 454 output (including thinking), 4,775 known tokens. Failed/time-out calls did not return usable usage, so total provider consumption/billing is unknown, not zero.

The Qwen baseline is historical Session 10.2.2 / channel-fix evidence; no new Qwen request was authorized or made. This is not a matched statistical benchmark. New named-channel/search-only/negation/follow-up holdouts were frozen in GeminiLiveTest, but provider/schema failures prevented acceptance of the complete holdout. Do not infer that a higher model version is better.
