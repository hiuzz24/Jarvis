import assert from 'node:assert/strict';
import test from 'node:test';
import { pendingApprovalId,approvalVisibleArguments,describeApprovalIntent } from '../chat/approval-dock-model.ts';
import { fullNoteText,reduceOverlayScene,EMPTY_OVERLAY_SCENE } from '../skydive/skydive-model.ts';
import { notePreview } from '../skydive/overlay-lifecycle.ts';
test('request UUID cannot substitute approval UUID and terminal records cannot decide',()=>{
 const req={id:'request-uuid',status:'PENDING_APPROVAL',toolCode:'uia_snapshot',approval:{id:'approval-uuid',status:'PENDING'}};
 assert.equal(pendingApprovalId(req),'approval-uuid');
 assert.equal(pendingApprovalId({...req,status:'DENIED'}),null);
 assert.equal(pendingApprovalId({...req,approval:{id:'approval-uuid',status:'DENIED'}}),null);
 assert.equal(pendingApprovalId({...req,approval:null}),null);
});
test('approval identifies read-only observation and shows meaningful arguments',()=>{
 const intent=describeApprovalIntent({id:'r',status:'PENDING_APPROVAL',toolCode:'uia_snapshot',arguments:{app:'WindowsTerminal'}});
 assert.ok(intent.includes('Đọc'));assert.ok(intent.includes('không bấm hay gõ'));assert.ok(intent.includes('WindowsTerminal'));
 const shown=approvalVisibleArguments({action:'type',text:'synthetic',permit_id:'secret-permit',payload_ref:'secret-payload'});
 assert.ok(shown.includes('synthetic'));assert.ok(!shown.includes('secret-'));
});
test('full code and JSON survive overlay scene, details and copy source',()=>{
 const text='Đây là hàm.\n\n```python\ndef la_so_chan(n):\n    return n % 2 == 0\n```\nVí dụ: {"n":2}';
 assert.equal(fullNoteText(text),text);
 const scene=reduceOverlayScene(EMPTY_OVERLAY_SCENE,{type:'SHOW_NOTE',note:{id:'reply-code',x:0,y:0,text,theme:'light'}});
 assert.equal(scene.notes[0].text,text);assert.equal(notePreview(text).hasDetails,true);
 assert.ok(!notePreview(text).summary.includes('return n'));
});
