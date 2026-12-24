import test from 'node:test';
import assert from 'node:assert/strict';
import {comparePixels, gridRegion, stableRegion} from '../../shared/ui/vision-difference.ts';

test('grid crops stay inside the chosen cell even at fractional boundaries',()=>{
  for(let i=0;i<9;i++){
    const {x,y,width,height}=gridRegion(320,200,i);
    const col=i%3,row=Math.floor(i/3);
    assert.ok(x>=320*col/3 && x+width<=320*(col+1)/3);
    assert.ok(y>=200*row/3 && y+height<=200*(row+1)/3);
    assert.ok(width>=105 && height>=65);
  }
  assert.throws(()=>gridRegion(200,200,9),RangeError);
});

test('automatic capture ignores flicker and scales the settled region back into the frame',()=>{
  const frame=()=>({width:400,height:200,data:new Uint8ClampedArray(400*200*4)} as ImageData);
  const base=frame(),now=frame();
  now.data[0]=255;
  assert.equal(stableRegion(base,now,now,1600,800),null);
  now.data[0]=0;
  for(let y=12;y<32;y++)for(let x=30;x<70;x++)now.data[(y*400+x)*4]=255;
  assert.equal(stableRegion(base,base,now,1600,800),null);
  assert.deepEqual(stableRegion(base,now,now,1600,800),{x:104,y:32,width:192,height:112});
});
test('difference bounds include both extremes and ignore small codec noise',()=>{
  const image=()=>({width:100,height:70,data:new Uint8ClampedArray(100*70*4)} as ImageData);
  const a=image(),b=image();
  b.data[0]=23;
  assert.equal(comparePixels(a,b).bounds,null);
  b.data[4*(20*100+31)]=24;
  b.data[b.data.length-2]=255;
  assert.deepEqual(comparePixels(a,b).bounds,{x:31,y:20,width:69,height:50});
  assert.throws(()=>comparePixels(a,{...b,width:99} as ImageData),RangeError);
});