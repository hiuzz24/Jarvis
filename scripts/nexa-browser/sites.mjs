const pages=new Map([['open_history','history'],['open_bookmarks','bookmarks'],['open_downloads','downloads'],['open_settings','settings']]);
const hosts=new Map([['brave','brave'],['chrome','chrome'],['edge','edge']]);
const fail=s=>{throw Error(s)};
const safe=(url,existing=false)=>{
  try{
    const u=new URL(url);
    return u.protocol==='https:'&&!u.port&&!u.username&&!u.password&&(existing||(!u.search&&!u.hash))&&
      !/(?:localhost|\.local$|\.internal$|^\d+\.|^\[)/i.test(u.hostname)&&
      !/(?:token|password|secret|reset|logout|auth|[\w-]{30})/i.test(u.pathname)?u:null;
  }catch{return null;}
};
const normalize=s=>s.normalize('NFC').toLowerCase().trim().replace(/\s+/g,' ');
const permission=(api,key)=>api.permissions.contains({permissions:[key]});
const timely=until=>{if(!Number.isSafeInteger(until)||Date.now()>until)fail('changed')};
export async function rememberOrigin(api,chosen){
  if(!chosen)return false;
  const tab=await api.tabs.get(chosen.id);
  const url=safe(tab?.url);
  if(!url||!tab.active||tab.pendingUrl||tab.incognito||url.hostname!==chosen.host)return false;
  const {origins=[]}=await api.storage.local.get('origins');
  await api.storage.local.set({origins:[...new Set([url.origin,...origins])].slice(0,40)});
  return true;
}
async function lookup(api,query,ownership){
  const needle=normalize(query);
  if(needle.length<2||/[\\/@?#:]/.test(needle))fail('denied');
  for(const source of ['tabs','saved']){
    if(source!=='saved'&&!await permission(api,source))continue;
    const rows=source==='tabs'?(ownership?await ownership.candidates('navigate'):await api.tabs.query({windowType:'normal'})):
      (await api.storage.local.get('origins')).origins?.map(url=>({url}))||[];
    const out=new Map();
    for(const row of rows){
      if(row.incognito||row.pendingUrl||row.discarded)continue;
      const u=safe(row.url,source==='tabs');
      if(!u||![u.hostname,row.title||''].some(x=>normalize(x).includes(needle)))continue;
      const id=source==='tabs'?row.id:null;
      out.set(id??u.href,{source,id,url:u.href,windowId:row.windowId,label:u.hostname+(source==='tabs'?' · tab '+(out.size+1):'')});
    }
    if(out.size>16)fail('ambiguous');
    if(out.size)return [...out.values()];
  }
  fail('missing');
}
export async function localNavigation(api,family,action,query,ownership){
  if(!hosts.has(family))fail('denied');
  if(pages.has(action)){
    const url=hosts.get(family)+'://'+pages.get(action)+'/';
    return {description:family+' · Mở '+url+' (chỉ giao diện)',async run(until){
      timely(until);
      const tab=await api.tabs.create({url});
      if(!tab?.id)fail('unavailable');
      return {state:'sent'};
    }};
  }
  const items=await lookup(api,query,ownership);
  const choices=items.length===1?[]:items.map(x=>x.label);
  return {description:family+' · '+items[0].source+' · '+(choices.length?'Chọn địa chỉ':items[0].label),choices,
    async run(until,index){
      if(choices.length&&!Number.isInteger(index))fail('denied');
      const selected=items[choices.length?index:0];
      const now=await lookup(api,query,ownership);
      if(!selected||(!choices.length&&now.length!==1)||!now.some(r=>r.id===selected.id&&r.url===selected.url&&r.source===selected.source&&r.windowId===selected.windowId))fail('changed');
      timely(until);
      if(selected.id===null){
        if(ownership)await ownership.navigate(selected.url,{until,allowCreate:true});
        else await api.tabs.create({url:selected.url});return {state:'sent'};
      }
      if(ownership){const owned=(await ownership.candidates('navigate')).find(t=>t.id===selected.id&&t.windowId===selected.windowId&&t.url===selected.url);if(!owned)fail('changed');await ownership.validate(owned,'navigate');}
      await api.tabs.update(selected.id,{active:true});timely(until);
      await api.windows.update(selected.windowId,{focused:true});
      const t=await api.tabs.get(selected.id);
      if(t.pendingUrl||t.incognito||!t.active||t.windowId!==selected.windowId||t.url!==selected.url||!(await api.windows.get(t.windowId)).focused)fail('changed');
      return {state:'verified'};
    }};
}
