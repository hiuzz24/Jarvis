# Ma trận truy xuất yêu cầu và sự cố

Incident IDs theo đề bài audit 25/11/2026. Trong báo cáo lịch sử, các chữ C–F có thể khác. Định danh bằng mô tả và turn ID. ADR mặc định là B, trong đó A xử lý presentation trước, C hoãn.

| Requirement | Incident hoặc bằng chứng | Root cause và độ chắc chắn | Finding | Decision → Session / task | Test ID | Acceptance |
|---|---|---|---|---|---|---|
| R01 | A search-only | CONFIRMED 1034 goal đã bị rút tại model. Owner báo 1035 giữ đúng, chưa có receipt success độc lập | C01, A05 | B → B2 preserve exact span, E1 native URL | B-T1, E-T1, U02 | AG-SEMANTIC, AG-BROWSER |
| R02 | B GOAL_SHAPE/GOAL_CONTRADICTION | CONFIRMED diagnostics. Field/flags raw INCONCLUSIVE. Chồng ánh xạ goal step | A03, C02, D01, D04 | B → B1–B3 | B-T2 | AG-SEMANTIC |
| R03 | B YOUTUBE_SELECTION_REQUIRED, query/channel split | CONFIRMED `3d067797...` goal full, query=game/channel=team đụt, NOT_FOUND, step sau fail trước dispatch | C01, C03, B04 | B → B2/E1 | B-T1, E-T2, U03 | AG-SEMANTIC, AG-BROWSER |
| R04 | B PLAYBACK_NOT_VERIFIED | CONFIRMED điều kiện source của native, kết cục play thật G INCONCLUSIVE | C07, B03, B07 | A/B → D2, E2–E3 | D-T2, E-T3, U04 | AG-PRESENTATION, AG-BROWSER |
| R05 | C Ghost/DEPENDENCY | CONFIRMED log shape + DB pre-bind rejection. Alias nguyên bản không lưu, LIKELY từ historical fixture | A04, D03, D04 | B → B2, C1–C2 | B-T2, C-T1 | AG-SEMANTIC, AG-EXECUTION |
| R06 | D Home sau failed | CONFIRMED DB `1c5feb39...` lập OPEN_VIDEO. History contamination LIKELY. Frontend race là risk độc lập | C05, A02 | B → F1/F3 | F-T1, F-T3, U05 | AG-CONTEXT |
| R07 | E grant vẫn hỏi | INCONCLUSIVE complaint exact. Hai đường cloud/tool và scope match CONFIRMED | A02, A06, A07 | Investigation → F2, chỉ sửa nếu trace chứng minh | F-T2, U06 | AG-CONTEXT |
| R08 | F Brave mất login | CONFIRMED mode khác profile. Incident exact mode/profile INCONCLUSIVE | B02, B03, C07 | Investigation → E1/E3 Owner UAT | E-T1, E-T3, U07 | AG-BROWSER + clearance |
| R09 | G 2 video/title lệch | CONFIRMED fixture last-row defect. LIKELY trùng G. Raw order/receipt G chưa đối chiếu | D06, A08, B06 | A/B → D1–D3, C2 authoritative binding | D-T1, C-T1, U08 | AG-PRESENTATION, AG-EXECUTION |
| R10 | H AV / JAR mất | INCONCLUSIVE detection context/causality; hash hiện tại không phải clearance | A11 | Investigation → A2/A3, G3 sau clearance | A-T2, G-T3 | AG-BASELINE + AG-RELEASE, native BLOCKED |
| R11 | 7 live probes chỉ planner | CONFIRMED phạm vi trong report; native/provider proof khác fixture | A03, D05 | B → B3, G1/G2 | B-T3, G-T1, G-T2 | AG-SEMANTIC + AG-RELEASE |
| R12 | Direct tool safety/replay | CONFIRMED policy recheck và dedup; cross restart chưa được audit runtime | A01, A06–A10, B01 | B → C2/C3, D2, G1 | C-T2/C-T3, D-T3, U09/U10 | AG-EXECUTION, AG-PRESENTATION |
| R13 | Prompt injection / review scope | CONFIRMED source goal binding thiếu action/output, title untrusted. Runtime exploit NOT TESTED | A02, A08, A09, C05, C06 | B → F1; C loop mở rộng hoãn | F-T1, C-T3 | AG-CONTEXT |
| R14 | Release và diagnostics consistency | CONFIRMED patch 1038 rỗng, Web source inventory đủ, Java provenance gap | A10, A11 | A → A1/A3, G3 | A-T1/A-T3, G-T3 | AG-BASELINE + AG-RELEASE |
| R15 | Redundant lookup cho OPEN_RESULTS | CONFIRMED SEARCH_SCOPE historical, v3 workaround hoạt động có điều kiện | D02 | B → canonical SEARCH tại B1–B2 | B-T1/B-T2, U02 | AG-SEMANTIC |
| R16 | Thứ tự, content type, empty thật | CONFIRMED source Short fallback và YouTube renderer-specific. Thứ tự native bất khả suy | B04, B05, C04 | B → E1–E2, fixtures | E-T2, U03 | AG-BROWSER |

Gate tham chiếu [acceptance](nexa-acceptance-strategy.md), hiện trạng [sự cố](../audit/nexa-incident-root-causes.md), finding IDs [inventory](../audit/nexa-hardcode-inventory.md). Nếu một case có nhiều gate, báo status theo từng tầng. Không đóng Investigation chỉ vì code compile.
