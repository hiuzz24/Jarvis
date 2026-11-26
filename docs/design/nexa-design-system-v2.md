# NEXA Design System v2.0

**Vai trò phụ trách:** Agent B (UI Designer & Design System Architect)\
**Tên hệ thống:** NEXA Design System 2.0 (`--nx-*` semantic tokens + tương thích ngược `--bg-*`, `--surface-*`)

---

## 1. Triết lý thị giác

- **Tông cảm xúc:** Trầm tĩnh (*Calm*), Thông minh (*Intelligent*), Thuần desktop (*Desktop-native*), Hiện đại không phô trương.
- **Kỷ luật ánh sáng & độ sâu:** Sử dụng 4 tầng bề mặt phân cấp bằng độ sáng nhẹ thay vì đóng khung nhiều border đậm hay lạm dụng shadow/glow.
- **Điểm nhấn tinh tế:** Cyan dịu (`#38bdf8` Dark / `#0284c7` Light) kết hợp Indigo-Violet (`#818cf8`) chỉ xuất hiện ở NEXA Orb, trạng thái tương tác chính và chỉ báo ngữ nghĩa.
- **Iconography thống nhất:** Toàn bộ dùng hệ thống SVG stroke `1.75px` (`jarvis-icon`, `14px` / `16px` / `18px` / `20px`), **không dùng emoji làm icon hệ thống**.

---

## 2. Token màu sắc & Chủ đề (Dark & Light Themes)

### A. Chủ đề tối mặc định — `Obsidian Calm` (`data-theme="navy"` / `:root`)
| Token | Giá trị | Vai trò ngữ nghĩa |
| --- | --- | --- |
| `--bg-canvas` | `#0b0d12` | Nền chính toàn cửa sổ Desktop & Workspace |
| `--bg-elevated` | `#10131a` | Header, Sidebar hội thoại, thanh composer dock |
| `--surface-1` | `#151922` | Khối nội dung, bong bóng AI/Task Timeline, Setting sections |
| `--surface-2` | `#1c222e` | Sub-card, pill tương tác, hover surface |
| `--surface-3` | `#242c3a` | Trạng thái nhấn (active), hover control nâng cao |
| `--surface-input` | `#0f131b` | Ô nhập liệu & Select |
| `--text-primary` | `#f8fafc` | Văn bản chính (tương phản `> 15:1` trên canvas) |
| `--text-secondary` | `#a1acc2` | Mô tả, phụ đề, nhãn phụ |
| `--text-muted` | `#6c778d` | Timestamp, hint phím tắt, metadata phụ |
| `--border-subtle` | `rgba(255, 255, 255, 0.08)` | Đường tách tinh tế |
| `--border-default` | `rgba(255, 255, 255, 0.14)` | Viền control có thể tương tác |
| `--accent-primary` | `#38bdf8` | Nhận diện NEXA, nút hành động chính |
| `--accent-secondary` | `#818cf8` | Nhấn giọng nói / quyền tin cậy |
| `--success` / `--warning` / `--danger` | `#34d399` / `#fbbf24` / `#f87171` | Thành công / Chờ duyệt-Cảnh báo / Thất bại-Từ chối |

### B. Chủ đề tối trung tính — `Graphite Slate` (`data-theme="graphite"`)
- `--bg-canvas: #09090b`, `--bg-elevated: #101013`, `--surface-1: #16161b`, `--surface-2: #1e1e24`, `--surface-3: #27272f`, giữ nguyên độ tương phản chuẩn AAA/AA.

### C. Chủ đề sáng — `Daylight Pearl` (`data-theme="light"`)
| Token | Giá trị | Vai trò ngữ nghĩa |
| --- | --- | --- |
| `--bg-canvas` | `#f6f8fb` | Nền chính sáng dịu chống chói mắt ban ngày |
| `--bg-elevated` | `#ffffff` | Header, Sidebar, Composer dock |
| `--surface-1` | `#ffffff` | Card cài đặt, Timeline, Popover |
| `--surface-2` | `#eef2f7` | Bong bóng user, pill nền nhẹ |
| `--surface-3` | `#e2e8f0` | Hover state |
| `--surface-input` | `#ffffff` | Input/Select nền trắng sạch |
| `--text-primary` | `#0f172a` | Độ tương phản `> 14:1` trên `#ffffff` |
| `--text-secondary` | `#475569` | Nhãn giải thích |
| `--text-muted` | `#64748b` | Timestamp & metadata |
| `--border-subtle` | `rgba(15, 23, 42, 0.08)` | Viền phân cấp sáng |
| `--accent-primary` | `#0284c7` | Xanh sâu tương phản tốt trên nền trắng (`color: #ffffff` trên nút chính) |

---

## 3. Typography Scale

- **Font Sans:** `'Inter', 'Segoe UI Variable Text', 'Segoe UI', system-ui, -apple-system, sans-serif`
- **Font Mono:** `'Cascadia Code', 'Cascadia Mono', Consolas, ui-monospace, monospace`
- **Thang kích thước:**
  - `--text-2xs`: `0.70rem` (`11.2px`) — Timestamp gọn, mã model phụ
  - `--text-xs`: `0.78rem` (`12.5px`) — Pill header, nhãn trạng thái, badge
  - `--text-sm`: `0.875rem` (`14px`) — Control, nội dung danh sách sidebar, cài đặt
  - `--text-base`: `0.95rem` (`15.2px`) — Văn bản hội thoại chính (`line-height: 1.62`)
  - `--text-lg`: `1.08rem` (`17.3px`) — Tiêu đề dialog / card chính
  - `--text-xl`: `1.28rem` (`20.5px`) — Chào mừng Orb Workspace
  - `--text-2xl`: `1.55rem` (`24.8px`) — Tiêu đề trang Control Center

---

## 4. Spacing, Radii, Elevation & Motion

- **Spacing Scale (`4px` grid):** `--space-1: 4px`, `--space-2: 8px`, `--space-3: 12px`, `--space-4: 16px`, `--space-5: 20px`, `--space-6: 24px`, `--space-8: 32px`.
- **Border Radius:** `--radius-sm: 8px`, `--radius-md: 12px`, `--radius-lg: 16px`, `--radius-xl: 22px`, `--radius-pill: 9999px`.
- **Elevation:** `--shadow-sm: 0 2px 10px rgba(0,0,0,0.22)`, `--shadow-md: 0 18px 44px rgba(0,0,0,0.48)` (Light mode dùng opacity `0.06` / `0.14` để không bị đục).
- **Focus Ring:** `outline: 2px solid var(--accent-primary); outline-offset: 2px;` áp dụng thống nhất qua `:focus-visible`.
- **Motion:** `--transition-fast: 140ms cubic-bezier(0.2, 0.8, 0.2, 1)`, `--transition-base: 220ms cubic-bezier(0.2, 0.8, 0.2, 1)`, `--transition-slow: 380ms cubic-bezier(0.2, 0.8, 0.2, 1)`. Khi `@media (prefers-reduced-motion: reduce)` hoặc `sphereQuality === 'reduced'`, mọi animation chuyển về tĩnh hoặc cross-fade `<= 1ms`.

---

## 5. Kho Component thống nhất (18 Components)

| Component | File / Selector | Trách nhiệm |
| --- | --- | --- |
| Button / Icon Button | `.j-btn` (`.primary`, `.secondary`, `.ghost`, `.danger`, `.sm`, `.icon-only`) | Hành động thống nhất trên toàn app |
| Input / Textarea / Select | `.j-input`, `.j-textarea`, `.j-select` | Form đồng nhất với focus ring chuẩn |
| Menu / Drawer | `jarvis-navigation-drawer`, `.nx-sidebar`, `jarvis-quick-actions-popover` | Điều hướng & tác vụ nhanh |
| Tooltip / Popover | `jarvis-connection-status-popover` + model picker popover | Thanh trạng thái gọn ở topbar |
| Dialog | `dialog.j-dialog`, `jarvis-approval-dialog`, `jarvis-execution-detail-sheet` | Phê duyệt & chi tiết kỹ thuật |
| Status Indicator | `jarvis-status` (dot + shape + text) | Không phụ thuộc duy nhất vào màu sắc |
| Chat Bubble | `dashboard.html`, `chat.html` | User bubble phải nhẹ nhàng; NEXA stream sạch kiểu văn bản |
| Task Timeline | `nexa-task-timeline` + `jarvis-execution-card` | Tiến trình đa bước + chi tiết mở rộng |
| Model Selector | Pill dropdown trên Chat header + fallback indicator | Đổi model nhanh, tách khỏi composer |
| NEXA Orb | `jarvis-orb, jarvis-particle-sphere` | 7+ trạng thái thực hệ thống (`svg` + `lottie_light`) |
| Settings Row & Cards | `jarvis-settings`, `jarvis-gemini-settings`, `jarvis-voice-controls` | Control Center 8 nhóm + Theme Dark/Light |
| Navigation & Empty State | `jarvis-navigation-drawer`, `jarvis-empty-state`, `jarvis-skeleton` | Điều hướng & trạng thái chờ/rỗng cao cấp |
