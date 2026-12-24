const fail=state=>{throw Error(state)};
const yt='https://www.youtube.com';
const rights=new Set(['navigate','results','media','dom']);
const time=until=>{if(!Number.isSafeInteger(until)||Date.now()>until)fail('changed')};
export async function ownershipTestProfile(api){
  const {tabOwnershipTestProfile:value}=await api.storage.local.get('tabOwnershipTestProfile');
  return value?.enabled===true&&value.testProfile===true&&typeof value.profileSessionId==='string'&&
    /^[a-zA-Z0-9_-]{8,80}$/.test(value.profileSessionId)?{profileSessionId:value.profileSessionId}:null;
}
// This initial transport deliberately supports only canonical public YouTube navigation.
// No arbitrary URL, credentials, account actions, redirects or extra query fields.
export function safeNavigationUrl(value){
  try{
    if(typeof value!=='string'||value.length>2048||/[\p{Cc}\p{Cf}]/u.test(value))return null;
    const u=new URL(value);
    if(u.origin!==yt||u.username||u.password||u.hash||u.port||u.hostname!=='www.youtube.com')return null;
    const keys=[...u.searchParams.keys()];
    if(u.pathname==='/')return keys.length?null:u;
    if(u.pathname==='/results'&&keys.length===1&&keys[0]==='search_query'){
      const q=u.searchParams.get('search_query');
      return q&&q.length<=500&&!/[\p{Cc}\p{Cf}]/u.test(q)?u:null;
    }
    if(u.pathname==='/watch'&&keys.length===1&&keys[0]==='v'&&/^[-\w]{11}$/.test(u.searchParams.get('v')||''))return u;
    return null;
  }catch{return null;}
}
export function safePrimitiveOrigin(value){
  try{
    if(typeof value!=='string'||value.length>256||/[\p{Cc}\p{Cf}]/u.test(value))return null;
    const u=new URL(value);
    const host=u.hostname.toLowerCase();
    if(u.protocol!=='https:'||u.username||u.password||u.port||u.pathname!=='/'||u.search||u.hash)return null;
    if(!host||!host.includes('.')||host.endsWith('.')||!/^[a-z0-9.-]+$/.test(host))return null;
    if(/^[0-9.]+$/.test(host)||host==='localhost'||/\.(localhost|local|internal|onion|home|lan|test|invalid)$/.test(host))return null;
    return u.origin;
  }catch{return null;}
}
export function safePrimitiveUrl(value){
  try{
    if(typeof value!=='string'||value.length>2048||/[\p{Cc}\p{Cf}]/u.test(value))return null;
    const u=new URL(value);
    if(u.username||u.password||u.port)return null;
    return safePrimitiveOrigin(u.origin)?u:null;
  }catch{return null;}
}
async function digest(url){
  return Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(url))),b=>b.toString(16).padStart(2,'0')).join('');
}
const eligible=t=>Number.isSafeInteger(t?.id)&&Number.isSafeInteger(t?.windowId)&&!t.incognito&&!t.pendingUrl&&!t.discarded&&!!safeNavigationUrl(t.url);
const eligibleDom=(t,origin)=>Number.isSafeInteger(t?.id)&&Number.isSafeInteger(t?.windowId)&&!t.incognito&&!t.pendingUrl&&!t.discarded&&safePrimitiveUrl(t.url)?.origin===origin;
// Called in the isolated top frame, never returning page content.
function sameDocument(expected){return location.href===expected;}

export function createOwnership(api,{family,profileSessionId,sessionId=crypto.randomUUID(),ttlMs=600000}={}){
  if(!['brave','edge','chrome'].includes(family)||!profileSessionId||!Number.isSafeInteger(ttlMs)||ttlMs<1)fail('denied');
  const grants=new Map(),pending=new Map(),requests=new Map(),listeners=new Set();
  let connected=true,revision=0,queue=Promise.resolve();
  const emit=(tabId,reason)=>{for(const fn of listeners){try{fn({tabId,reason});}catch{ /* local observers cannot grant authority */ }}};
  const invalidate=(id,reason='changed')=>{const had=grants.delete(id);pending.delete(id);if(had)emit(id,reason);};
  const originAccess=(origin=yt)=>api.permissions.contains({origins:[origin+'/*']});
  const tabEligible=(tab,origin,dom)=>dom?eligibleDom(tab,origin):eligible(tab);
  async function capture(tab,expectedDocument,origin=yt,dom=false){
    if(!tabEligible(tab,origin,dom))fail('changed');
    const frames=await api.scripting.executeScript({target:expectedDocument?{tabId:tab.id,documentIds:[expectedDocument]}:{tabId:tab.id,frameIds:[0]},func:sameDocument,args:[tab.url]}).catch(()=>[]);
    const r=frames.length===1&&frames[0];
    if(!r||r.frameId!==0||r.result!==true||!r.documentId||(expectedDocument&&r.documentId!==expectedDocument))fail('changed');
    const current=await api.tabs.get(tab.id).catch(()=>null);
    if(!tabEligible(current,origin,dom)||current.windowId!==tab.windowId||current.url!==tab.url)fail('changed');
    return {...current,documentId:r.documentId};
  }
  const bound=(tab,g)=>({...tab,documentId:g.documentId,ownershipRef:g.ref,ownershipOrigin:g.origin,browserFamily:family,profileSessionId,ownershipSessionId:sessionId,urlDigest:g.digest});
  async function grant(tab,{rights:effects=['navigate','results','media'],origins=[yt]}={}){
    const epoch=revision;
    const dom=Array.isArray(effects)&&effects.includes('dom');
    const targetOrigin=Array.isArray(origins)&&origins.length===1?(dom?safePrimitiveOrigin(origins[0]):(origins[0]===yt?yt:null)):null;
    if(!connected||!Array.isArray(effects)||!effects.length||effects.some(x=>!rights.has(x))||!targetOrigin)fail('denied');
    if(!await originAccess(targetOrigin))fail('denied');
    const current=await capture(tab,undefined,targetOrigin,dom);
    const g={ref:crypto.randomUUID(),rights:new Set(effects),origin:targetOrigin,dom,documentId:current.documentId,digest:await digest(current.url),windowId:current.windowId,url:current.url,expires:Date.now()+ttlMs};
    if(!connected||revision!==epoch||!await originAccess(targetOrigin))fail('denied');
    invalidate(current.id,'rebound');grants.set(current.id,g);
    return bound(current,g);
  }
  async function validate(tab,effect){
    const g=grants.get(tab?.id);
    if(!connected||!g||!g.rights.has(effect)||tab.ownershipRef!==g.ref||tab.profileSessionId!==profileSessionId||tab.ownershipSessionId!==sessionId||tab.browserFamily!==family)fail('denied');
    if(Date.now()>g.expires){invalidate(tab.id,'expired');fail('changed');}
    if(!await originAccess(g.origin)){invalidate(tab.id,'permission');fail('denied');}
    try{
      const current=await api.tabs.get(tab.id);
      if(!tabEligible(current,g.origin,g.dom)||current.windowId!==g.windowId||current.url!==g.url||tab.documentId!==g.documentId||await digest(current.url)!==g.digest)fail('changed');
      await capture(current,g.documentId,g.origin,g.dom);
      if(!connected||grants.get(tab.id)!==g||!await originAccess(g.origin))fail('changed');
      return bound(current,g);
    }catch(e){invalidate(tab.id,'changed');throw e;}
  }
  async function candidates(effect){
    const out=[];
    for(const [id,g] of [...grants]){
      const tab=await api.tabs.get(id).catch(()=>null);
      try{out.push(await validate(bound(tab||{id},g),effect));}catch{ /* stale grants are never candidates */ }
    }
    return out;
  }
  async function resolve(effect){
    const list=await candidates(effect);
    if(list.length>1)fail('ambiguous');
    return list[0];
  }
  async function perform(url,{until,allowCreate=false,target}={}){
    time(until);
    if(!connected||!await originAccess())fail('denied');
    let tab=target?await validate(target,'navigate'):await resolve('navigate');
    time(until);
    if(!tab&&!allowCreate)fail('missing');
    const epoch=revision;
    let prior;
    const windowId=tab?.windowId;
    try{
      if(tab){
        prior=grants.get(tab.id);pending.set(tab.id,{url});emit(tab.id,'navigation');
        time(until);
        tab=await api.tabs.update(tab.id,{url,active:true});
      }else{
        tab=await api.tabs.create({url,active:true});
      }
      if(!connected||revision!==epoch)fail('changed');
      if(!Number.isSafeInteger(tab?.id))fail('unavailable');
      if(windowId!==undefined&&tab.windowId!==windowId)fail('changed');
      // One mutation only. Settle/read may finish after the mutation permit deadline.
      const readUntil=Date.now()+4000;
      while(Date.now()<readUntil){
        const current=await api.tabs.get(tab.id).catch(()=>null);
        if(!current||current.incognito||current.windowId!==tab.windowId)fail('changed');
        if(current.url!==url&&!current.pendingUrl)fail('changed');
        if(current.pendingUrl&&current.pendingUrl!==url)fail('changed');
        if(!connected||revision!==epoch||!await originAccess())fail('changed');
        if(!current.pendingUrl&&current.status!=='loading'){
          if(prior&&grants.get(tab.id)!==prior)fail('changed');
          return await grant(current,{rights:prior?[...prior.rights]:undefined});
        }
        await new Promise(r=>setTimeout(r,80));
      }
      fail('unavailable');
    }catch(e){if(tab?.id)invalidate(tab.id,'navigation-failed');throw e;}
    finally{if(tab?.id)pending.delete(tab.id);}
  }
  function navigate(value,options={}){
    const parsed=safeNavigationUrl(value);
    if(!parsed)return Promise.reject(Error('denied'));
    const url=parsed.href;
    const id=options.requestId;
    if(id!==undefined&&(typeof id!=='string'||!id||id.length>120))return Promise.reject(Error('denied'));
    const signature=JSON.stringify([url,options.target?.ownershipRef||null,options.allowCreate===true]);
    if(id&&requests.has(id)){
      const old=requests.get(id);
      return old.signature===signature?old.promise:Promise.reject(Error('denied'));
    }
    if(id&&requests.size>=128)return Promise.reject(Error('denied'));
    // Serialize mutations so simultaneous callbacks cannot both see an empty registry.
    const promise=queue.then(()=>perform(url,options));
    queue=promise.catch(()=>{});
    if(id){
      requests.set(id,{signature,promise});
    }
    return promise;
  }
  const removed=id=>invalidate(id,'closed');
  const moved=id=>invalidate(id,'window-moved');
  const replaced=(added,removedId)=>invalidate(removedId,'replaced');
  const updated=(id,change,tab)=>{
    if(!grants.has(id))return;
    const nav=pending.get(id);
    if(nav){if((change.url&&change.url!==nav.url)||(tab?.pendingUrl&&tab.pendingUrl!==nav.url))invalidate(id,'redirect');return;}
    if(change.url||change.status==='loading'||tab?.windowId!==undefined&&tab.windowId!==grants.get(id).windowId)invalidate(id,'navigation');
  };
  const permissionRemoved=()=>clear('permission');
  function clear(reason='disconnect'){revision++;connected=false;const ids=[...grants.keys()];grants.clear();pending.clear();for(const id of ids)emit(id,reason);emit(null,reason);}
  api.tabs.onRemoved?.addListener(removed);api.tabs.onReplaced?.addListener(replaced);api.tabs.onUpdated?.addListener(updated);api.tabs.onDetached?.addListener(moved);api.tabs.onAttached?.addListener(moved);api.permissions.onRemoved?.addListener(permissionRemoved);
  return {family,profileSessionId,sessionId,grant,validate,candidates,resolve,navigate,clear,
    onInvalidate(fn){listeners.add(fn);return ()=>listeners.delete(fn);},
    dispose(){clear('disposed');api.tabs.onRemoved?.removeListener?.(removed);api.tabs.onReplaced?.removeListener?.(replaced);api.tabs.onUpdated?.removeListener?.(updated);api.tabs.onDetached?.removeListener?.(moved);api.tabs.onAttached?.removeListener?.(moved);api.permissions.onRemoved?.removeListener?.(permissionRemoved);listeners.clear();}};
}
