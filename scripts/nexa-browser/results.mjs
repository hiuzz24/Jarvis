import {mediaContextFor} from './media-context.mjs';
const fail=s=>{throw Error(s)};
const yt='https://www.youtube.com';
export function readVideos(expected){
  if(location.href!==expected||location.origin!=='https://www.youtube.com'||location.pathname!=='/results')return [];
  const ids=new Set(),result=[];
  const text=s=>(s||'').normalize('NFC').replace(/[\p{Cc}\p{Cf}]/gu,' ').replace(/\s+/g,' ').trim().slice(0,160);
  for(const item of document.querySelectorAll('ytd-search ytd-video-renderer')){
    if(item.closest('[hidden],[inert],ytd-ad-slot-renderer,ytd-promoted-video-renderer,ytd-reel-shelf-renderer')||
      !item.checkVisibility?.({opacityProperty:true,visibilityProperty:true}))continue;
    const link=item.querySelector('a#video-title[href]');
    if(!link?.getClientRects().length)continue;
    const url=new URL(link.href);
    const id=url.searchParams.get('v');
    if(url.origin!==location.origin||url.pathname!=='/watch'||!/^[-\w]{11}$/.test(id||'')||ids.has(id))continue;
    const title=text(link.title||link.innerText);
    if(!title)continue;
    ids.add(id);
    result.push({id,title,channel:text(item.querySelector('ytd-channel-name a')?.innerText)});
    if(result.length===30)break;
  }
  return result;
}
export function chooseVideos(rows,action,query,random=()=>crypto.getRandomValues(new Uint32Array(1))[0]/4294967296){
  if(!rows.length)fail('missing');
  if(action==='result_random')return [rows[Math.floor(random()*rows.length)]];
  if(action==='result_index'){
    if(!/^([1-9]|[12][0-9]|30)$/.test(query)||!rows[+query-1])fail('missing');
    return [rows[+query-1]];
  }
  const norm=s=>s.normalize('NFC').trim().replace(/\s+/g,' ').toLowerCase();
  const q=norm(query);
  const hits=rows.filter(r=>{
    if(action==='result_channel')return norm(r.channel)===q;
    if(action!=='result_title'||!q)return false;
    const title=norm(r.title);
    for(let start=title.indexOf(q);start>=0;start=title.indexOf(q,start+1)){
      if(/^\d/.test(q)&&/\d/.test(title[start-1]||''))continue;
      if(/\d$/.test(q)&&/\d/.test(title[start+q.length]||''))continue;
      return true;
    }
    return false;
  });
  if(!hits.length)fail('missing');
  return hits;
}
export async function playingEvidence(id){
  const matches=()=>location.origin==='https://www.youtube.com'&&location.pathname==='/watch'&&new URL(location.href).searchParams.get('v')===id;
  const player=document.querySelector('#movie_player');
  const v=player?.querySelector('video.html5-main-video');
  const valid=()=>matches()&&v?.isConnected&&!v.paused&&!v.ended&&v.readyState>=2&&!player.classList.contains('ad-showing');
  if(!valid())return false;
  const before=v.currentTime;
  await new Promise(resolve=>setTimeout(resolve,380));
  return valid()&&v.currentTime-before>.12;
}
// A watch-page follow-up uses only the locally retained verified list and current video.
export function currentVideoEvidence(expected,id){
  if(location.href!==expected||location.origin!=='https://www.youtube.com'||location.pathname!=='/watch'||new URL(location.href).searchParams.get('v')!==id)return false;
  const player=document.querySelector('#movie_player'),videos=player?.querySelectorAll('video.html5-main-video');
  return videos?.length===1&&videos[0].isConnected&&!player.classList.contains('ad-showing');
}
export async function resultCommand(api,family,action,query,ownership){
  if(ownership)return ownedResultCommand(api,family,action,query,ownership);
  const access=()=>api.permissions.contains({origins:[yt+'/*']});
  async function snapshot(){
    if(!await access())fail('denied');
    const list=(await api.tabs.query({windowType:'normal',url:yt+'/results*'})).filter(t=>
      !t.incognito&&!t.pendingUrl&&!t.discarded&&t.url?.startsWith(yt+'/results?')&&new URL(t.url).searchParams.get('search_query'));
    const active=list.filter(t=>t.active);
    const pool=active.length?active:list;
    if(pool.length!==1)fail(pool.length?'ambiguous':'missing');
    const tab=pool[0];
    const [resp]=await api.scripting.executeScript({target:{tabId:tab.id,frameIds:[0]},func:readVideos,args:[tab.url]});
    if(!resp?.documentId||!resp.result?.length)fail('missing');
    return {id:tab.id,windowId:tab.windowId,url:tab.url,doc:resp.documentId,rows:resp.result};
  }
  const source=await snapshot(),hits=chooseVideos(source.rows,action,query);
  const display=r=>[r.title,r.channel].join(' · ').replace(/(?:https?:|bearer|token|password|secret|sk-)\S*|\S+@\S+|[\w-]{28,}/gi,'…').slice(0,110);
  return {description:family+' · YouTube · '+(hits.length>1?'Chọn video để phát':display(hits[0])),
    choices:hits.length>1?hits.map(display):[],
    async run(until,index){
      if(hits.length>1&&(!Number.isInteger(index)||!hits[index]))fail('denied');
      const item=hits.length===1?hits[0]:hits[index];
      if(JSON.stringify(source)!==JSON.stringify(await snapshot())||Date.now()>until)fail('changed');
      const url=yt+'/watch?v='+item.id;
      const tab=await api.tabs.create({url,windowId:source.windowId,active:true});
      // Authorization deadline covers opening only. Read back for up to four seconds without further mutation.
      const readUntil=Date.now()+4000;
      for(let i=0;i<12&&Date.now()+500<readUntil;i++){
        await new Promise(r=>setTimeout(r,220));
        const current=await api.tabs.get(tab.id);
        if(!current?.active||current.incognito||!await access())fail('changed');
        if(current.pendingUrl||current.status==='loading')continue;
        if(current.url!==url)fail('changed');
        const [reply]=await api.scripting.executeScript({target:{tabId:tab.id,frameIds:[0]},func:playingEvidence,args:[item.id]});
        if(reply?.result&&Date.now()<readUntil)return {state:'verified'};
      }
      return {state:'sent'};
    }};
}

async function ownedResultCommand(api,family,action,query,ownership){
  if(!['result_index','result_title','result_channel','result_random'].includes(action))fail('denied');
  if(ownership.family && ownership.family!==family)fail('denied');
  const context=mediaContextFor(ownership);
  const access=async()=>{
    const allowed=await api.permissions.contains({origins:[yt+'/*']});
    if(!allowed)context.clear();
    return allowed;
  };
  async function snapshot(){
    if(!await access())fail('denied');
    let tab=await ownership.resolve('results');
    if(!tab)fail('missing');
    tab=await ownership.validate(tab,'results');
    const u=new URL(tab.url);
    if(u.origin!==yt||tab.incognito||tab.pendingUrl||tab.discarded)fail('changed');
    let rows,queryText;
    if(u.pathname==='/results'){
      queryText=u.searchParams.get('search_query');
      context.search(tab,queryText);
      const [reply]=await api.scripting.executeScript({target:{tabId:tab.id,documentIds:[tab.documentId]},func:readVideos,args:[tab.url]});
      if(reply?.documentId!==tab.documentId)fail('changed');
      rows=reply.result;
      context.verify(tab,rows);
    }else if(u.pathname==='/watch'){
      const list=context.list(tab),current=context.current(tab);
      if(!list||!current||current.videoId!==u.searchParams.get('v'))fail('missing');
      const [reply]=await api.scripting.executeScript({target:{tabId:tab.id,documentIds:[tab.documentId]},func:currentVideoEvidence,args:[tab.url,current.videoId]});
      if(reply?.documentId!==tab.documentId||reply.result!==true){context.invalidateTab(tab.id);fail('changed');}
      rows=list.rows;queryText=list.query;
    }else fail('missing');
    await ownership.validate(tab,'results');
    return {tab,query:queryText,rows};
  }
  const source=await snapshot(),hits=chooseVideos(source.rows,action,query);
  const display=r=>[r.title,r.channel].join(' · ').replace(/(?:https?:|bearer|token|password|secret|sk-)\S*|\S+@\S+|[\w-]{28,}/gi,'…').slice(0,110);
  let dispatched=false;
  return {description:family+' · YouTube · '+(hits.length>1?'Chọn video để phát':display(hits[0])),choices:hits.length>1?hits.map(display):[],
    async run(until,index){
      if(dispatched)fail('changed');
      if(hits.length>1&&(!Number.isInteger(index)||!hits[index]))fail('denied');
      if(!Number.isSafeInteger(until)||Date.now()>until)fail('changed');
      if(!context.list(source.tab,source.rows))fail('changed');
      // Consume the callback before the first await so concurrent runs cannot both dispatch.
      dispatched=true;
      const current=await snapshot();
      if(JSON.stringify(source)!==JSON.stringify(current)||Date.now()>until)fail('changed');
      const item=hits.length===1?hits[0]:hits[index],url=yt+'/watch?v='+item.id;
      const observed=context.list(source.tab,source.rows);
      if(!observed)fail('changed');
      await ownership.validate(source.tab,'results');
      const tab=await ownership.navigate(url,{until,allowCreate:false,target:source.tab});
      await ownership.validate(tab,'results');
      context.moved(source.tab,tab,item.id,observed);
      const readUntil=Date.now()+4000;
      for(let i=0;i<12&&Date.now()+500<readUntil;i++){
        await new Promise(r=>setTimeout(r,220));
        if(!await access())fail('denied');
        await ownership.validate(tab,'media');
        const [reply]=await api.scripting.executeScript({target:{tabId:tab.id,documentIds:[tab.documentId]},func:playingEvidence,args:[item.id]});
        if(reply?.documentId!==tab.documentId){context.invalidateTab(tab.id);fail('changed');}
        if(reply.result===true&&Date.now()<readUntil)return {state:'verified'};
      }
      return {state:'sent'};
    }};
}
