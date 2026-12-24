export type Region = { x:number; y:number; width:number; height:number };
export type Difference = { percent:number; zones:number[]; bounds:Region|null };

// Round inward so an adjacent cell's edge never enters the crop.
export function gridRegion(width:number,height:number,index:number):Region {
  if(!Number.isInteger(index)||index<0||index>8)throw new RangeError('cell');
  const col=index%3,row=Math.floor(index/3);
  const x=Math.ceil(width*col/3),y=Math.ceil(height*row/3);
  return {x,y,width:Math.floor(width*(col+1)/3)-x,height:Math.floor(height*(row+1)/3)-y};
}

// Compare only equally sized previews. Ignore small codec noise, discard all pixels after counting.
export function comparePixels(a:ImageData,b:ImageData):Difference {
  if(a.width!==b.width || a.height!==b.height || !a.width || !a.height) throw new RangeError('dimensions');
  const {width,height}=a, areas=Array<number>(9).fill(0), counts=Array<number>(9).fill(0);
  let changed=0,left=width,top=height,right=-1,bottom=-1;
  for(let y=0;y<height;y++){
    for(let x=0;x<width;x++){
      const region=3*Math.floor(y*3/height)+Math.floor(x*3/width);
      areas[region]++;
      const i=(y*width+x)*4;
      if(Math.max(Math.abs(a.data[i]-b.data[i]),Math.abs(a.data[i+1]-b.data[i+1]),
                  Math.abs(a.data[i+2]-b.data[i+2]))>=24){
        left=Math.min(left,x);right=Math.max(right,x);
        top=Math.min(top,y);bottom=Math.max(bottom,y);
        counts[region]++;
        changed++;
      }
    }
  }
  const zones=counts.flatMap((count,i)=>count>0 && count>=areas[i]*0.01?[i]:[]);
  const bounds=changed?{x:left,y:top,width:right-left+1,height:bottom-top+1}:null;
  return {percent:100*changed/(width*height),zones,bounds};
}

// Ignore cursor-sized changes and wait for a stable frame before using the new pixels.
export function stableRegion(base:ImageData,previous:ImageData,current:ImageData,w:number,h:number):Region|null{
  const delta=comparePixels(base,current);
  const box=delta.bounds;
  if(!box || delta.percent<0.4 || box.width<8 || box.height<6 ||
     comparePixels(previous,current).percent>0.1)return null;
  const sx=w/current.width,sy=h/current.height;
  const x=Math.max(0,Math.floor(box.x*sx)-16),y=Math.max(0,Math.floor(box.y*sy)-16);
  const right=Math.min(w,Math.ceil((box.x+box.width)*sx)+16);
  const bottom=Math.min(h,Math.ceil((box.y+box.height)*sy)+16);
  return {x,y,width:right-x,height:bottom-y};
}

export async function comparePreview(source:HTMLCanvasElement,file:File):Promise<Difference>{
  const image=await createImageBitmap(file);
  const other=document.createElement('canvas');
  try{
    const scale=Math.min(1,1600/Math.max(image.width,image.height));
    other.width=Math.max(1,Math.round(image.width*scale));
    other.height=Math.max(1,Math.round(image.height*scale));
    if(other.width!==source.width||other.height!==source.height)throw new RangeError('dimensions');
    const ctx=other.getContext('2d',{alpha:false})!;
    ctx.fillStyle='white';
    ctx.fillRect(0,0,other.width,other.height);
    ctx.drawImage(image,0,0,other.width,other.height);
    return comparePixels(source.getContext('2d')!.getImageData(0,0,source.width,source.height),
        ctx.getImageData(0,0,other.width,other.height));
  }finally{
    image.close();
    other.width=other.height=1;
  }
}
