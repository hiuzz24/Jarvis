// Executed in the isolated world of the selected top-level document only.
export async function inspectControls(expected, index, signature, session='') {
  if(location.href!==expected || location.protocol!=='https:' || document.visibilityState!=='visible')return null;
  const selector='button,[role=button],a[href],input[type=search],[role=searchbox],select,[role=listbox],video';
  const found=[];
  for(const el of document.querySelectorAll(selector)){
    if(found.length>=40)break;
    if(el.matches(':disabled,[aria-disabled=true],input:not([type=search])') ||
       el.closest('[data-ad],.adsbygoogle,[rel~=sponsored],[hidden],[inert],[aria-hidden=true],[contenteditable],form:has(input[type=password])') ||
       !el.checkVisibility({opacityProperty:true,visibilityProperty:true}))continue;
    const r=el.getBoundingClientRect();
    if(r.width<8 || r.height<8)continue;
    const episode=el.matches('a[href]:not([download])') && el.origin===location.origin && !el.username && !el.password &&
      el.closest('[itemprop~=episode],[itemtype$="/TVEpisode"],[data-episode],[data-episode-number]');
    const kind=episode?'Tập phim':el.matches('video')?'Video':el.matches('a')?'Liên kết':
      el.matches('input,[role=searchbox]')?'Tìm kiếm':el.matches('select,[role=listbox]')?'Danh sách':'Nút';
    // Never inspect form values, URLs, or the full page body.
    const label=(el.getAttribute('aria-label')||el.getAttribute('title')||
      (el.matches('a,button')?el.innerText:'')||'').replace(/[\p{Cc}\p{Cf}]/gu,' ').replace(/\s+/g,' ').trim();
    const name=/(?:https?:|@|password|token|bearer|secret|mật khẩu|sk-|\d{6}|[\w-]{28})/i.test(label)?'…':label.slice(0,48);
    const x=r.left+r.width/2,y=r.top+r.height/2;
    const zone=x>=0&&y>=0&&x<innerWidth&&y<innerHeight?
      1+Math.floor(y*3/innerHeight)*3+Math.floor(x*3/innerWidth):0;
    const next=el.matches('a[rel~=next][href]:not([download])') && el.origin===location.origin &&
      !el.username&&!el.password&&el.href!==expected;
    const viewport=window.visualViewport;
    const geometry=JSON.stringify([r.left,r.top,r.width,r.height,innerWidth,innerHeight,
      screenX,screenY,outerWidth,outerHeight,devicePixelRatio,scrollX,scrollY,
      viewport?.scale,viewport?.offsetLeft,viewport?.offsetTop,viewport?.width,viewport?.height,
      getComputedStyle(el).zoom,getComputedStyle(document.body).zoom,el.getAttribute('role'),el.type]);
    // Only the local popup receives a normalized box. It is not a desktop coordinate.
    const preview=r.left>=0&&r.top>=0&&r.right<=innerWidth&&r.bottom<=innerHeight
      ? {left:r.left/innerWidth,top:r.top/innerHeight,width:r.width/innerWidth,height:r.height/innerHeight,aspect:innerWidth/innerHeight}
      : null;
    found.push({kind,name,el,zone,next,geometry,preview});
  }
  // Keep element identities and the original page geometry inside the isolated document.
  if(index===null){
    const bindings=globalThis.__nexaControls=[];
    return found.map(({kind,name,zone,next,el,geometry,preview})=>{
      const key=crypto.randomUUID();
      const identity=JSON.stringify([kind,name,zone,next,key]);
      bindings.push({session,identity,element:new WeakRef(el),geometry,kind,name,zone,next,href:el.href,expires:performance.now()+60000});
      return {kind,name,zone,next,key,preview};
    });
  }
  const row=found[index];
  const binding=globalThis.__nexaControls?.[index];
  if(!binding||binding.session!==session||binding.identity!==signature)return null;
  // Consume even if the target is no longer valid. Another attempt requires a fresh scan.
  globalThis.__nexaControls[index]=null;
  if(!row||binding.expires<=performance.now()||binding.element.deref()!==row.el||
     binding.geometry!==row.geometry||binding.href!==row.el.href||
     ['kind','name','zone','next'].some(k=>binding[k]!==row[k])||
     !row.el.isConnected)return null;
  // Never scroll a partially clipped control into a different preview.
  if(row.name && found.some(other=>other!==row && other.kind===row.kind && other.name===row.name))return null;
  if(!row.preview){
    const before=row.el.getBoundingClientRect();
    if(before.right>0 && before.bottom>0 && before.left<innerWidth && before.top<innerHeight)return null;
    row.el.scrollIntoView({block:'center',behavior:'instant'});
  }
  const el=row.el,rect=el.getBoundingClientRect();
  const attributes=()=>JSON.stringify([el.getAttribute('aria-label'),el.getAttribute('title'),el.getAttribute('role'),
    el.matches('a,button')?el.innerText:null,el.type,devicePixelRatio,innerWidth,innerHeight]);
  const prior=attributes();
  const sameTarget=()=>{
    const now=el.getBoundingClientRect();
    if(prior!==attributes()||location.href!==expected||document.visibilityState!=='visible'||binding.href!==el.href||
       !el.isConnected||el.matches(':disabled,[aria-disabled=true]')||
       !el.checkVisibility({opacityProperty:true,visibilityProperty:true})||
       now.left<0||now.top<0||now.right>innerWidth||now.bottom>innerHeight||
       now.width!==rect.width||now.height!==rect.height||now.left!==rect.left||now.top!==rect.top||
       performance.now()>=binding.expires)return false;
    // A viewport hit test alone misses a one-pixel cut by a scrolling ancestor.
    if(el.closest('[aria-disabled=true],[aria-hidden=true],[inert],[hidden],[data-ad],.adsbygoogle,[rel~=sponsored],form:has(input[type=password])'))return false;
    for(let node=el;node;node=node.parentElement){
      const css=getComputedStyle(node);
      if(css.clipPath!=='none'||css.maskImage!=='none'||css.clip!=='auto')return false;
      if(node===el || node===document.documentElement)continue;
      if(css.overflowX==='visible' && css.overflowY==='visible')continue;
      const outer=node.getBoundingClientRect();
      if(css.transform!=='none'||!node.offsetWidth||!node.offsetHeight)return false;
      const sx=outer.width/node.offsetWidth,sy=outer.height/node.offsetHeight;
      const left=outer.left+node.clientLeft*sx,top=outer.top+node.clientTop*sy;
      if(css.overflowX!=='visible' && (now.left<left||now.right>left+node.clientWidth*sx))return false;
      if(css.overflowY!=='visible' && (now.top<top||now.bottom>top+node.clientHeight*sy))return false;
    }
    // Stay inside rounded control corners. Clipping is checked against the full rectangle above.
    for(const x of [0.15,0.5,0.85])for(const y of [0.15,0.5,0.85]){
      const hit=document.elementFromPoint(now.left+now.width*x,now.top+now.height*y);
      if(!hit||!el.contains(hit)||hit.closest('[data-ad],.adsbygoogle,[rel~=sponsored]'))return false;
    }
    return true;
  };
  if(!sameTarget())return null;
  const animations=el.getAnimations();
  const animation=el.animate([{outline:'4px solid #00a4ff',outlineOffset:'3px'},{outline:'4px solid #875de2',outlineOffset:'3px'}],
    {duration:1600,iterations:1});
  let timer,verified=false;
  try{
    const deadline=new Promise(resolve=>{timer=setTimeout(()=>resolve(false),500);});
    const started=await Promise.race([animation.ready.then(()=>true,()=>false),deadline]);
    const style=getComputedStyle(el);
    verified=started&&sameTarget()&&animation.effect?.target===el&&animation.playState==='running'&&
      !animations.includes(animation)&&el.getAnimations().includes(animation)&&
      style.outlineStyle==='solid'&&style.outlineWidth==='4px';
    return verified?true:null;
  }finally{
    clearTimeout(timer);
    if(!verified)animation.cancel();
  }
}

export async function scanSelected(api,chosen,index=null,signature=''){
  if(!Number.isInteger(chosen?.id)||!Number.isInteger(chosen.windowId)||!chosen.session||!chosen.documentId)return null;
  async function currentUrl(){
    const tab=await api.tabs.get(chosen.id);
    if(tab?.id!==chosen.id||tab.windowId!==chosen.windowId||!tab.active||tab.discarded||
       tab.pendingUrl||tab.incognito||!tab.url?.startsWith('https://'))return null;
    const digest=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(tab.url)))).join('.');
    const current=(await api.storage.session.get('chosen')).chosen;
    return digest===chosen.digest&&['id','windowId','digest','session','documentId'].every(k=>current?.[k]===chosen[k])
      ? tab.url : null;
  }
  const url=await currentUrl();
  if(!url)return null;
  const rows=await api.scripting.executeScript({target:{tabId:chosen.id,documentIds:[chosen.documentId]},
    func:inspectControls,args:[url,index,signature,chosen.session]}).catch(()=>[]);
  if(rows.length!==1||rows[0].frameId!==0||rows[0].documentId!==chosen.documentId||await currentUrl()!==url)return null;
  return rows[0].result??null;
}
