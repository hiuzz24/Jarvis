import {mediaContextFor} from './media-context.mjs';
const watch='https://www.youtube.com/*';
const common=new Set(['pause','resume','seek_forward_30','seek_back_30','seek_forward','seek_back','fullscreen','captions','speed_up','speed_down','pip','louder','quieter']);
const youtubeOnly=new Set(['next_video','channel','video_title','playlist_item']);
async function matchesPage(tab,v){
  if(!tab?.url?.startsWith('https://')||tab.incognito||tab.pendingUrl||tab.id!==v.id)return false;
  const u=new URL(tab.url);
  if(u.hostname!==v.host||u.port||u.username||u.password)return false;
  const digest=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(tab.url)))).join('.');
  return digest===v.digest;
}
export async function rememberVideo(api,chosen,enable){
  const {videoTabs=[],chosen:current}=await api.storage.session.get(['videoTabs','chosen']);
  const kept=videoTabs.filter(v=>v.id!==chosen.id);
  if(enable){
    if(kept.length>=8||current?.id!==chosen.id||current.digest!==chosen.digest)return false;
    const tab=await api.tabs.get(chosen.id).catch(()=>null);
    if(!tab?.active||!await matchesPage(tab,chosen))return false;
    kept.push({id:chosen.id,digest:chosen.digest,host:chosen.host});
  }
  await api.storage.session.set({videoTabs:kept});
  return true;
}

// Runs only in the isolated top frame. No page title, media address or text leaves this probe.
export function probeVideo(expected,background=false){
  if(location.href!==expected||(!background&&document.visibilityState!=='visible')||location.protocol!=='https:')return null;
  const yt=location.hostname==='www.youtube.com';
  if(yt&&location.pathname!=='/watch')return null;
  const list=document.querySelectorAll(yt?'#movie_player video.html5-main-video':'video');
  if(list.length!==1)return list.length?{ambiguous:true}:null;
  const v=list[0];
  if(v.mediaKeys||!v.currentSrc||v.readyState<2||v.ended||(!yt&&!v.controls&&!v.closest('.video-js,.plyr,.shaka-video-container'))||
      v.closest('[hidden],[aria-hidden=true],[inert],.ad-showing,[data-ad],.adsbygoogle,.vjs-ad-playing')||
      !v.checkVisibility?.({opacityProperty:true,visibilityProperty:true}))return null;
  const r=v.getBoundingClientRect();
  if(r.width<120||r.height<68||r.right<=0||r.bottom<=0||r.left>=innerWidth||r.top>=innerHeight)return null;
  const map=globalThis.__nexaMediaKeys??=new WeakMap();
  if(map.get(v)?.src!==v.currentSrc)map.set(v,{key:crypto.randomUUID(),src:v.currentSrc});
  return {key:map.get(v).key,playing:!v.paused,resumable:v.paused&&v.currentTime>0};
}
export function sameTarget(a,b){
  return !!a&&!!b&&['id','url','windowId','documentId','mediaKey'].every(k=>a[k]===b[k]);
}
export async function autoTarget(api,action,all=false,ownership){
  const background=['pause','resume','seek_forward','seek_back','seek_forward_30','seek_back_30','speed_up','speed_down','louder','quieter','captions'].includes(action);
  if(!common.has(action)&&!youtubeOnly.has(action))return;
  const youtube=await api.permissions.contains({origins:[watch]});
  const {videoTabs=[]}=await api.storage.session.get('videoTabs');
  const matches=[];
  if(ownership){
    for(const t of await ownership.candidates('media')){
      if((background||t.active)&&!t.discarded&&(common.has(action)||t.url.startsWith('https://www.youtube.com/')))matches.push(t);
    }
  }else if(youtube){
    for(const t of await api.tabs.query({windowType:'normal',...background?{}:{active:true},url:watch})){
      if((background||t.active)&&!t.incognito&&!t.pendingUrl&&!t.discarded&&t.url?.startsWith('https://www.youtube.com/'))matches.push(t);
    }
  }
  if(!ownership&&common.has(action)){
    for(const v of videoTabs){
      const t=await api.tabs.get(v.id).catch(()=>null);
      if(t&&(t.active||background)&&!t.discarded&&v.host!=='www.youtube.com'&&await matchesPage(t,v))matches.push(t);
    }
  }
  if(!ownership&&background){
    const {chosen}=await api.storage.session.get('chosen');
    if(chosen&&!matches.some(t=>t.id===chosen.id)){
      const t=await api.tabs.get(chosen.id).catch(()=>null);
      if(t?.active&&!t.discarded&&await matchesPage(t,chosen))matches.push(t);
    }
  }
  if(matches.length>8)throw Error('ambiguous');
  if(['channel','video_title','playlist_item'].includes(action)){
    if(matches.length>1)throw Error('ambiguous');
    return matches[0];
  }
  const targets=(await Promise.all(matches.map(async tab=>{
    const [r]=await api.scripting.executeScript({target:{tabId:tab.id,frameIds:[0]},func:probeVideo,args:[tab.url,background]});
    if(r?.result?.ambiguous)throw Error('ambiguous');
    if(!tab.active && action!=='resume' && !r?.result?.playing)return;
    if(!r?.documentId||!r.result?.key||(action==='resume'&&!r.result.resumable))return;
    if(ownership){await ownership.validate(tab,'media');if(r.documentId!==tab.documentId)throw Error('changed');}
    return {...tab,documentId:r.documentId,mediaKey:r.result.key,playing:r.result.playing};
  }))).filter(Boolean);
  const playing=targets.filter(t=>t.playing);
  const context=ownership?mediaContextFor(ownership):null;
  const known=context?.known();
  const preferred=known&&targets.find(t=>t.id===known.id&&t.windowId===known.windowId&&t.documentId===known.documentId&&t.url===known.url);
  const pool=preferred?[preferred]:playing.length?playing:targets;
  if(context&&pool.length===1){const tab=pool[0],u=new URL(tab.url);if(u.origin==='https://www.youtube.com'&&u.pathname==='/watch')context.playing(tab,u.searchParams.get('v'),tab.mediaKey);}
  if(all)return pool;
  if(pool.length>1)throw Error('ambiguous');
  return pool[0];
}

// Gated dispatch never uses an owned tab as a substitute for absent media evidence.
export async function ownedTarget(api,action,ownership,approved,chosenAmongMany=false){
  if(action==='navigate'){
    const candidates=await ownership.candidates('navigate');
    return candidates.length>1?candidates:candidates[0];
  }
  if(common.has(action)||youtubeOnly.has(action)){
    const options=await autoTarget(api,action,true,ownership);
    if(approved)return options.length>1&&!chosenAmongMany?undefined:options.find(t=>sameTarget(t,approved));
    if(options.length>1)return options;
    if(options.length)return options[0];
    if(action==='resume')throw Error('missing');
    return;
  }
  if(action.startsWith('result_'))return;
  const {chosen}=await api.storage.session.get('chosen');
  if(!chosen?.documentId)return;
  const tab=(await ownership.candidates('media')).find(t=>t.id===chosen.id&&t.windowId===chosen.windowId&&t.documentId===chosen.documentId);
  if(tab&&await matchesPage(tab,chosen))return tab;
}
