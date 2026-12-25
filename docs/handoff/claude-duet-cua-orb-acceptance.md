# Claude Duet: finish NEXA candidate acceptance through the real Orb

Work from branch `nexa/latest-20261223` in `D:/jarvis`. Read [AGENTS.md](../../AGENTS.md) and the [NEXA development framework](../architecture/nexa-development-framework.md). NEXA uses a Tauri/Angular Orb, a Java coordinator and a Windows Agent. The coordinator plans one observed action at a time. This candidate exercises the Cua SDK behind the desktop backend interface.

## Scope and limits

- Use the isolated candidate and its loopback model stub. DeepSeek and all other cloud models are off. Verify the existing campaign ledger at **255/268** before and after, including an unchanged hash. Do not reset, extend or replace the ledger.
- Keep changes, build output and evidence in `D:/jarvis`. Preserve the installed 1134/DB56, the production backend and protection settings. Migration V57 belongs to the candidate until explicitly released.
- Keep genuine target binding, approval, focus checks, permits, Step verification and Stop/takeover. Keep fixes generic. The test runner may submit goals to the actual Orb and invoke its Stop button. NEXA must perform every action on the target apps. Use real Calculator and Edge windows. Do not use a fixture in place of either target or substitute a direct SDK/API dispatch for Orb E2E.
- Prepare and test offline first. Ask the Owner for a fresh quiet window before sending live mouse or keyboard input. Record what happens and clean only candidate-owned processes and DB afterward.

## What is already known

- The one-click Search diagnostic returned `screenshot_context_missing / window_never_read` even though the ABI status was 0. Cua lacked a screenshot of that Taskbar HWND in the same SDK session. The next live attempt asked for that frame but Cua said the HWND did not exist in its window registry. The latest patch lists windows by the bound PID before requesting the frame, verifies the exact HWND and uses screenshot pixels. This last change passed offline and needs its first live retest.
- Shell resolution now uses Windows classes `Shell_TrayWnd` and `Shell_SecondaryTrayWnd` or the active, trusted `SearchHost.exe`. Program Manager is outside that selection.
- Edge previously reached Alt+D, the focus read, URL submission and scroll, but the independent oracle lost its target after a WebSocket close with code 1008. One concrete mismatch was a possible 80-character title against a 60-character wire limit. The latest patch truncates correctly and rejects malformed local list receipts before sending. The exact cause of that historical close is still unconfirmed.
- The WebSocket reconnect integration test passed. Only the same authenticated Agent process reporting quiescence can clear the fence. The old result remains UNCERTAIN and is never replayed. Stop now waits for cancel completion, input drain and released buttons before public ACK. A previously observed 1.87 ms post-ACK event has not been ruled out by a live Orb test.
- 28 targeted offline/integration tests passed. Live Calculator failed. Live Edge outcome was unverified. Mid-action Stop was not exercised.

If you have the same workspace, the local report is `.local/nexa-cua-candidate-20261223/evidence/cua-reconnect-shell-stop-255.json`. The local candidate launcher is `.local/nexa-cua-candidate-20261223/scripts/run-all-candidate-e2e.ps1`. These files are intentionally not in Git. If absent, reconstruct only the isolated test setup from tracked code and this handoff, or ask for the local evidence. Do not ask for credentials.

## Work in this order

1. **Search and Calculator.** Check whether the pinned Cua SDK enumerates the exact Taskbar HWND for the verified Explorer PID. Log the sanitized original SDK error and class/PID/HWND if it does not. If it enumerates the HWND, capture in that same session, confirm the image geometry and dispatch exactly one click against the verified Search control. Confirm the actual SearchHost window and its focused editable ref before typing. Confirm Calculator opened with a separate observation. Do not replay a click after an uncertain receipt. If the SDK excludes the Taskbar by design, report that explicitly before proposing a protected native shell path that preserves the same policy and permit invariants.
2. **Edge/Wikipedia.** Use an isolated Edge profile and verified window identity. Send Alt+D and observe the actual focused address bar before typing. Confirm the public Wikipedia URL and a real change in scroll position using read-only evidence on the same window. If WS 1008 repeats, log which tool receipt was refused, validate it against ToolCatalog, and preserve the fence until real quiescence proof arrives.
3. **Stop via Orb.** Start an observable action on a real app and activate the actual Orb Stop button during input. Capture genuine overlap, `acked=true`, zero task input events after ACK, released keys/buttons and a drained worker. Use the observed content/position as corroboration. No overlap means NOT_EXERCISED, and missing ACK or output evidence cannot be counted as PASS.
4. **Report.** Use PASS/FAIL/UNVERIFIED/NOT_EXERCISED per gate. Include local evidence paths, raw failure codes, offline test counts, cleanup and before/after ledger. A tool dispatch or a COMPLETED projection alone does not prove the user goal.

Do not merge to main, install production, or use the remaining DeepSeek requests for this task.

## Update 2026-12-24 from Claude Duet (source only, not yet run on the Orb)

Branch `duet/cua-receipts-stop-20261224` on top of `32700e2`. No DeepSeek, no desktop input, nothing installed. All three gates remain **NOT_RUN** until the Owner runs them through the real Orb.

Offline results on Linux (Windows-only tests cannot run there):

| Module | Before (32700e2) | After |
|---|---|---|
| jarvis-shared | 7/7 | 7/7 |
| jarvis-agent | 479 run, 21 Windows-only errors/failures, 60 skipped | 493 run, the same 21 Windows-only errors/failures, 60 skipped, 0 new failures |
| jarvis-server (local PostgreSQL 16) | 558 run, 0 failed, 112 skipped | 561 run, 0 failed, 112 skipped |

The 21 Windows-only cases need `user32`/`Kernel32` or Windows paths: McpStdioClientTest, McpWebToolsTest, BrowserWindowActivatorTest, WindowToolsTest (close), TabularTextTest, Win32TcpOwnershipTest, KnownHwndLookupTest. Run the full suite on Windows before packaging.

### Evidence lines to collect in the Agent and Server logs

1. **Search and Calculator** — Agent: `NEXA Cua click frame ok ... bounds=... frame=WxH mapped=x,y` before the Search click, or `NEXA Cua click frame reason=<code> detail=...`. Codes: `SDK_LIST_WINDOWS_REFUSED` (SDK refused the PID listing; raw SDK messages included), `SDK_WINDOW_NOT_ENUMERATED` (Taskbar HWND absent from both the PID-filtered and the unfiltered listing; `unfilteredContainsHwnd=false` means the SDK excludes it, which is the case to report before proposing a protected native shell path), `SDK_FRAME_REFUSED` (raw `get_window_state` error, e.g. `screenshot_context_missing`), `SDK_FRAME_MISSING`, `TARGET_OR_HIT_CHANGED`, `POINT_OUTSIDE_FRAME`. The same code and payload are in the `STALE_TARGET` receipt's `errorDetail`; no input is sent in any of these. After the click, `uia_snapshot("DESKTOP_SHELL")` should now show `app=SearchHost` and `surfaceRole=START_OR_SEARCH` with a focused `edit` ref before typing.
2. **Edge/Wikipedia** — if the socket closes with 1008, the Server logs `Agent WS receipt refused socket=... frame=... requestId=... tool=... code=... shape=...` and the Agent logs `NEXA Agent WS onClose closeCode=1008 reason=RECEIPT_REJECTED <code> <tool>`. A receipt the Agent already caught shows as `NEXA receipt rejected locally tool=... replacement=...` and does not close the socket. URL and scroll proof still need the independent oracle on the same window (title/address before and after Alt+D, scroll offset before and after); `SENT_UNVERIFIED` is not proof.
3. **Stop via the Orb button** — `NEXA STOP_DRAIN quietMs=... waitedMs=... injectedCount=...`, `NEXA STOP_ACK acked=... quiescent=... injectedCountAtAck=...`, `NEXA STOP_MONITOR ... injectedEventsAfterAck=N countBase=ACK_INSTANT heldAfterMonitor=[] hookActive=true verdict=...` and `NEXA STOP_WORKER request=... drained=true ...`. Count PASS only with `verdict=PASS` and a `STOP_WORKER drained=true` line for the same request. `NOT_EXERCISED` means the Stop did not overlap running input.

## Update 2026-12-25 from Claude Duet (source only, not yet run on the Orb)

Ten commits on top of `2705c9d` (nine changes and this document), same branch. The Owner's ScrollPattern working-tree changes on Windows are not on GitHub and are not included. Summary and statuses are in `docs/architecture/nexa-development-framework.md` (section dated 2026-12-25).

### New evidence lines

1. **SearchHost vision** — Agent `NEXA vision refused layer=capture reason=<CAPTURE_PROTECTED|DISPLAY_AFFINITY_UNKNOWN|FULL_DESKTOP_SCOPE_NOT_GRANTED|DESKTOP_CONTAINS_PRIVATE_SURFACE> ...`. The loop step reads `VISION_CAPTURE_REFUSED` with `nextObservation=uia_snapshot`; the run continues.
2. **Stop via the Orb** — Server `NEXA STOP_CANCEL request=... status=... dispatched=... cancelFrame=...` then `NEXA STOP_CANCEL_SENT request=... sent=true|false`; Agent `NEXA STOP_CANCEL_RECEIVED request=... job=RUNNING|FINISHED|UNKNOWN route=... msBeforeCancel=...`, `NEXA STOP_ACK request=...`, `NEXA STOP_MONITOR request=... verdict=...`, `NEXA STOP_WORKER request=...`. `cancelFrame=NOT_SENT_SUCCEEDED` with `job=FINISHED` means the Stop came after the step ended; the Agent still fences the task and counts injected events.
3. **Search→Calculator Taskbar** — `fallback=NATIVE_SHELL_CLICK` with the Taskbar HWND and `NATIVE_SHELL_CLICK_NEEDS_OBSERVATION` in the receipt; the next `uia_snapshot(DESKTOP_SHELL)` must show SearchHost before typing.
4. **Edge after Alt+D** — `NEXA focus evidence verified=false reason=... uiaFocus=MATCHED|CONTAINED|OTHER_PROCESS|UNAVAILABLE|NONE`.
5. **G4 (only with the flag on)** — `NEXA multistep accepted|refused|check|continue|diverged ...` and one `NEXA native run summary ...` per run.

### Logs that would help

`.local/runtime/server-20261225-103723-043.log` and the Agent log of the same time (run `070c3a47`, SearchHost `ACCESS_DENIED`), and the Agent log around the failed Orb Stop. Only lines starting with `NEXA` and the receipt lines are needed; do not send keys or tokens.

## Nghiệm thu trên Windows sau 2705c9d

Ref có `p` chứa `scroll` có thể trả đối tượng `scroll` gồm `horizontalPercent`, `verticalPercent` hoặc cả hai. Chỉ chấp nhận số hữu hạn từ 0 đến 100. `NoScroll` của Windows và trục không được provider công bố đều được bỏ qua. ToolCatalog kiểm cùng hợp đồng ở Agent và Server. Hai script UIA cho Windows thu số đo trước khi ref được đóng gói theo binding hiện hành.

Đối chiếu `32700e2` và candidate trên PostgreSQL kiểm thử riêng. Lượt đầu phát hiện test Double Escape đọc kết quả trước callback bất đồng bộ. Một lượt chạy cũng bắt được thời điểm nguồn capture đã đóng nhưng cache chưa xóa. Candidate chờ callback trong test, xóa cache trước khi nguồn đóng và kiểm đúng migration V57 trong DB thử. Hai PowerShell script đã qua parser Windows và thực thi đến kiểm tra từ chối HWND không hợp lệ.

E2E dùng Windows Calculator và Edge/Wikipedia với profile cô lập. Stub chỉ quyết định từ các quan sát mới. Driver gửi mục tiêu và kích hoạt nút Dừng của Orb. Kiểm Calculator bằng cửa sổ và tiến trình thật, kiểm Edge bằng đúng PID/HWND/thời điểm khởi chạy, URL thực tế và phần trăm cuộn từ UIA độc lập. Stop cần gõ dở quan sát được trên Edge, ACK và monitor hợp lệ cùng worker đã drain. Thiếu overlap ghi `NOT_EXERCISED`.

Bằng chứng Windows đặt tại [thư mục nghiệm thu](../../.local/nexa-duet-acceptance-2705c9d/). Lượt có chuột/phím thật chỉ bắt đầu sau khi Owner xác nhận khoảng máy yên mới.

### Kết quả Windows và lượt Orb đầu

- Maven trên Windows đạt `999/1062`, bỏ qua 63, không lỗi. Baseline đạt `979/1044`, hai lỗi, bỏ qua 63. So theo XML, `drift=[]`. Cơ sở dữ liệu của hai lượt đã DROP.
- Search → Calculator **FAIL** với `SDK_WINDOW_NOT_ENUMERATED` và `unfilteredContainsHwnd=false`. Không có input click. Khi tiếp tục, thử đường native được bảo vệ cho vai trò Taskbar của DESKTOP_SHELL, chỉ trước dispatch và khi binding được xác minh.
- Edge/Wikipedia **UNVERIFIED** ở lượt đầu. Sau Alt+D, ref edit chưa được xác nhận focus nên chưa nhập URL. Harness cho đọc lại từ observation mới khi focus đến muộn.
- Stop qua Orb **UNVERIFIED** dù đã chứng minh đang gõ và projection chuyển `STOPPED`. SDK dừng giữa chuỗi khi foreground chuyển sang Orb. Chưa có `STOP_ACK`, `STOP_MONITOR` hay `STOP_WORKER` theo cùng request. Cần nối bằng chứng gửi/nhận Cancel với terminal receipt để xác định điểm mất ACK. Chưa chọn Cua cho production.
- [Báo cáo, log gốc và oracle](../../.local/nexa-duet-acceptance-2705c9d/REPORT.md). Ledger `255/268` không đổi, 0 cloud call.


Lượt riêng Edge với stub đã đọc lại UIA hai lần sau Alt+D mà vẫn chưa xác minh được focus. Lượt dừng `UNKNOWN / NATIVE_NO_PROGRESS` trước khi gõ URL, không có 1008. [Oracle lượt hai](../../.local/nexa-duet-acceptance-2705c9d/orb-edge-20261225-033136460/orb-candidate-e2e-20261225-033155108.json).

## Handoff cho Claude Duet — lỗi cần xử lý sau lượt DeepSeek thật

Làm việc tại `D:/jarvis` trên nhánh `duet/cua-receipts-stop-20261224`, mốc `2705c9d` với baseline `32700e2`. Kiểm tra `git status` trước khi sửa. Các thay đổi Windows và ScrollPattern đã có trong working tree; giữ chúng khi tiếp tục. NEXA là trợ lý Windows điều phối từ Orb qua Server đến Agent; backend native là mặc định, Cua SDK là candidate. Giữ vòng quan sát → quyết định → một thao tác GUI → xác minh → quan sát lại khi cần.

### P0 — SearchHost trên bản cài 1134/DB56 dùng DeepSeek thật

Owner tự gửi yêu cầu qua Orb vào 03:37:50 UTC ngày 25/12/2026. Run `070c3a47-23aa-4644-9be4-11bce59dd3e5` đã nhận 6 phản hồi từ `deepseek-flash` thật. Ledger từ `255/268` lên `261/268`. Không có thao tác app do driver phát trong lượt này.

1. `uia_snapshot(DESKTOP_SHELL)` trả `TASKBAR`. Cú bấm Search được xác minh bằng `DESKTOP_NAVIGATION_OBSERVED`.
2. Snapshot tiếp theo có `app=SearchHost`, `surfaceRole=START_OR_SEARCH`. Agent gõ truy vấn tìm Edge, rồi đọc lại SearchHost.
3. `window_vision_read(DESKTOP_SHELL)` đã dispatch và Agent nhận, sau đó trả `ACCESS_DENIED`. Envelope là `EXECUTION_FAILED`, run kết thúc `FAILED / NATIVE_BATCH_STOPPED`. Chưa có bước mở Edge, nhập URL Wikipedia hoặc cuộn History.

Đối chiếu log Server cục bộ `.local/runtime/server-20261225-103723-043.log` và receipt của run. Truy dấu mã `ACCESS_DENIED` qua resolve scope → HWND/PID/process-start → kiểm quyền/surface → capture → upload. Xác định chính xác SearchHost có bị phân giải thành full-desktop hay mã này đến từ nhánh khác. Tách rõ mã từ chối theo lớp và thêm bằng chứng đã che phù hợp. Ưu tiên ảnh crop đúng cửa sổ SearchHost được phép và xác minh trước/sau capture. Nếu capture không được phép nhưng UIA vẫn đủ, cho vòng lặp quan sát lại kết quả Search để tiếp tục theo quyền hiện có. Nếu cả hai thiếu, trả lý do cụ thể trước khi phát thêm input. Kiểm hồi quy cục bộ trước khi dùng thêm DeepSeek.

### P0 — Stop qua Orb khi Agent đang gõ trên candidate Cua

Đã thấy gõ thật trên Edge. Oracle thấy 48 ký tự khi ghi nhận overlap, sau Stop đọc hai lần đều thấy 360 ký tự. Orb chuyển `STOPPED`. Cua trả `foreign window holds the foreground: NEXA (jarvis.exe)` và cho biết mới đọc 368/1013 đơn vị văn bản. Không có phím hoặc nút chuột kẹt. Chưa có `STOP_ACK`, `STOP_MONITOR` hoặc `STOP_WORKER` tương ứng. Chưa xác định Server bỏ qua Cancel, gửi không thành công, Agent chưa nhận hay input đã trả receipt trước khi Cancel tới.

Gắn cùng request ID qua Orb → Server tạo/gửi Cancel → Agent nhận → Cua ngừng phát input → drain → ACK → worker trả receipt. Log việc gửi được, gửi thất bại và hủy không còn operation. Kiểm lại trên app thật bằng nút Stop của Orb. Chỉ đạt khi có overlap, `acked=true`, `countBase=ACK_INSTANT`, `injectedEventsAfterAck=0`, `heldAfterMonitor=[]`, `hookActive=true` và `STOP_WORKER drained=true` cùng request. Ghi riêng kết quả UI và ACK của Agent.

### P1 — Taskbar và focus Edge trên candidate Cua

- **Search → Calculator.** `SDK_WINDOW_NOT_ENUMERATED`, `unfilteredContainsHwnd=false`, `abiStatus=0` cho `Shell_TrayWnd`. Cua bỏ HWND đích khỏi cả danh sách theo PID lẫn danh sách đầy đủ. Agent đã từ chối trước khi phát input; không có Calculator mới. Kiểm đường native cho vai trò Taskbar của DESKTOP_SHELL nếu Cua không hỗ trợ đúng HWND, chỉ khi chứng minh chưa dispatch và vẫn giữ binding, hit-test và permit. Sau một cú bấm, phải thấy SearchHost có ref edit đang focus, rồi kiểm độc lập cửa sổ Calculator. Không replay khi receipt không rõ.
- **Edge → Wikipedia → History.** Hai lượt loopback qua Orb đã gửi Alt+D nhưng chưa xác minh được focus bằng observation mới. Lượt thứ hai đọc lại UIA hai lần rồi kết thúc `UNKNOWN / NATIVE_NO_PROGRESS` trước khi gõ URL. Edge vẫn đo 0% và không có WS 1008. Sửa luồng xác minh focus dùng dữ liệu mới trên đúng HWND/PID/process-start, phân biệt thiếu bằng chứng focus với lỗi phím. Sau đó chỉ gửi URL khi đủ focus, xác minh host/path và so phần trăm cuộn của cùng tài liệu. Trong ca này phải xác nhận mục History xuất hiện trong vùng nhìn. Giữ điều tra WS 1008 là vấn đề lịch sử, chỉ mở lại khi tái hiện cùng dòng receipt bị từ chối.
- **ScrollPattern.** Cả COM và managed UIA đã đưa phần trăm cuộn vào ref có pattern `scroll`, và ToolCatalog chung kiểm phạm vi 0–100. Hồi quy trên Windows đạt 999 bài, 63 skip, không lỗi mới. Chưa có bằng chứng E2E phần trăm tăng sau một cú cuộn tới Wikipedia. Giữ hợp đồng hiện có và xác minh trước/sau với cửa sổ Edge thật.

### Ràng buộc và bàn giao

Giữ Cloud Consent, Approval theo hệ quả, quyền owner/device, guard UAC/secure desktop/ô mật khẩu, HWND+PID+process-start+epoch, permit/receipt, chống replay, fence và Stop/takeover. Mọi tệp và bằng chứng ở `D:/jarvis`. Không thay bản đang cài cho đến khi nghiệm thu; tránh lẫn kết quả candidate với production. Bản DeepSeek thật vừa dùng 6 request; còn 7 đến trần 268. Không tự dùng thêm quota nếu Owner chưa duyệt lượt mới.

Khi kiểm lại, Owner gửi mỗi yêu cầu bằng lời qua Orb. NEXA tự nhìn, tìm, bấm, gõ và cuộn trên ứng dụng thật. Dùng log hoặc oracle chỉ đọc để xác minh. Báo riêng từng ca, số request, mã lỗi đầu tiên, thao tác thực tế và mục tiêu đã quan sát được.

- [Báo cáo Windows và oracle các lượt candidate](../../.local/nexa-duet-acceptance-2705c9d/REPORT.md)
- [Log lượt DeepSeek thật trên production 1134](../../.local/runtime/server-20261225-103723-043.log)
