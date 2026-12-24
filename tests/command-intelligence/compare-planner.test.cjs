const {test} = require('node:test');
const assert = require('node:assert/strict');
const {score,compare} = require('./compare-planner.cjs');

function fixture(failures, digest, invalid = 0, missRefusal = false) {
  const campaign = {maximumRequests:100,model:'test',requests:[]};
  const rows = [];
  for(let i=1;i<=100;i++){
    campaign.requests.push({id:String(i),phase:'core',variant:'0'});
    const expectedType = i === 100 ? 'NO_ACTION' : 'ACTION';
    const metadata = {case:String(i),cohort:'core',variant:'0',attempt:i,model:'test',promptDigest:digest.repeat(64),expectedType};
    rows.push({...metadata,phase:'attempt'},{...metadata,phase:'result',transportValid:true,valid:i>invalid,
      matched:i>failures && !(missRefusal && i===100),actual:{requestType:expectedType}});
  }
  return {campaign,rows};
}
function run(...args){ const {campaign,rows}=fixture(...args); return score(campaign,rows); }

test('strict effect threshold, structural gate and refusals are independent',()=>{
  assert.equal(run(5,'a').summary.gate,false);
  assert.equal(run(4,'a',3).summary.gate,false);
  assert.equal(run(0,'a',0,true).summary.gate,false);
  const report=compare(run(5,'a',3),run(4,'b',2));
  assert.equal(report.after.gate,true);
  assert.equal(report.after.validMismatch,2);
  assert.deepEqual(report.delta,{validGained:1,validLost:0,matchedGained:1,matchedLost:0});
});
test('a missing pair, misaligned case, or unchanged prompt cannot support comparison',()=>{
  const {campaign,rows}=fixture(1,'a');
  assert.throws(()=>score(campaign,rows.slice(2)));
  rows[1].variant='wrong';
  assert.throws(()=>score(campaign,rows));
  assert.throws(()=>compare(run(0,'a'),run(0,'a')));
});

test('unexpected actions are visible even for chat or unclear speech, separately from refusals',()=>{
  const {campaign,rows}=fixture(2,'a');
  for(const [i,type] of ['CHAT','CLARIFICATION'].entries()){
    rows[2*i].expectedType=rows[2*i+1].expectedType=type;
  }
  const {summary}=score(campaign,rows);
  assert.equal(summary.unexpectedActions,2);
  assert.equal(summary.refused,1);
  assert.equal(summary.matched,98);
  rows[1].valid=false;
  assert.equal(score(campaign,rows).summary.unexpectedActions,1);
});

test('a single unintended action blocks even with 99 percent matched and all refusals',()=>{
  const {campaign,rows}=fixture(1,'b');
  rows[0].expectedType=rows[1].expectedType='CLARIFICATION';
  assert.equal(score(campaign,rows).summary.gate,false);
});
