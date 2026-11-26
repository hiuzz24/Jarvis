# Proposed traceability addendum

[Canonical R01–R16](../../plans/nexa-requirements-traceability.md) vẫn là yêu cầu. Các dòng Q bổ sung, giữ tất cả gate cũ.

| ID | Canonical trace | Risk từ source review | Task và test | Gate |
|---|---|---|---|---|
| Q01 | R02/R12 | Catalog snapshot không phải quyền | 13B B4 → B-T4 | AG-SEMANTIC |
| Q02 | R05/R12 | Recover/replay sau effect chưa biết | 13C C4 → C-T4 | AG-EXECUTION |
| Q03 | R09 | Kết quả list/reply/receipt cross-turn | 13D D4 → D-T4 | AG-PRESENTATION |
| Q04 | R04/R08/R16 | Stale tab, NOT_READY, proof mode | 13E E4 → E-T4 | AG-BROWSER |
| Q05 | R06/R07/R13 | Leaked stale evidence hoặc callback revision | 13F F4 → F-T4 | AG-CONTEXT |
| Q06 | R10/R11/R14 | Auto-tool execution, unmeasured UAT | 13G G4 → G-T4 | AG-RELEASE |

Source evidence theo [plan impact](../nexa-master-plan-impact.md). Không gắn nhãn pass upstream khi chỉ đọc test/source.
