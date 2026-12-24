import test from 'node:test';
import assert from 'node:assert/strict';
import {suite} from '../../scripts/issue-regression.mjs';
test('suite derives exclusively from synthetic fixtures, deduplicates and marks gaps',()=>{
  const group={tools:['open_application'],category:'OWNER_REPORTED',input:'DO_NOT_EXPORT'};
  const result=suite({version:1,cases:[group,group,{tools:['DO_NOT_EXPORT']}]});
  assert.ok(result.rows.length>0);
  assert.deepEqual(result.unmatched,[3]);
  assert.deepEqual(result.rows,suite({version:1,groups:[group]}).rows);
  assert.ok(!JSON.stringify(result).includes('DO_NOT_EXPORT'));
  for(const line of result.rows) assert.ok(JSON.parse(line.split('\t')[1]).steps.some(s=>s.tool==='open_application'));
});
test('refusal cases cannot select actions',()=>{
  const result=suite({version:1,cases:[{category:'UNSUPPORTED',tools:[]}]});
  assert.ok(result.rows.length>0);
  for(const line of result.rows) assert.equal(JSON.parse(line.split('\t')[1]).requestType,'NO_ACTION');
});
