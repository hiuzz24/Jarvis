// Only identifies a candidate fixture. The Agent must independently verify its native lease.
export function counterSession(rgba:Uint8ClampedArray):string|null {
  if(rgba.length!==480*300*4)return null;
  let hex='',value=0;
  for(let i=0;i<160;i++){
    const x=90+(i%16)*20,y=29+Math.floor(i/16)*18;
    let bit=-1;
    for(const offset of [-2,0,2]){
      const k=((y+offset)*480+x+offset)*4;
      const rgb=rgba.slice(k,k+3);
      const sample=rgb.every(v=>v<48)?0:rgb.every(v=>v>207)?1:-1;
      if(sample<0||rgba[k+3]!==255||(bit!==-1&&bit!==sample))return null;
      bit=sample;
    }
    value=value*2+bit;
    if(i%4===3){hex+=value.toString(16);value=0;}
  }
  return /^a5c3[0-9a-f]{32}39da$/.test(hex)?hex.slice(4,-4):null;
}
