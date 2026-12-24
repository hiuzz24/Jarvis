import test from 'node:test';
import assert from 'node:assert/strict';
import {counterSession} from '../../shared/ui/vision-counter.ts';

test('only complete counter markers survive sampling',()=>{
  const pixels=new Uint8ClampedArray(480*300*4);
  assert.equal(counterSession(pixels),null);
  const session='1234567890abcdef'.repeat(2);
  const marker='a5c3'+session+'39da';
  for(let i=0;i<160;i++){
    const color=parseInt(marker[Math.floor(i/4)],16)&(8>>(i%4))?255:0;
    for(const d of [-2,0,2]){
      const k=((29+Math.floor(i/16)*18+d)*480+90+(i%16)*20+d)*4;
      pixels.set([color,color,color,255],k);
    }
  }
  assert.equal(counterSession(pixels),session);
  assert.equal(counterSession(pixels.slice(4)),null);
  pixels[(29*480+90)*4]=100;
  assert.equal(counterSession(pixels),null);
});
