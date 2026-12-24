import test from 'node:test';
import assert from 'node:assert/strict';
import {pageAction} from '../scripts/nexa-browser/page.mjs';

function fixture(){
  const url='https://www.youtube.com/watch?v=abcdefghijk';
  const v={currentSrc:'blob:test',isConnected:true,currentTime:23,paused:true,duration:45,volume:.5,playbackRate:1};
  const player={classList:{contains:()=>false},querySelectorAll:()=>[v],
    async requestFullscreen(){document.fullscreenElement=this;}};
  globalThis.location=new URL(url);
  globalThis.document={visibilityState:'visible',querySelector:()=>player,fullscreenElement:null};
  return {v,player,run:async action=>(await pageAction(action,'',url,Date.now()+1200)).state};
}
test('seek, speed, volume and fullscreen require readback',async()=>{
  const {run,v}=fixture();
  assert.equal(await run('seek_forward'),'verified');assert.equal(v.currentTime,33);
  assert.equal(await run('speed_down'),'verified');assert.equal(v.playbackRate,.75);
  assert.equal(await run('louder'),'verified');assert.equal(v.volume,.6);
  assert.equal(await run('fullscreen'),'verified');
});
test('no confirmation for clamped, ignored or reverted changes',async()=>{
  const {run,v,player}=fixture();
  v.currentTime=0;v.volume=1;v.playbackRate=2;
  for(const action of ['seek_back','louder','speed_up'])assert.equal(await run(action),'unavailable');
  player.requestFullscreen=async()=>{};
  assert.equal(await run('fullscreen'),'unavailable');
  Object.defineProperty(v,'currentTime',{get:()=>3,set(){}});
  assert.equal(await run('seek_forward'),'unavailable');
  setTimeout(()=>v.playbackRate=2,5);
  assert.equal(await run('speed_down'),'unavailable');
});
test('delayed effect is observed without repeating the write',async()=>{
  const {run,v}=fixture();
  let writes=0,rate=1;
  Object.defineProperty(v,'playbackRate',{get:()=>rate,set:value=>{writes++;setTimeout(()=>rate=value,135)}});
  assert.equal(await run('speed_up'),'verified');
  assert.equal(writes,1);
});
test('a second player appearing during readback invalidates the receipt',async()=>{
  const {run,player,v}=fixture();
  setTimeout(()=>player.querySelectorAll=()=>[v,{}],10);
  assert.equal(await run('louder'),'changed');
});
test('stalled native media requests time out, never replay',async()=>{
  for(const action of ['resume','fullscreen','pip']){
    const {v,player}=fixture();
    let writes=0;
    document.pictureInPictureEnabled=true;
    v.play=v.requestPictureInPicture=player.requestFullscreen=()=>{writes++;return new Promise(()=>{})};
    const result=await Promise.race([
      pageAction(action,'',location.href,Date.now()+200),
      new Promise(resolve=>setTimeout(()=>resolve({state:'hung'}),500))
    ]);
    assert.equal(result.state,'unavailable',action);assert.equal(writes,1);
  }
});
test('stale video cannot produce success',async()=>{
  const {run,v}=fixture();
  setTimeout(()=>v.currentSrc='blob:other',5);
  assert.equal(await run('seek_back'),'changed');
});
