const {test} = require('node:test');
const assert = require('node:assert/strict');
const {triage} = require('./planner-recurrence.cjs');
function run(variant,matched,actual='ACTION',digest='a') {
  const sample={id:'synthetic',phase:'core',variant};
  const row={attempt:1,case:sample.id,cohort:sample.phase,variant,model:'test',promptDigest:digest.repeat(64),expectedType:'CHAT'};
  return {campaign:{maximumRequests:1,model:'test',requests:[sample]},ledger:[
    {...row,phase:'attempt'}, {...row,phase:'result',transportValid:true,valid:true,matched,
      actual:{requestType:matched?'CHAT':actual},private:'private-fixture'}]};
}
test('retry subset is not an extra pass for unmeasured variants',()=>{
  const result=triage([run('0',false),run('1',true),run('0',false,'CLARIFICATION','b')]);
  assert.equal(result.rows.length,2);
  assert.equal(result.rows[0].history,'1M 3M');
  assert.equal(result.rows[0].unexpected,1);
  assert.equal(result.rows[0].prefixes,2);
  assert.equal(result.rows[1].unresolved,false);
  assert.ok(!JSON.stringify(result).includes('private-fixture'));
});
test('distinguish instability under one prefix from a changed version',()=>{
  assert.ok(triage([run('0',false),run('0',true)]).rows[0].changed);
  assert.ok(!triage([run('0',false),run('0',true,'CHAT','b')]).rows[0].changed);
  assert.throws(()=>triage([{...run('0',false),ledger:[]}]));
});
