import test from 'node:test';
import assert from 'node:assert/strict';
import { commandIssueExport, issueCategories } from '../models/command-issues.ts';

test('batch export retains actionable metadata and occurrence IDs but excludes local command samples', () => {
  const group = { unexpectedContent:'fixture-private-future-field', id:'group-1', category:'FAILED', code:'SEMANTIC_PROPOSAL_INVALID', diagnostic:'GOAL_BROWSER', tools:['video_control'],
    deviceId:'device-1', provider:'deepseek', model:'deepseek-flash', count:2, reviewedCount:0,
    firstSeen:'2026-12-11T00:00:00Z', lastSeen:'2026-12-11T01:00:00Z', requestIds:['request-1','request-2'],
    samples:[{id:'request-1',conversationId:'conversation-1',command:'fixture-private-owner-text',at:'2026-12-11T00:00:00Z'}] };
  const view={generatedAt:'2026-12-11T01:00:00Z',days:30,limit:1000,truncated:true,occurrenceCount:12,groups:[group]};
  const text=commandIssueExport(view,[group]);const exported=JSON.parse(text);
  assert.equal(exported.truncated,true);assert.equal(exported.occurrenceCount,2);assert.deepEqual(exported.groups[0].requestIds,group.requestIds);
  assert.ok(!text.includes('fixture-private-future-field'));assert.ok(!text.includes('fixture-private-owner-text'));assert.ok(!text.includes('conversation-1'));assert.equal(exported.groups[0].samples,undefined);
  assert.deepEqual(JSON.parse(commandIssueExport(view,[])).groups,[]);
});
test('intentional denials and clarifications are visibly separate from technical failures', () => {
  assert.notEqual(issueCategories.DENIED,issueCategories.FAILED);assert.notEqual(issueCategories.CLARIFICATION,issueCategories.FAILED);
  assert.ok(issueCategories.OWNER_REPORTED);assert.ok(issueCategories.UNSUPPORTED);
});
