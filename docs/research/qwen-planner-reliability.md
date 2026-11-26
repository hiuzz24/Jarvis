# Qwen planner reliability — Session 10.2.2

## Evidence and diagnosis

Session 10.2.1 logged the follow-up as PROPOSAL_SHAPE with no Approval or dispatch. It did not retain the raw runtime proposal, so the exact rejected field in that run is unknown. The model response reached Java with finish stop and reported usage. It was not a proven network, truncation or adapter error.

Source audit found independent contract and context problems:

- The prior prompt described a recent result but did not show the recent ordinal contract. The browser was required even for a follow-up that did not name one.
- Planner and dispatch selected independently from different SQL queries. Planner limited recent observations to four mixed tools. Dispatch could pick a newer non-success row or a result that the model was never shown.
- Agent channel-only resolution returned FOUND with no videos. Looking up a channel and listing uploads needed distinct semantics.
- Unconditional post-execution model review produced repeated reads, including duplicate battery and RAM requests in a 10.2.2 Windows run. Every such execution still required explicit test approval.

## Protocol and provenance

Contract v2 advertises recentVideoList with one-based ordinals and public titles. The model never receives executable watch URLs in this list. It chooses an ordinal, typed random/other selector, or clarification. The server pins the verified step UUID presented to that model round. Before a tool request is created the server reloads the exact step by UUID with conversation, owner, device, consent, success, tool and expiry checks. Java supplies browser identity via the installed catalog, uses the last verified browser opening in that list where available, and otherwise uses Edge as default when the model omits the browser. A user-selected browser stays explicit.

Previous refers to the preceding search step in the same plan. Recent refers to the pinned prior list. The scope applies even when a deferred plan resumes after discovery. Expired evidence fails without fallback. Different-video selection excludes a verified prior opening in the pinned list. An ordinal follows the stored array order. No response field can designate an internal UUID.

YouTube uploads mode takes a channel and no query. The Agent verifies channel identity, reads the selected public Videos tab, restricts extraction to that tab's grid and discards a mismatched explicit owner. Java continues vetting the output and public HTTPS destination. Index resolution never invents or edits a URL.

Registry publication uses enabled tools and actual ToolCatalog schema plus result fields, risk and permission metadata. Device availability, preconditions, grant and approval remain server-side checks. Production telemetry logs model, finish, usage, schema version/hash, byte sizes, correlation, conversation/evidence UUID and tool request ID. Synthetic holdout records contain their synthetic proposals. Runtime raw messages and raw proposals are not retained in logs. Some validator failures still report only PROPOSAL_SHAPE. Typed reference, version and argument errors expose fixed diagnostic paths. Duplicate keys and extra fields remain invalid.

Review is opt-in via continueAfterTools and bounded by the existing round and tool limits. A repeated successful tool with the same arguments is blocked before Approval when it is proposed in a continuation. Existing safe repair strips a single complete code fence, then revalidates. No automatic semantic retry or 403 fallback.

## Provider modes

Both Character models answered live using prompt-only JSON. Plus Character handled the three assigned holdout cases; Flash Character supplied a fabricated watch URL and wrong capability in its one case. Java rejected it. This small sample cannot establish a reliable model-wide accuracy difference.

JSON Object guarantees JSON syntax for supported models and JSON Schema can constrain the envelope. Native Function Calling supplies tool definitions in the request and returns typed tool calls. Neither native mode was used in the Character tests. Provider acceptance and authorization are distinct. Existing 403 results for the previously tested structured models were not retried. [Function Calling](https://www.alibabacloud.com/help/en/model-studio/qwen-function-calling), [Structured Output](https://www.alibabacloud.com/help/en/model-studio/qwen-structured-output), [Qwen Character](https://www.alibabacloud.com/help/en/model-studio/role-play).
