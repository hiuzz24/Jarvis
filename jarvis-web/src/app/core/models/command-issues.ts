export interface CommandIssueSample { id: string; conversationId: string; command: string; at: string; }
export interface CommandIssueGroup {
  id: string; category: string; code: string; diagnostic: string | null; tools: string[];
  deviceId: string | null; provider: string; model: string; promptDigest?: string; catalogDigest?: string; count: number; reviewedCount: number;
  firstSeen: string; lastSeen: string; requestIds: string[]; samples: CommandIssueSample[];
}
export interface PerformanceRow {
  prompt:string; catalog:string; total:number; succeeded:number; failed:number;
  measured:number; tokens:number; meanMillis:number;
}
export function regression(current:PerformanceRow, prior:PerformanceRow) {
  if (current.total<10 || prior.total<10 || [current,prior].some(row =>
      ![row.prompt,row.catalog].every(d=>/^[a-f0-9]{64}$/.test(d)))) return false;
  return 10 * (current.failed * prior.total - prior.failed * current.total) >= current.total * prior.total;
}

export function testCases(groups:CommandIssueGroup[]) {
  return groups.map(g => ({
    category:g.category, code:g.code, tools:g.tools, occurrences:g.count,
    promptDigest:/^[a-f0-9]{64}$/.test(g.promptDigest??'')?g.promptDigest:null,
    catalogDigest:/^[a-f0-9]{64}$/.test(g.catalogDigest??'')?g.catalogDigest:null,
    check:g.category==='DENIED' ? 'Không thực thi sau khi từ chối' :
      g.category==='UNSUPPORTED' ? 'Đánh giá phạm vi hỗ trợ, giữ từ chối khi bị cấm' :
      g.category==='OWNER_REPORTED' ? 'Đối chiếu hiệu ứng với mục tiêu' :
      g.category==='CLARIFICATION' ? 'Kiểm tra thiếu đích và ngữ cảnh' :
      'Kiểm tra hợp đồng, quyền và kết quả thực thi',
    input:null, status:'NEEDS_SYNTHETIC_INPUT'
  }));
}

export interface CommandIssueView {
  performance?: PerformanceRow[];
  generatedAt: string; days: number; limit: number; truncated: boolean; occurrenceCount: number; groups: CommandIssueGroup[];
}
export const issueCategories: Record<string, string> = {
  INCOMPLETE: 'Thiếu điều kiện thực hiện', FAILED: 'Lỗi kỹ thuật / thực thi', OWNER_REPORTED: 'Owner báo chưa đúng', DENIED: 'Owner từ chối quyền',
  CANCELLED: 'Đã hủy', CLARIFICATION: 'Cần làm rõ', UNSUPPORTED: 'Chưa hỗ trợ / đã từ chối',
};
/** Export technical metadata only. The local preview is deliberately excluded. */
export function commandIssueExport(view: CommandIssueView, groups: CommandIssueGroup[]): string {
  return JSON.stringify({ version: 1, generatedAt: view.generatedAt, days: view.days, truncated: view.truncated,
    scope: 'Selected groups within the displayed bounded local history; no command text or raw plans',
    occurrenceCount: groups.reduce((sum, group) => sum + group.count, 0),
    groups: groups.map(group => ({ id: group.id, category: group.category, code: group.code, diagnostic: group.diagnostic,
      tools: group.tools, deviceId: group.deviceId, provider: group.provider, model: group.model,
      promptDigest: group.promptDigest, catalogDigest: group.catalogDigest, count: group.count, reviewedCount: group.reviewedCount,
      firstSeen: group.firstSeen, lastSeen: group.lastSeen, requestIds: group.requestIds,
    })),
  }, null, 2);
}
