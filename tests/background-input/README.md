# G3 background-input matrix (measurement only)

Measures whether each input method changes the foreground window on four app kinds. It never changes how NEXA
acts: AGENTS.md forbids switching between background and direct control without the Owner's approval.

- `matrix.example.json` lists the four app kinds and, per kind, a window title pattern and one harmless control
  (a toggle, a scrollable list or a field whose value is written back unchanged). The Owner picks the windows;
  nothing here is a product path or an app-specific script.
- `run-matrix.ps1` (Windows PowerShell 5.1 or 7, needs a fresh quiet window from the Owner) runs every method
  on every kind at least 5 times and writes JSONL: method, appKind, rep, foreground before/after, whether the
  target was raised, the observed effect and any error.
- `score.cjs` turns that JSONL into the 16-cell table and fails until each cell has 5 valid repetitions.

```
pwsh -File tests/background-input/run-matrix.ps1 -Config my-matrix.json -Out D:\jarvis\.local\nexa-g3-matrix\run.jsonl
node tests/background-input/score.cjs D:\jarvis\.local\nexa-g3-matrix\run.jsonl
```
Real input (`sendinput`) moves the pointer and clicks: run it only in the quiet window.

Pick targets where a click at the control's centre is harmless: a blank Edge tab (no links), an empty editor in
the Electron app, an empty Notepad, Calculator's Clear button. Every window title must match exactly one window,
otherwise that attempt is recorded as `TARGET_NOT_UNIQUE` and nothing is sent.
