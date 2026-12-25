# G4 benchmark: one step at a time vs. a short routine chain

Status: PREPARED OFFLINE. Not yet run on Windows.

G4 is an experiment behind a flag, default OFF. With the flag on, the model may send
2 or 3 `window_input_action` steps (click, double_click or scroll only, LOCAL_UI, on
uniquely named refs of one fresh `uia_snapshot`, no coordinates, no consequence) in one
batch. Before each later step the Coordinator observes the same window again (a hidden
`uia_snapshot`). It continues only if the app and title are unchanged and exactly one
control with the same kind and name is still there. Any doubt ends the chain with
`MULTISTEP_DIVERGED` and the model is asked again. Each step still gets its own permit,
consequence tier, Approval, target lock and Stop fence.

This folder measures whether that saves model round trips without losing success.

## Turn the flag on or off

The server reads, in this order:

1. JVM property `-Dnexa.native.multistep=true`
2. Environment variable `NEXA_NATIVE_MULTISTEP=true`

Anything else means OFF. Restart the server between modes. Only DRIVE mode tells the
model about the chain (`routineInputChain` in the runtime facts); GUIDE and BACKGROUND
never see it.

## Run

1. Same machine, same window layout, same Agent build for both modes. Close unrelated windows.
2. For each case in `cases.example.tsv` (copy and adapt; cases are commands, not scripts):
   - Start the server with the flag OFF. Give the command to the Orb. Note the run id
     (server log line `NEXA native run summary run=...`) and whether "done when" is true.
   - Restart with the flag ON. Same command, same starting state. Note the same.
   - Repeat each case at least 3 times per mode. Alternate the order of modes.
3. Write one line per run into `results.tsv` (see `results.example.tsv`):
   `case<TAB>mode<TAB>run id<TAB>yes|no<TAB>note`.
4. Score:

   ```
   node tests/multistep-benchmark/score.cjs results.tsv .local/runtime/server-*.log
   ```

   It prints per mode: runs, success rate, median model requests, median model ms,
   median stage ms, self-checks and divergences. It exits 1 if a run id has no summary
   line or the logged mode differs from what you wrote.

## Log lines used

- `NEXA native run summary run=… mode=ONE_STEP|MULTISTEP state=… modelRequests=… toolCalls=… selfChecks=… modelMs=… stageMs=…`
- `NEXA multistep accepted|refused run=… steps=… reason=…`
- `NEXA multistep check run=… step=… of=…`, `NEXA multistep continue …`
- `NEXA multistep diverged run=… step=… reason=CHECK_…`

## Decision rule (proposed)

Keep G4 experimental unless, over all cases, MULTISTEP has a success rate no lower than
ONE_STEP and at least 25% fewer median model requests. Any wrong-target input in either
mode stops the benchmark and is reported as a bug, not as a data point.

No DeepSeek calls are made from the offline tests in this repository; this benchmark is
run by the Owner on Windows with their own quota.
