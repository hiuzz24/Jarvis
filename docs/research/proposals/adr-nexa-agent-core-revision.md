# Proposed ADR addendum — Option B

Chờ Owner phê duyệt. [ADR gốc](../../architecture/adr-nexa-agent-core.md) giữ nguyên. [Phân tích năm hướng A–E](../nexa-master-plan-impact.md).

**Quyết định đề xuất** giữ Option B và dùng A cho stabilization. Xem xét C sau 13G ở ADR riêng nếu holdout/UAT chứng minh thiếu dynamic action. D external runtime loại khỏi Core. E reuse Playwright Java hiện có; spike Spring AI chưa được giao. Không upgrade Spring Boot.

**Bổ sung ba invariant** là source-admitted capability là hint, authorization luôn kiểm lại; observation gắn ID/snapshot/checked proof; retry trước effect tách khỏi reissue đã dispatch. Các invariant này học từ OpenClaw và Browser Harness, giữ authoritative state của Java. Không kích hoạt auto dispatch, long-term memory, generic tool loop, Node/Python runtime hoặc extension.

**Hệ quả** thêm fixture và optional evidence metadata trên V14. Mặc định legacy v3 chưa đổi. Rollback bỏ overlay/config mới, đọc các record đã có, giữ v3/v4 compat và no destructive migration. [Contracts](nexa-agent-contracts-revision.md)
