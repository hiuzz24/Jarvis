# NEXA 1135 — evidence for Claude Duet

Use branch `duet/windows-integration-20261225`. Commit `0efaa4c` is the source baseline with the combined Windows ScrollPattern and live-focus changes. The tested portable candidate adds [the isolated owner-origin patch](isolated-owner-origin.patch), which pins both ends of the one-use desktop login to loopback port 18335 and includes the auth regression test. It is included here as a separate build patch. It does not change the default production origin in the checked-out source. G4 was off.

| Case | Recorded result |
|---|---|
| Calculator `f92e296e-0926-4b22-b350-c4447ec5a1d4` | The native Taskbar fallback dispatched a click. SearchHost was later observed as `START_OR_SEARCH` with a focused editor. Typing was dispatched with an unverified effect, followed by another SearchHost observation. The vision step ended in `INVALID_IMAGE`. There was no Calculator window or result 56. The Server logged two Hikari connection timeouts in that interval. The exact exception caught by the vision loop was not recorded. |
| Edge `5f2a72c0-c60d-4797-9c9c-4d2e41497754` | The native Taskbar fallback dispatched a click. The following observations returned `WINDOW_NOT_FOUND`, `MULTIPLE_WINDOWS_MATCH` and `WINDOW_NOT_FOUND`. The run stopped with `NATIVE_NO_PROGRESS` before Edge opened. The filtered receipts omit app-query text, so they do not establish that the observation was an identical replay. |
| Stop `e75d5531-7c6a-4611-bfbb-c8dcddea7ffe` | The two `type` proposals were rejected before Agent dispatch. The validation paths are `$.binding_id:stale_or_missing` and `$.ref:focus_required_click_then_observe`. No typing overlap or Stop ACK was exercised. The final run code was `NATIVE_PROVIDER_FAILED`; two more Hikari timeouts were logged near the terminal event. |

- [Filtered receipts](orb-receipts.ndjson) preserve run IDs, tool and receipt codes, validation paths, surface roles, edit focus counts and any numeric ScrollPattern fields.
- [Server excerpt](server-filtered.log) uses UTC and includes native loop telemetry, all three run summaries and the Hikari timeouts. [Agent excerpt](agent-filtered.log) retains original line numbers. The relevant Agent lines have neither timestamps nor run IDs, so correlate them by order and receipt.
- The excerpts omit prompt text, input payloads, window titles, image data, credentials and machine paths. Model token counts in Server telemetry are numeric usage statistics.
- Campaign ledger advanced from 268 to 295 against a hard cap of 308 during live acceptance. The handoff added no DeepSeek requests. Production 1134/DB56 remained unchanged. Fix and regress offline until the Owner authorizes another live run.
