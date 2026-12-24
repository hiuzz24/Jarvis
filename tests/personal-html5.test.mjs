import test from 'node:test';
import assert from 'node:assert/strict';
import {pageAction} from '../scripts/nexa-browser/page.mjs';

test('selected HTML5 player only, no ambiguous, encrypted, hidden or unrelated PiP targets',async()=>{
  const url='https://example.org/player';
  const v={currentTime:12,duration:30,controls:true,readyState:4,currentSrc:'blob:example',
    classList:{contains:()=>false},isConnected:true,pause(){this.paused=true},
    checkVisibility:()=>true,closest:()=>null,getBoundingClientRect:()=>({width:320,height:180,right:320,bottom:180,left:0,top:0}),
    async requestPictureInPicture(){document.pictureInPictureElement=this}};
  let players=[v];
  Object.assign(globalThis,{location:new URL(url),innerWidth:800,innerHeight:600,
    document:{visibilityState:'visible',querySelectorAll:k=>k==='video'?players:[],pictureInPictureEnabled:true}});
  const run=async a=>(await pageAction(a,'',url,Date.now()+1200)).state;
  assert.equal(await run('pause'),'verified');assert.equal(v.paused,true);
  assert.equal(await run('seek_back'),'verified');assert.equal(v.currentTime,2);
  assert.equal(await run('resume'),'missing');
  v.textTracks=[{kind:'subtitles',mode:'disabled'}];
  assert.equal(await run('captions'),'verified');assert.equal(v.textTracks[0].mode,'showing');
  v.textTracks.push({kind:'captions',mode:'disabled'});
  assert.equal(await run('captions'),'ambiguous');
  players=[v,v];assert.equal(await run('seek_back'),'ambiguous');players=[v];
  v.mediaKeys={};assert.equal(await run('seek_back'),'unavailable');v.mediaKeys=null;
  v.checkVisibility=()=>false;assert.equal(await run('seek_back'),'unavailable');
  assert.equal(v.currentTime,2);v.checkVisibility=()=>true;
  document.pictureInPictureElement={};assert.equal(await run('pip'),'unavailable');
  document.pictureInPictureElement=null;assert.equal(await run('pip'),'verified');
  document.visibilityState='hidden';assert.equal(await run('pause'),'changed');
});
