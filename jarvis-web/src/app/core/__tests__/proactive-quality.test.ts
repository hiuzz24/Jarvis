import { test } from 'node:test';
import assert from 'node:assert/strict';
import { advisories, Feedback } from '../models/advisories.ts';
import { regression, testCases } from '../models/command-issues.ts';
import type { ToolRequest } from '../models/tool';
import type { CommandIssueGroup } from '../models/command-issues';

const now = Date.UTC(2026,11,13,9);
function receipt(toolCode:string,output:object,offset=0):ToolRequest {
  return {id:String(offset),toolCode,status:'SUCCEEDED',deviceId:'a',
    execution:{finishedAt:new Date(now-offset).toISOString(), output}} as ToolRequest;
}
test('power only on current device with fresh confirmed evidence, no stale warning after charging',()=>{
  const sample = {available:true,charging:false,acConnected:false,percent:19};
  const row=receipt('get_battery_information',sample,30);
  assert.equal(advisories([row],'a',now)[0].key,'battery');
  assert.deepEqual(advisories([row],'b',now),[]);
  assert.deepEqual(advisories([row],'a',now+300000),[]);
  assert.deepEqual(advisories([{...row,status:'DENIED'}],'a',now),[]);
  for(const change of [{acConnected:true},{charging:true},{available:false},{percent:null}]) {
    assert.deepEqual(advisories([row,receipt(row.toolCode,{...sample,...change})],'a',now),[]);
  }
});
test('two separate high readings, no duplicate alerts and less frequent feedback',()=>{
  const load={cpuPercent:95,usedPercent:94};
  const one=receipt('get_system_metrics',load);
  assert.deepEqual(advisories([one,one],'a',now),[]);
  const alerts=advisories([one,receipt(one.toolCode,load,10000)],'a',now);
  assert.deepEqual(alerts.map(a=>a.key),['cpuPercent','usedPercent']);
  const feedback=new Feedback();
  feedback.dismiss(alerts[0],now,true);
  const next={...alerts[0],receipt:'new'};
  assert.equal(feedback.allow(next,now+600001),false);
  assert.equal(feedback.allow(next,now+3600000),true);
  assert.equal(feedback.allow(alerts[0],now+3600000),false);
});
test('hung and running warnings do not leak title and never assume timeout means hung',()=>{
  const row=receipt('list_open_windows',{windows:[{title:'sensitive',hung:true}]});
  const running=receipt('other',{});
  running.status='RUNNING';
  running.execution!.dispatchedAt=new Date(now-120001).toISOString();
  const result=advisories([row,running],'a',now);
  assert.deepEqual(result.map(r=>r.key),['hung','long']);
  assert.ok(!JSON.stringify(result).includes('sensitive'));
});
test('regression signal needs two large enough known cohorts',()=>{
  const prior={prompt:'b'.repeat(64),catalog:'a'.repeat(64),total:10,failed:2,succeeded:8,measured:0,tokens:0,meanMillis:0};
  const recent={...prior,prompt:'c'.repeat(64),failed:3,succeeded:7};
  assert.equal(regression(recent,prior),true);
  assert.equal(regression(prior,recent),false);
  assert.equal(regression({...recent,total:9},prior),false);
  assert.equal(regression({...recent,catalog:'unavailable'},prior),false);
});
test('cases omit transcripts, identifiers and plans even when failure was reported by owner',()=>{
  const group={category:'OWNER_REPORTED',code:'REPORTED',tools:['site_search'],count:4,
    deviceId:'PRIVATE',samples:[{command:'PRIVATE'}],requestIds:['PRIVATE']} as CommandIssueGroup;
  const rows=testCases([group]);
  assert.equal(rows[0].input,null);
  assert.ok(!JSON.stringify(rows).includes('PRIVATE'));
});
