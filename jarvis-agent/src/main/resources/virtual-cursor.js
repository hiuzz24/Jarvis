(element, a) => {
  const key='__nexaCursorV1';
  const reject=reason=>{const old=window[key];if(old){clearTimeout(old.timer);clearInterval(old.guard);old.host.style.display='none';old.host.dataset.state='STALE';}return {visible:false,reason};};
  if(location.href!==a.url || !document.title.startsWith(a.query+' - ') || !element?.isConnected) return reject('TARGET_CHANGED');
  const privateSurface=[...document.querySelectorAll('input[type=password],[role=dialog][aria-modal=true]')].some(e=>e.getBoundingClientRect().width>0 && getComputedStyle(e).visibility!=='hidden');
  if(privateSurface){const old=window[key];if(old){old.host.style.display='none';old.host.dataset.state='PRIVATE';}return {visible:false,reason:'PRIVATE_OR_DIALOG'};}
  let s=window[key];
  if(s?.stopped)return {visible:false,reason:'OWNER_STOPPED'};
  if(!s){
    const host=document.createElement('div');host.id='nexa-virtual-cursor';host.setAttribute('role','presentation');
    host.style.cssText='position:fixed;inset:0;pointer-events:none;z-index:2147483647;contain:layout style;';
    const shadow=host.attachShadow({mode:'closed'}),style=document.createElement('style');
    style.textContent=`:host{--ink:#38d9c2;--bg:#232323ed;--muted:#c6c6c6;--fg:#fafafa;font:12px/1.4 "Segoe UI",sans-serif;color:var(--fg)}
      *{box-sizing:border-box;pointer-events:none}.target{position:fixed;border:2px solid var(--ink);border-radius:10px;background:transparent;box-shadow:0 0 0 1px #0005;transition:all 160ms ease-out}
      .pointer{position:fixed;left:0;top:0;width:28px;height:32px;filter:drop-shadow(0 1px 2px #000b);transition:transform 180ms cubic-bezier(.2,.8,.2,1)}
      .halo{position:absolute;left:-12px;top:-12px;width:28px;height:28px;border:1px solid var(--ink);border-radius:50%;opacity:0}
      svg{position:relative;width:27px;height:31px;overflow:visible}.annotation-arrow{position:fixed;inset:0;width:100%;height:100%;overflow:visible}.pill{position:fixed;display:flex;align-items:center;gap:9px;padding:9px 11px 9px 14px;max-width:calc(100vw - 16px);background:var(--bg);border:1px solid #ffffff30;border-radius:18px;box-shadow:0 3px 12px #0003;backdrop-filter:blur(18px);transition:left 180ms ease-out,top 180ms ease-out}
      .brand{font-size:9px;font-weight:800;letter-spacing:1px;color:var(--ink)}.label{font-size:13px;font-weight:500;max-width:320px;overflow-wrap:anywhere;white-space:normal}.mode{font-size:10px;color:var(--muted);white-space:nowrap;border-left:1px solid #ffffff30;padding-left:8px}
      button{pointer-events:auto;cursor:pointer;border:0;border-radius:50%;background:#fafafa;color:#242424;flex:0 0 24px;width:24px;height:24px;margin:0;font:12px "Segoe UI"}button:hover{background:#f95c6655}button:focus-visible{outline:2px solid var(--ink)}
      .ripple{position:fixed;width:26px;height:26px;margin:-13px;border:2px solid var(--ink);border-radius:50%;opacity:0}.typing{flex:none;white-space:nowrap;background:#ffffff0b;border:1px solid var(--ink);border-radius:4px;padding:1px 4px;color:var(--ink);font-weight:700;font-size:10px}
      @media(prefers-reduced-motion:reduce){.pointer,.target,.pill{transition:none!important}}`;
    const target=document.createElement('div');target.className='target';
    const pointer=document.createElement('div');pointer.className='pointer';
    const halo=document.createElement('div');halo.className='halo';pointer.append(halo);
    const svg=document.createElementNS('http://www.w3.org/2000/svg','svg');svg.setAttribute('viewBox','0 0 23 29');
    const path=document.createElementNS(svg.namespaceURI,'path');path.setAttribute('d','M4 3 Q1 2 2 7 L7 26 Q8 30 11 27 L16 19 L24 16 Q28 14 24 12 Z');path.setAttribute('fill','#252525');path.setAttribute('stroke','#fafafa');path.setAttribute('stroke-width','2.1');path.setAttribute('stroke-linejoin','round');svg.append(path);pointer.append(svg);
    const arrow=document.createElementNS(svg.namespaceURI,'svg');arrow.classList.add('annotation-arrow');const arrowPath=document.createElementNS(svg.namespaceURI,'path');arrowPath.setAttribute('fill','none');arrowPath.setAttribute('stroke','var(--ink)');arrowPath.setAttribute('stroke-width','3');arrowPath.setAttribute('stroke-linecap','round');arrowPath.setAttribute('stroke-linejoin','round');arrow.append(arrowPath);
    const typing=document.createElement('span');typing.className='typing';typing.setAttribute('aria-hidden','true');
    const pill=document.createElement('div');pill.className='pill';
    const brand=document.createElement('span');brand.className='brand';brand.textContent='NEXA';
    const label=document.createElement('span');label.className='label';
    const mode=document.createElement('span');mode.className='mode';mode.textContent='Nền';
    const stop=document.createElement('button');stop.textContent='■';stop.title='Dừng NEXA';stop.setAttribute('aria-label','Dừng NEXA');
    const ripple=document.createElement('div');ripple.className='ripple';
    pill.append(brand,label,typing,mode,stop);shadow.append(style,target,arrow,pointer,ripple,pill);document.documentElement.append(host);
    s={host,target,arrow,arrowPath,pointer,halo,typing,pill,brand,label,mode,ripple,stopped:false,generation:0};
    stop.addEventListener('pointerdown',e=>{e.stopPropagation();e.preventDefault();s.stopped=true;clearTimeout(s.timer);clearInterval(s.guard);host.dataset.state='STOPPED';host.style.display='none';console.debug('NEXA_CURSOR_OWNER_STOP');});
    document.addEventListener('pointerdown',e=>{if(e.isTrusted&&!e.composedPath().includes(host)&&host.style.display!=='none'){s.stopped=true;host.dataset.state='PAUSED';host.style.display='none';console.debug('NEXA_CURSOR_OWNER_STOP');}},true);
    Object.defineProperty(window,key,{value:s,configurable:false});
  }
  const search=!!element.closest('.find-widget');
  const anchor=a.kind==='edit'&&!search ? element.closest('.monaco-editor') : search ? (element.closest('.monaco-inputbox') || element) : element;
  if(!anchor?.isConnected)return reject('SURFACE_MISSING');
  const groundedBox=anchor.getBoundingClientRect(),groundedViewport={width:innerWidth,height:innerHeight};
  let box=groundedBox;
  if(a.kind==='edit'&&!search){const line=anchor.querySelector('.view-lines .view-line > span');const r=line?.getBoundingClientRect();if(r&&r.height>0){const l=Math.max(box.left,r.left-8),t=Math.max(box.top,r.top-5);box={left:l,top:t,right:Math.min(box.right,l+Math.max(180,r.width+16)),bottom:Math.min(box.bottom,t+Math.max(30,r.height+10)),width:Math.max(180,r.width+16),height:Math.max(30,r.height+10)};}}
  if(box.width<4||box.height<4||box.right<0||box.bottom<0||box.left>=innerWidth||box.top>=innerHeight||document.hidden)return reject('SURFACE_HIDDEN');
  const left=Math.max(2,box.left),top=Math.max(2,box.top),right=Math.min(innerWidth-2,box.right),bottom=Math.min(innerHeight-2,box.bottom);
  if(right-left<4||bottom-top<4)return reject('SURFACE_CLIPPED');
  const hitAt=()=>document.elementsFromPoint(Math.min(right-1,left+Math.min(30,(right-left)/2)),Math.min(bottom-1,top+Math.min(20,(bottom-top)/2))).find(e=>e!==s.host);const hit=hitAt();
  if(!hit||!(anchor===hit||anchor.contains(hit))){clearTimeout(s.timer);clearInterval(s.guard);s.host.style.display='none';s.host.dataset.state='STALE';return {visible:false,reason:'TARGET_OCCLUDED'};}
  const x=a.kind==='edit'?Math.min(right-5,left+12):(left+right)/2,y=a.kind==='edit'?Math.min(bottom-5,top+12):(top+bottom)/2;
  s.host.style.display='block';s.host.dataset.state=a.state;s.host.dataset.action=a.action;s.host.dataset.kind=a.kind;s.host.dataset.target=a.name;
  s.host.dataset.rect=JSON.stringify({left,top,width:right-left,height:bottom-top});s.host.dataset.point=JSON.stringify({x,y});
  s.host.dataset.style=a.style||'box';s.target.style.display=a.style==='arrow'||a.style==='callout'||a.style==='comment'?'none':'block';s.pointer.style.display='block';s.arrow.style.display=a.style==='arrow'?'block':'none';s.mode.textContent=a.action==='guide'?'Hướng dẫn':'Chạy nền';
  const palette={cyan:'#22d3ee',emerald:'#38d9c2',amber:'#f59e0b',rose:'#fb7185'};
  s.host.style.setProperty('--ink',a.state==='BLOCKED'?'#fb7185':a.state==='VERIFIED'?'#69e6b1':(palette[a.color]||'#38d9c2'));
  Object.assign(s.target.style,{left:left+'px',top:top+'px',width:right-left+'px',height:bottom-top+'px'});
  s.pointer.style.transform=`translate(${x}px,${y}px)`;s.typing.style.display=a.action==='type'||a.action==='hotkey'||a.action==='ctrl+f'||a.action==='escape'?'block':'none';s.typing.textContent=a.action==='ctrl+f'?'Ctrl+F':a.action==='escape'?'Esc':a.action==='hotkey'?'Ctrl+A':'Aa';
  s.target.style.borderRadius=a.style==='circle'?'50%':'';
  if(a.style==='underline'){s.target.style.top=(bottom-3)+'px';s.target.style.height='3px';}
  s.label.textContent=a.label;
  const comment=a.style==='comment'||a.style==='callout';
  s.pill.style.alignItems=comment?'flex-start':'center';
  s.pill.style.borderRadius=comment?'14px':'22px';
  s.pill.style.borderColor=comment?'var(--ink)':'#ffffff30';
  s.label.style.lineHeight=comment?'1.55':'1.35';
  s.mode.style.display=comment||innerWidth<440?'none':'';
  s.pill.style.maxWidth=Math.min(410,innerWidth-16)+'px';
  s.brand.style.display=innerWidth<310?'none':'';
  s.arrow.style.display=a.style==='arrow'||comment?'block':'none';
  // Measure the actual wrapped callout; clamp both edges at every viewport size.
  Object.assign(s.pill.style,{left:'8px',top:'8px'});
  const pr=s.pill.getBoundingClientRect(),px=Math.max(8,Math.min(innerWidth-pr.width-8,x+30));
  const below=Math.max(bottom+14,y+40),above=top-pr.height-16;
  const fitsBelow=below+pr.height+8<=innerHeight;
  const py=fitsBelow?below:Math.max(8,above);
  if(pr.width>innerWidth-15||pr.height>innerHeight-15||(!fitsBelow&&above<8)){
    s.host.style.display='none';
    return {visible:false,reason:'SURFACE_CLIPPED'};
  }
  Object.assign(s.pill.style,{left:px+'px',top:py+'px'});
  if(comment){
    const ax=Math.min(px+pr.width-14,Math.max(px+14,x)),ay=fitsBelow?py:py+pr.height;
    const ty=fitsBelow?bottom:top;
    s.arrowPath.setAttribute('d',`M${ax} ${ay} Q${ax} ${ty} ${x} ${ty}`);
  }else if(a.style==='arrow'){const ax=Math.max(8,Math.min(innerWidth-8,x+68)),ay=Math.max(8,y-50);s.arrowPath.setAttribute('d',`M${ax} ${ay} Q${x+35} ${ay} ${x} ${y} M${x+2} ${y-12} L${x} ${y} L${x+13} ${y-3}`);}
  if(a.state==='ACTING'&&a.action==='click'&&!matchMedia('(prefers-reduced-motion:reduce)').matches){Object.assign(s.ripple.style,{left:x+'px',top:y+'px'});s.ripple.animate([{opacity:.9,transform:'scale(.4)'},{opacity:0,transform:'scale(2.3)'}],{duration:520});}
  if(a.state==='ACTING'&&a.action==='type'&&!matchMedia('(prefers-reduced-motion:reduce)').matches)s.halo.animate([{opacity:.2},{opacity:.85},{opacity:.2}],{duration:700,iterations:2});
  clearTimeout(s.timer);clearInterval(s.guard);const generation=++s.generation;
  s.timer=setTimeout(()=>{if(s.generation===generation){s.host.style.display='none';s.host.dataset.state='EXPIRED';clearInterval(s.guard);}},a.ttlMs);
  s.guard=setInterval(()=>{const r=anchor.getBoundingClientRect();const moved=['left','top','width','height'].some(k=>Math.abs(r[k]-groundedBox[k])>2)||innerWidth!==groundedViewport.width||innerHeight!==groundedViewport.height;const hit=hitAt();if(moved||!hit||!(anchor===hit||anchor.contains(hit))||!element.isConnected||!document.title.startsWith(a.query+' - ')||location.href!==a.url||document.hidden||[...document.querySelectorAll('input[type=password],[role=dialog][aria-modal=true]')].some(e=>e.getBoundingClientRect().width>0&&getComputedStyle(e).visibility!=='hidden')){s.host.style.display='none';s.host.dataset.state='STALE';clearInterval(s.guard);}},150);
  return {visible:s.host.getBoundingClientRect().width>0,state:a.state,surface:'APP_BOUND',anchor:a.kind==='edit'?'EDITOR_CONTAINER':'TAB',rect:{left,top,width:right-left,height:bottom-top}};
}