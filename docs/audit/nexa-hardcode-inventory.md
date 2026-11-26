# Danh mục logic xác định và hardcode

## Quyết định từng finding cho Antigravity

Đối chiếu ngày 25/11 với active bundle 1038 và source hiện có giữ nguyên phương pháp đếm. **A11/B7/C7/D6**. Trong bảng, KEEP giữ invariant, SIMPLIFY giảm biểu diễn, REFACTOR đổi ranh giới có regression, REMOVE chỉ bỏ sau compatibility gate. C01–D05 có thể cùng text normalization nhưng là các đơn vị thay đổi độc lập. Không đếm twice theo số provider. Danh mục D phản ánh mục đích compatibility theo lịch sử, không suy động cơ từ tên hàm.

| Finding | Recommendation | Phiên và điều kiện |
|---|---|---|
| A01 | KEEP | 13C, khóa idempotency và retry unknown |
| A02 | KEEP | 13F, bổ sung revision match ở evidence |
| A03 | KEEP | 13B, strict cả v3/v4 |
| A04 | KEEP | 13C, chuyển ownership metadata về Java |
| A05 | KEEP | 13B/13E, encode một canonical target |
| A06 | KEEP | 13F, compare exact scope, không widen |
| A07 | KEEP | 13C/13F, revalidate và lock |
| A08 | KEEP | 13D/13C, checked result giữ nguồn |
| A09 | KEEP | 13C/13G, bounded như hiện tại |
| A10 | KEEP | 13G regression, preservation |
| A11 | KEEP | 13A/13G, cải thiện provenance một lần |
| B01 | KEEP | 13B/13G, adapters chạy thật theo registry |
| B02 | KEEP | 13E, xác minh profile/argv |
| B03 | KEEP | 13E, công bố proof theo mode |
| B04 | KEEP | 13E, cover renderer drift và sign-in |
| B05 | KEEP | 13E, giữ insertion order |
| B06 | KEEP | 13C, persist selected ordinal |
| B07 | KEEP | 13E, SSRF/receipt scope invariants |
| C01 | REFACTOR | 13B, exact spans, legacy fallback có gate |
| C02 | SIMPLIFY | 13B, operation capability thay incident rules |
| C03 | REFACTOR | 13B, exact channel provenance |
| C04 | REFACTOR | 13E, structured type hoặc unsupported, không đoán |
| C05 | REFACTOR | 13F, explicit context/evidence refs |
| C06 | SIMPLIFY | 13D, structured tool facts. Giữ guard cũ cho chat |
| C07 | REFACTOR | 13D/13C/13E, capability-level proof thay branch goal riêng |
| D01 | REMOVE | 13B, chỉ decoder v4. V3 còn compatibility tới gate |
| D02 | REMOVE | 13B, single canonical SEARCH ở v4 |
| D03 | REFACTOR | 13C, typed provenance, giữ fixture legacy |
| D04 | REMOVE | 13B, v4 grammar hẹp, legacy khi cần |
| D05 | SIMPLIFY | 13B, strict v4 và regression v3 |
| D06 | REFACTOR | 13D, structured projection, cô lập prose legacy |

Xem [ma trận requirements](../plans/nexa-requirements-traceability.md) và [thứ tự triển khai](../plans/nexa-master-implementation-plan.md).

**Kết quả** 31 cụm phát hiện. Giữ bản chất của **18 cụm A+B**. Xem xét thay hoặc thu hẹp **13 cụm C+D**. Đếm mỗi đơn vị theo mục đích và biên thay đổi, ví dụ ba regex liên quan trong một hàm là một cụm nếu thay cùng nhau. Một cụm có thể dẫn nhiều file. Các adapter tương tự có chung nhiệm vụ được nhóm. Không đếm từng regex, enum, mã lỗi, UI string, fixture hay lần lặp nhánh. Đây là số mục có bằng chứng trong phạm vi production và release chain, không phải số literal toàn repo.

**Cách dò** rà source Java, TypeScript, Rust, scripts, migrations và runtime prompt theo pattern matching, text rewriting, branch trên tool/site/action, scope/approval, fallback, synthetic steps và UI parsing. Đối chiếu đường gọi của các kết quả, loại dependency, generated asset và test-only. `TaskIntent`, `AdvancedIntents`, `CommandLanguage`, `YouTubeIntent` xuất hiện trong test hoặc lịch sử. Chúng không tham gia production dispatch hiện tại. Các ví dụ cụm từ trong prompt vẫn nằm trong phạm vi kiểm tra.

## A — Logic xác định cần thiết (11)

| ID / ưu tiên | File và đoạn neo | Mục đích, đường thực thi và khuyến nghị |
|---|---|---|
| A01 / giữ | `AiTurns.java:52–81` `store.replay(conversation,key)` | Cho phép retry request mà không nhân đôi, khóa theo Owner và payload. Generalization độc lập câu chữ. Giữ kiểm tra xung đột và test concurrent. |
| A02 / giữ | `CloudConsents.java:23–51` `v.revision()==r.getLong("revision")` | Quyền gửi cloud và thu hồi; bảo toàn biên provider. Giữ, bổ sung kiểm evidence reuse theo revision. |
| A03 / giữ | `SemanticPlans.java:24–28,75–88,515–522` `STRICT_DUPLICATE_DETECTION`, `UNKNOWN_FIELD` | JSON strict, type, bounds trước dispatch. Các rule chuyển dạng lịch sử được đếm riêng ở D. |
| A04 / giữ | `SemanticPlans.java:298–367`, `AgentTasks.java:196–234` `dependency`, `DEPENDENCY_UNVERIFIED` | Mọi referent phải trỏ đến evidence trước, predecessor chạy trước. Giữ invariant, chuẩn hóa ownership metadata. Alias compatibility thuộc D03. |
| A05 / giữ | `BrowserDestination.java:25–57` `URLEncoder.encode(query,...)`, `navigation` | Encode và allowlist URL, origin và parameter shape. Không có ý định tiếng Việt nào ở lớp này. |
| A06 / giữ | `ToolPolicy.java:27–95`, `AutomaticScope.java` `REQUIRE_APPROVAL`, `matches` | Device/identity/argument/scoped trust. Generalization qua schema+policy, không bằng miễn approval khi model tự tin. |
| A07 / giữ | `ApprovalService.java:28–69`, `ToolDispatcher.java:104–143` `store.lock`, `policy.evaluate` | Serialize quyết định, check revoked trước gửi, permission được bind vào tool request. Giữ idempotency và cửa sổ race test. |
| A08 / giữ | `ToolResults.java:29–107`, `IntelligenceEvidence.java` `dispatchedAt`, URL/browser equality | Xác thực connection, lifecycle, schema, evidence. Dùng đồng nhất TTL/clock, phân biệt receipt thô và enrichment. |
| A09 / giữ | `SemanticRuns.java:49–53`, `AgentTasks.java:263–270,466–482`, `ToolRunner.java:48–59` `rounds<3`, `REPEATED_VERIFIED_STEP`, `seen` | Giới hạn vòng, timeout, hủy và chống replay. Bounded là tốt. Không mở rộng ngân sách ngầm. |
| A10 / giữ | `SecurityConfig.java:32–105`, `AgentWebSocketConfig.java:40–68` `LocalOriginFilter`, `Bearer` | CSRF, origin, loopback và xác thực Agent. Độc lập ngôn ngữ. |
| A11 / giữ | `dev-release-bundle.ps1:35–143`, `dev-update.ps1:105–150` `Assert-DevReleaseHash`, `pendingUpdate` | Gate Owner, integrity và backup. Nâng provenance có chữ ký ở roadmap. |

## B — Chuyên biệt domain hợp lý (7)

| ID / ưu tiên | File và đoạn neo | Lý do, tác động và việc nên giữ |
|---|---|---|
| B01 / giữ | `WindowsTools.java:28–51` `Map.entry("get_battery_information",...)` | Registry handler Windows cho pin, RAM, volume, files, browser. Routing bằng tool code do planner chọn, không match câu. |
| B02 / giữ | `InstalledApplications.java:202–245`, `BrowserProfiles.java:22–38` `withBrowser`, `--profile-directory=` | Resolve identity/publisher/fingerprint và chọn profile theo Owner. Gắn profile không chứng minh tab đã load. |
| B03 / giữ | `ManagedBrowser.java:71–104,169–182,430–456` `launchPid`, `newContext` | Phân luồng native/managed, quan sát qua context cách ly. Phải công bố hậu điều kiện mỗi mode. |
| B04 / theo dõi | `YouTubeEntities.java:189–287` `videoRenderer`, `lockupViewModel`, `hasSignInPromo` | Adapter đọc cấu trúc YouTube, bỏ ads/shelf và phân biệt dữ liệu thiếu. DOM đổi có thể vỡ. Giữ test fixtures theo renderer, nhận diện lỗi rõ. |
| B05 / giữ | `YouTubeEntities.java:115–140` `LinkedHashMap` và `if (...ad...) continue` | Lọc candidate cấu trúc, giữ thứ tự insertion, dedup. Thực thi được ordinal trên danh sách đã lọc. Logic Short fallback ở C04. |
| B06 / giữ | `YouTubeSelection.java:16–75` `results.path(index)`, `TITLE`, `randomOther` | Semantics của index và selector. Dùng đúng snapshot, kiểm match title duy nhất, tách selector khỏi source schema. |
| B07 / giữ | `ManagedBrowser.java:230–322` `waitForProgress` và `PublicBrowserProxy.java:41–58,145–160` | Kiểm tiến trình media/từ chối private destination cho managed. Tách capability media của tab có định danh khỏi native PID. |

## C — Hardcode semantic dễ lỗi (7)

| ID / mức | File và đoạn neo | Lý do tồn tại, ảnh hưởng và xử lý |
|---|---|---|
| C01 / P1 | `SearchQuerySource.java:8–39` `tìm(?:...kiếm)?`, `TAIL`, `equalsIgnoreCase(target)` | Cứu query có dấu bị bớt prefix, nhưng ngữ pháp cố định, quote sau nhiều từ đệm không bắt, target khác dấu/word order không phục hồi. Dùng span trích nguyên văn và field creator tách riêng. |
| C02 / P1 | `SemanticPrompt.java:25–76` ví dụ Team Đụt, danh sách `"phát", "chạy", "play"`, hai bước bắt buộc | Hướng provider về hình dạng hợp lệ. Ví dụ đặc thù và enumerations chồng lên mục đích chuẩn làm model lệ thuộc mẫu. Mô tả capability và hậu điều kiện, giữ corpus ví dụ bên ngoài prompt production. |
| C03 / P1 | `SemanticPlans.java:154–178` `lowerTarget.contains(lowerChannel)` | Chặn model tách channel khỏi literal query. Có thể từ chối yêu cầu channel hợp lệ xuất hiện trong cùng cụm hoặc bỏ sót paraphrase. Bắt provenance channel/target độc lập. |
| C04 / P1 | `YouTubeEntities.java:115–140` `contains("short")`, `shortFallback` | Suy ý muốn Shorts dựa vào chuỗi, vẫn trả Shorts khi không có video thường. Có thể đụng tên riêng. Dùng output type rõ, empty nếu không có loại đã yêu cầu. Livestream chưa có kiểu lọc rõ trong adapter. |
| C05 / P1 | `SemanticRuns.java:65–116`, `VerifiedVideoLists.java:14–34` `LIMIT 2`, `latest` | History theo thời gian và latest evidence hữu ích nhưng dễ mang mục tiêu cũ sang câu mới, không phân loại quan hệ fresh/follow-up. Tách operation và evidence key. |
| C06 / P2 | `ChatText.java:19–58`, `AiTurns.java:188–195`, `ChatStore.java:132–138` `ACTION_CLAIM`, `DEVICE_TARGET` | Guard giọng văn giả mạo hành động. Có false positive/negative theo ngôn ngữ. Dùng structured receipt cho lời về thực thi, giữ regex như defense-in-depth khi cần. |
| C07 / P1 | `AgentTasks.java:161–173,360–406,476–485` `normal`, `managedYouTube`, `PLAYBACK_NOT_VERIFIED` | Backend chọn hậu điều kiện qua tên tool/shape plan. Hợp lý cho một demo, nhưng thêm mode/tool dễ phải đổi executor. Di chuyển quyết định completion/mode sang contract theo capability; giữ semantics không coi PID là playback. |

## D — Workaround theo sự cố (6)

| ID / mức | File và đoạn neo | Lý do tồn tại, ảnh hưởng và xử lý |
|---|---|---|
| D01 / P1 | `SemanticPlans.java:96–106` `put("output","OPEN_VIDEO")` | Cứu proposal có đủ hai bước nhưng label OPEN_RESULTS. Một intent có nhiều biểu diễn làm validation khó suy luận. Chọn schema canonical, chạy shadow so sánh trước khi bỏ. |
| D02 / P2 | `SemanticPlans.java:432–475` `normalizeResultSearch` | Xóa lookup trùng query trước browser open ở search-only. An toàn khi đủ guard, tạo grammar ngoại lệ. Cho schema một operation rõ. |
| D03 / P1 | `SemanticPlans.java:21,322–367` `SYNTHETIC_PREVIOUS_ALIASES` | Cứu alias Gemini sai trong liên kết result. Dễ thêm tên mới sau mỗi incident. Backend sinh binding từ index/provenance typed. |
| D04 / P1 | `GeminiPlanSchema.java:28–38`, `SemanticPlans.java:372–429` `UNION_TOOL_KEYS`, `REFERENCE_ECHO_KEYS` | Union args phát sinh field rỗng/echo/literal placeholder. Cleanup có guard nhưng hình dạng input không còn dễ lý giải. Dùng args riêng hoặc khai báo operation nhẹ hơn. |
| D05 / P2 | `SemanticPlans.java:525–551` `unwrapJsonFence`, `repairEnvelope` | Cho phép envelope fence hoặc thiếu brace ngoài trong phạm vi giới hạn. Theo dõi tỷ lệ và giữ validation strict sau normalize, cân nhắc bỏ khi provider schema ổn. |
| D06 / P0 | `AgentTasks.java:521`, `search-presentation.ts:3–12`, `search-results.ts:342–396` `String.join(" ",summary)`, `rowPattern` | UI parse lại câu chữ để giấu dòng đã thành card. Kỳ vọng newline/regex khiến mục cuối xuất hiện cạnh receipt, tái hiện trong audit. Dùng structured projection, cách ly legacy fallback. |

**Tổng** A 11, B 7, C 7, D 6. Nhóm A+B giữ ranh giới. Một số thực thi cần chỉnh contract và kiểm thử mà không xóa logic domain. Từng mục hardcode production nói trực tiếp đến câu chữ có tập trung trong C01/C02/C06 và các suy diễn hẹp ở C03/C04. LLM vẫn chọn action trước khi các rules đó chạy.
