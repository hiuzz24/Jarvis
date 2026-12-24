import assert from 'node:assert/strict';
import {test} from 'node:test';
import {ambientLayout,ambientHostLayer,ambientSize} from '../../features/ambient/ambient-model.ts';
test('independent surfaces stay in their host with no overlap at either anchor',()=>{
 for(const w of [320,372,412,440,960])
 for(const h of [176,248,620,720])
 for(const top of [true,false])
 for(const composer of [true,false])
 for(const status of [0,28,80,112]) {
  if(h<status+(composer?56:0)+98)continue;
  const g=ambientLayout(w,h,0,undefined,true,top,composer,false,status);
  assert(g.dockX-26>=0 && g.dockX+26<=w);
  if(status)assert(g.dockX-g.statusWidth/2>=0 && g.dockX+g.statusWidth/2<=w);
  assert(g.y-26>=0 && g.y+26<=h);
  assert(g.statusY>=g.y+26);
  if(composer) {
   assert(g.composerY>=g.statusY+status);
   assert(g.composerY+56<=h);
  } else assert(g.statusY+status<=h);
  assert(g.room>=0);
 }
});
test('a stale offscreen browser anchor is clamped after viewport shrink',()=>{
 const g=ambientLayout(320,480,900,1000,false,false,true,false,28);
 assert(g.y<480 && g.dockX<=320-12-148);
 assert(g.composerY+56<=480-44);
});

test('folded native voice status gets a full card HWND and idle stays small',()=>{
 assert.equal(ambientHostLayer('orb',0),'orb');
 for(const height of [20,74,112]) {
  const layer=ambientHostLayer('orb',height);
  assert.equal(layer,'card');
  const size=ambientSize(layer,height+2);
  assert(size.width>=320);
  assert(size.height>=height+98);
 }
 assert.equal(ambientHostLayer('panel',74),'panel');
});
