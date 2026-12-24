import test from 'node:test';
import assert from 'node:assert/strict';
import {recovery,recoveryGuide} from '../../shared/recovery.ts';
test('suggest recovery only for unresolved UI failures, never for denials or success',()=>{
  const hint=(code:string,errorCode:string,state='FAILED')=>recovery({state,steps:[{state:'FAILED',code,errorCode}]});
  assert.match(hint('video_control','TAB_NOT_FOUND'),/tiện ích/);
  assert.match(hint('personal_tab','CONTENT_NOT_READY'),/cửa sổ/);
  assert.equal(hint('personal_tab','ACCESS_DENIED'),'');
  assert.equal(hint('personal_tab','TAB_NOT_FOUND','SUCCEEDED'),'');
  assert.equal(hint('file_control','WINDOW_NOT_FOUND'),'');
});
test('partial recovery uses failed step, never stale browser or private text',()=>{
 const task={state:'PARTIALLY_SUCCEEDED',steps:[
   {state:'SUCCEEDED',code:'browser_open_in',arguments:{browser:'chrome'},errorCode:null},
   {state:'FAILED',code:'personal_tab',arguments:{browser:'brave',action:'resume',query:'private'},errorCode:'TAB_NOT_FOUND'}
 ]};
 const hint=recoveryGuide(task)!;
 assert.equal(hint.browser,'Brave');
 assert.equal(hint.preset,'video');
 assert.match(hint.message,/1 bước/);
 assert.doesNotMatch(JSON.stringify(hint),/private|Chrome/);
 task.steps[1].arguments.browser='unknown';
 assert.equal(recoveryGuide(task)?.browser,null);
 task.steps.push({state:'DENIED',code:'personal_tab',arguments:{browser:'edge'},errorCode:'ACCESS_DENIED'});
 assert.equal(recoveryGuide(task),null);
});
test('connection and ambiguity stay local without suggesting a screenshot',()=>{
 for(const errorCode of ['TAB_LIMIT','BROWSER_UNAVAILABLE']){
   const guide=recoveryGuide({state:'FAILED',steps:[{code:'personal_tab',state:'FAILED',errorCode}]});
   assert.ok(guide);assert.equal(guide.preset,null);
 }
});
