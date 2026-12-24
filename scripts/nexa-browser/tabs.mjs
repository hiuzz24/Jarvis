import {localNavigation} from './sites.mjs';
import {resultCommand} from './results.mjs';
import {pageAction} from './page.mjs';
import {safeNavigationUrl} from './ownership.mjs';

export const commands = ["list","audible","new_tab","restore","back","forward","reload","scroll_up","scroll_down","read","summarize","translate_vi","translate_en","pause","resume","seek_forward","seek_back","fullscreen","captions","speed_up","speed_down","pip","next_video","louder","quieter","focus","close","pin","unpin","mute","unmute","find","link","channel","video_title","playlist_item","focus_playing","focus_playing_youtube","known_site","open_history","open_downloads","open_bookmarks","open_settings","restore_last","result_index","result_title","result_channel","result_random","seek_forward_30","seek_back_30"];
const named = new Set(['focus','close','pin','unpin','mute','unmute']);
const needsText = new Set(["focus","close","pin","unpin","mute","unmute","find","link","channel","video_title","playlist_item","known_site","result_index","result_title","result_channel"]);
const htmlTab = t=>Number.isInteger(t?.id) && !t.incognito && !t.pendingUrl && /^https:\/\//.test(t.url);
const norm=s=>s.trim().normalize('NFC').toLowerCase().replace(/\s+/g,' ');
const label=t=>(t.title||'').replace(/(?:https?:\/\/|bearer\s+|(?:token|password|secret|api[_-]?key)\s*[:=]|sk-)\S+|[\w-]{32,}|\S+@\S+/gi,'…').replace(/[\p{Cc}\p{Cf}]/gu,' ').slice(0,60);
function restorable(url){
  const u=new URL(url);
  if(u.username || u.password)return null;
  if(u.origin==='https://www.youtube.com' && u.pathname==='/watch'){
    const v=u.searchParams.get('v');
    return /^[-\w]{11}$/.test(v||'')?u.origin+'/watch?v='+v:null;
  }
  return u.search || u.hash ? null : u.href;
}
const labels={
  seek_forward_30:'Tua tới 30 giây',seek_back_30:'Tua lùi 30 giây',
  focus_playing:'Chuyển tới tab đang phát tiếng',focus_playing_youtube:'Chuyển tới tab YouTube đang phát tiếng',
  list:'Danh sách tab',audible:'Tab đang phát tiếng',new_tab:'Mở tab mới',restore:'Mở lại tab vừa đóng',
  back:'Quay lại',forward:'Tiến tới',reload:'Tải lại',scroll_up:'Cuộn lên',scroll_down:'Cuộn xuống',
  read:'Đọc tại máy',summarize:'Tóm tắt tại máy',translate_vi:'Dịch sang tiếng Việt',translate_en:'Dịch sang tiếng Anh',
  pause:'Tạm dừng',resume:'Phát tiếp',seek_forward:'Tua tới 10 giây',seek_back:'Lùi 10 giây',
  fullscreen:'Bật/tắt toàn màn hình',captions:'Bật/tắt phụ đề',speed_up:'Tăng tốc',speed_down:'Giảm tốc',
  pip:'Bật/tắt hình trong hình',next_video:'Video tiếp theo',louder:'Tăng âm lượng',quieter:'Giảm âm lượng',
  focus:'Chuyển đến tab',close:'Đóng tab',pin:'Ghim tab',unpin:'Bỏ ghim tab',mute:'Tắt tiếng tab',unmute:'Bật tiếng tab',
  find:'Tìm trên trang',link:'Mở liên kết',channel:'Mở kênh',video_title:'Mở video',playlist_item:'Mở mục trong danh sách phát'
};
export function mediaChoice(t){return new URL(t.url).hostname+' · '+label(t);}
function fail(state){throw new Error(state);}

async function playingCommand(api,action,family,ownership){
  const allowed=()=>api.permissions.contains({permissions:['tabs']});
  const youtube=action==='focus_playing_youtube';
  const eligible=t=>{
    if(!htmlTab(t)||!t.audible||t.mutedInfo?.muted||t.discarded)return false;
    const u=new URL(t.url);
    return !u.username&&!u.password&&(!youtube||(!u.port&&['www.youtube.com','youtube.com','music.youtube.com','m.youtube.com'].includes(u.hostname)));
  };
  const matches=async()=>{
    if(!await allowed())fail('denied');
    return (ownership?await ownership.candidates('media'):await api.tabs.query({windowType:'normal',audible:true})).filter(eligible);
  };
  const rows=(await matches()).map(t=>({...t}));
  if(!rows.length)fail('missing');
  if(rows.length>20)fail('ambiguous');
  const display=t=>new URL(t.url).hostname+' · '+label(t);
  const choices=rows.length>1?rows.map(display):[];
  const same=(a,b)=>a&&b&&a.id===b.id&&a.windowId===b.windowId&&a.url===b.url&&a.title===b.title;
  return {description:[family,labels[action],choices.length?'Chọn một tab':display(rows[0])].join(' · '),choices,
    async run(until,choice){
      if(choices.length&&(!Number.isInteger(choice)||!rows[choice]))fail('denied');
      const t=rows[choices.length?choice:0];
      const current=await matches();
      if(!Number.isSafeInteger(until)||Date.now()>until||(!choices.length&&current.length!==1)||
         !current.some(row=>same(row,t)))fail('changed');
      await api.tabs.update(t.id,{active:true});
      const active=await api.tabs.get(t.id);
      if(!same(active,t)||!eligible(active)||!active.active||!await allowed()||Date.now()>until)fail('changed');
      await api.windows.update(t.windowId,{focused:true});
      const win=await api.windows.get(t.windowId);
      const after=await api.tabs.get(t.id);
      if(!same(after,t)||!eligible(after)||!after.active||!win.focused||Date.now()>until)fail('unavailable');
      return {state:'verified'};
    }};
}

export function controller(api, selected, ownership) {
  let closed=null;
  return async function prepare({action,query,url,allowCreate,requestId},family) {
    // Internal Agent transport only: absent ownership keeps the new flow disabled.
    if(action==='navigate'){
      if(!ownership||family!==ownership.family||query||!safeNavigationUrl(url)||
        ![undefined,false,true,'true','false'].includes(allowCreate))fail('denied');
      const navigationTarget=selected()||undefined;
      let execution;
      return {description:family+' · YouTube · Điều hướng trong tab được cấp quyền',async run(until){
        execution??=ownership.navigate(url,{until,allowCreate:allowCreate===true||allowCreate==='true',requestId,target:navigationTarget});
        await execution;
        return {state:'sent'};
      }};
    }
    if(!commands.includes(action) || needsText.has(action)!==Boolean(query?.trim()) || (query?.length||0)>100)fail('denied');
    if(action==='restore_last')action='restore';
    if(action.startsWith('open_')||action==='known_site')return localNavigation(api,family,action,query,ownership);
    if(action.startsWith('result_'))return resultCommand(api,family,action,query,ownership);
    if(action==='focus_playing'||action==='focus_playing_youtube')return playingCommand(api,action,family,ownership);
    const tabs=api.tabs;
    const listing=['list','audible'].includes(action);
    const simple=['new_tab','restore'].includes(action);
    const all=listing||named.has(action);
    if(all && !await api.permissions.contains({permissions:['tabs']}))fail('denied');
    const candidates=all?(ownership?await ownership.candidates('media'):await tabs.query({windowType:'normal'})).filter(htmlTab):[];
    const targets=named.has(action)?candidates.filter(t=>norm(t.title||'').includes(norm(query))):[];
    if(targets.length>1)fail('ambiguous');
    const tab=all?targets[0]:simple?null:selected();
    if(!listing&&!simple&&!htmlTab(tab))fail('missing');
    const target=tab&&{...tab};
    if(ownership&&target)await ownership.validate(target,'media');
    const fresh=async()=>{
      const now=ownership?await ownership.validate(target,'media'):await tabs.get(target.id);
      if(!htmlTab(now) || now.windowId!==target.windowId || now.url!==target.url ||
        (all ? now.title!==target.title : (!now.active&&!(target.mediaKey&&target.documentId&&['pause','resume','seek_forward','seek_back','seek_forward_30','seek_back_30','speed_up','speed_down','louder','quieter','captions'].includes(action))) || selected()?.id!==now.id || selected()?.url!==now.url))fail('changed');
      return now;
    };
    if(target)await fresh();
    const verifyTime=until=>{if(Date.now()>until)fail('changed');};
    return {description:[family,labels[action],query,target&&new URL(target.url).hostname,target&&label(target)].filter(Boolean).join(' · '),
      async run(until){
        verifyTime(until);
        if(all){
          if(!await api.permissions.contains({permissions:['tabs']}))fail('denied');
          const current=(ownership?await ownership.candidates('media'):await tabs.query({windowType:'normal'})).filter(htmlTab);
          verifyTime(until);
          if(named.has(action)){
            const matches=current.filter(t=>norm(t.title||'').includes(norm(query)));
            if(matches.length>1)fail('ambiguous');
            if(matches[0]?.id!==target.id)fail('changed');
          }
          if(listing)return {state:'local',text:current.filter(t=>action==='list'||t.audible).map(label).join('\n')||'Không có tab phù hợp.'};
        }
        if(simple){
          if(action==='restore'&&(!closed||closed.expires<Date.now()))fail('missing');
          if(ownership&&action==='restore')fail('denied');
          await tabs.create(action==='restore'?{url:closed.url}:{});
          if(action==='restore')closed=null;
          return {state:'sent'};
        }
        const t=await fresh();
        verifyTime(until);
        switch(action){
          case 'focus':{
            const verifyActive=async()=>{
              if(!await api.permissions.contains({permissions:['tabs']}))fail('denied');
              if(!(await fresh()).active)fail('unavailable');
              verifyTime(until);
            };
            await tabs.update(t.id,{active:true});
            await verifyActive();
            await api.windows.update(t.windowId,{focused:true});
            if(!(await api.windows.get(t.windowId)).focused)fail('unavailable');
            await verifyActive();
            return {state:'verified'};
          }
          case 'close':
            await tabs.remove(t.id);
            const url=restorable(t.url);
            closed=url?{url,expires:Date.now()+300000}:null;break;
          case 'mute':case 'unmute':await tabs.update(t.id,{muted:action==='mute'});break;
          case 'pin':case 'unpin':await tabs.update(t.id,{pinned:action==='pin'});break;
          case 'reload':await tabs.reload(t.id);break;
          case 'back':await tabs.goBack(t.id);break;
          case 'forward':await tabs.goForward(t.id);break;
          default:{
            const [reply]=await api.scripting.executeScript({target:target.documentId?{tabId:t.id,documentIds:[target.documentId]}:{tabId:t.id,frameIds:[0]},
              func:pageAction,args:[action,query||'',t.url,until,target.mediaKey||null]});
            if(reply?.result?.state==='verified'){
              await fresh();
              verifyTime(until);
            }
            return reply?.result||{state:'unavailable'};
          }
        }
        if(['mute','unmute','pin','unpin'].includes(action)){
          const current=await tabs.get(t.id);
          if(!htmlTab(current)||current.windowId!==t.windowId||current.url!==t.url)fail('changed');
          const verified=
            action==='pin'||action==='unpin'?current.pinned===(action==='pin'):current.mutedInfo?.muted===(action==='mute');
          verifyTime(until);
          if(!verified)fail('unavailable');
          return {state:'verified'};
        }
        return {state:'sent'};
      }
    };
  };
}
