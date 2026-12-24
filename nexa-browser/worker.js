import {controller,mediaChoice} from './tabs.mjs';
import {rpc} from './wire.mjs';
import {vault} from './pair.mjs';
import {createOwnership,ownershipTestProfile,safePrimitiveOrigin} from './ownership.mjs';
import {PRIMITIVE_TOOLS,runPrimitive} from './dom.mjs';

const panel=chrome.runtime.getURL('panel.html');
import {autoTarget,sameTarget,ownedTarget} from './target.mjs';
const video=new Set(['pause','resume','seek_forward_30','seek_back_30','seek_forward','seek_back','fullscreen','captions','speed_up','speed_down','pip','next_video','louder','quieter','channel','video_title','playlist_item']);
const errors=new Set(['missing','ambiguous','denied','changed','unavailable']);
let active,selected,approval,started=false;
let status='offline';

function update(value){
  status=value;
  chrome.action.setBadgeText({text:({online:'ON',offline:'…',paused:'II',unpaired:''})[value]});
  chrome.action.setBadgeBackgroundColor({color:value==='online'?'#187358':'#87591f'});
}
async function target(action,approved,chosenAmongMany=false,ownership){
  if(ownership)return ownedTarget(chrome,action,ownership,approved,chosenAmongMany);
  const options=await autoTarget(chrome,action,true,ownership);
  if(Array.isArray(options)){
    if(approved)return options.length>1&&!chosenAmongMany?undefined:options.find(t=>sameTarget(t,approved));
    if(options.length>1)return options;
    if(options.length)return options[0];
    if(action==='resume')throw Error('missing');
  }else if(options)return options;
  const {chosen}=await chrome.storage.session.get('chosen');
  if(!chosen)return;
  const tab=await chrome.tabs.get(chosen.id).catch(()=>null);
  if(tab?.url && chosen.digest===await digest(tab.url))return tab;
}
async function digest(url){
  return Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(url)))).join('.');
}
chrome.tabs.onRemoved.addListener(async id=>{
  const {videoTabs=[],domTab}=await chrome.storage.session.get(['videoTabs','domTab']);
  if(videoTabs.some(v=>v.id===id))await chrome.storage.session.set({videoTabs:videoTabs.filter(v=>v.id!==id)});
  if(domTab?.tabId===id)await chrome.storage.session.remove('domTab');
});
chrome.action.onClicked.addListener(async tab=>{
  if(tab.incognito)return;
  approval?.finish(false);
  selected=null;
  await chrome.storage.session.remove('chosen');
  if(tab.id && tab.url?.startsWith('https://')){
    // Bind local inspection to the selected document, even on same-URL reload.
    const frames=await chrome.scripting.executeScript({
      target:{tabId:tab.id,frameIds:[0]},func:expected=>location.href===expected,args:[tab.url]
    }).catch(()=>[]);
    const documentId=frames.length===1 && frames[0].frameId===0 && frames[0].result ? frames[0].documentId : null;
    if(documentId)await chrome.storage.session.set({chosen:{id:tab.id,windowId:tab.windowId,
      session:crypto.randomUUID(),documentId,digest:await digest(tab.url),host:new URL(tab.url).hostname}});
  }
  await chrome.windows.create({type:'popup',width:440,height:590,url:panel});
});

function ask(description,choices=[]){
  const url=panel+'#'+crypto.randomUUID();
  return new Promise(resolve=>{
    const timer=setTimeout(()=>finish(false),8000);
    let port;
    function finish(yes,choice){
      if(approval?.url!==url)return;
      clearTimeout(timer);
      approval=null;
      resolve(yes?{port,choice}:null);
      if(!yes)port?.disconnect();
    }
    approval={url,finish,attach(p){
      if(port)return;
      port=p;
      p.onDisconnect.addListener(()=>finish(false));
      p.onMessage.addListener(m=>{
        const index=m?.choice;
        finish(choices.length?Number.isInteger(index)&&index>=0&&index<choices.length:m===true,index);
      });
      p.postMessage({description,choices});
    }};
    chrome.windows.create({type:'popup',width:430,height:380,url}).catch(()=>finish(false));
  });
}
chrome.runtime.onConnect.addListener(p=>{
  if(p.name==='confirm'&&approval && p.sender.id===chrome.runtime.id && p.sender.url===approval.url)
    approval.attach(p);
  else p.disconnect();
});

// The Agent only dispatches authorized jobs. Never infer consent for a new action.
const immediate=new Set([
  'focus_playing','focus_playing_youtube','focus','pause','resume',
  'seek_forward','seek_back','seek_forward_30','seek_back_30','fullscreen',
  'captions','speed_up','speed_down','pip','next_video',
  'louder','quieter','mute','unmute','scroll_up',
  'scroll_down','result_index','result_title','result_channel','result_random',
  'video_title','playlist_item','channel','new_tab','pin',
  'unpin','navigate'
]);
async function execute(session,job,call){
  if(!session.ownership)return executeOnce(session,job,call,{});
  session.jobs??=new Map();
  const signature=JSON.stringify(Object.entries(job.args||{}).sort(([a],[b])=>a.localeCompare(b)));
  const previous=session.jobs.get(job.id);
  if(previous||session.jobs.size>=128){
    const {until}=await call({kind:'ready',id:job.id});
    if(active!==session||!Number.isSafeInteger(until)||Date.now()>until)return;
    const state=previous?.signature===signature?previous.state:'denied';
    await call({kind:'result',id:job.id,state:state||'unavailable'});
    return;
  }
  const receipt={signature,state:'unavailable'};
  session.jobs.set(job.id,receipt);
  return executeOnce(session,job,call,receipt);
}
async function executeOnce(session,job,call,receipt){
  if(['browser_snapshot','browser_click','browser_type','browser_scroll','browser_media'].includes(job.args?._tool)){
    let result;
    try{
      if(job.args.browser!==session.family)throw Error('denied');
      const {until}=await call({kind:'ready',id:job.id});
      if(active!==session||!Number.isSafeInteger(until)||Date.now()>until)return;
      session.domOwnership??=createOwnership(chrome,{family:session.family,profileSessionId:'dom-'+session.family});
      const {domTab}=await chrome.storage.session.get('domTab');
      result=await runPrimitive(chrome,session.domOwnership,domTab,job.args,until);
    }catch(e){result={state:errors.has(e.message)?e.message:'unavailable'};}
    if(active!==session)return;
    receipt.state=result.state;
    const payload={kind:'result',id:job.id,state:result.state};
    if(result.data)payload.data=result.data;
    if(Number.isSafeInteger(result.tabId))payload.tabId=result.tabId;
    await call(payload);
    return;
  }
  let command,port,refusal,choice,chosenAmongMany=false,skipPrompt=false;
  try{
    if(job.args.browser!==session.family)throw Error('denied');
    const prepare=session.prepare??=controller(chrome,()=>selected,session.ownership);
    const args={...job.args,requestId:job.id};
    selected=await target(job.args.action,undefined,false,session.ownership);
    if(active!==session)return;
    if(Array.isArray(selected)){
      const options=selected;
      const preview=await controller(chrome,()=>options[0],session.ownership)(args,session.family);
      const answer=await ask(preview.description.split(' · ').slice(0,2).join(' · '),options.map(mediaChoice));
      port=answer?.port;
      if(port){
        chosenAmongMany=true;
        selected=options[answer.choice];
        command=await prepare(args,session.family);
      }
    }else{
      command=await prepare(args,session.family);
      if(active!==session)return;
      skipPrompt=immediate.has(job.args.action) && (command.choices===undefined ||
        (Array.isArray(command.choices) && command.choices.length===0));
      if(!skipPrompt){
        const answer=await ask(command.description,command.choices);
        port=answer?.port;
        choice=answer?.choice;
      }
    }
    if(!skipPrompt&&!port)refusal='denied';
  }catch(e){refusal=errors.has(e.message)?e.message:'missing';}
  try{
    if(active!==session)return;
    const {until}=await call({kind:'ready',id:job.id});
    if(active!==session||!Number.isSafeInteger(until)||Date.now()>until)return;
    if(!refusal && video.has(job.args.action)){
      try{
        const current=await target(job.args.action,selected?.mediaKey?selected:null,chosenAmongMany,session.ownership);
        if(!sameTarget(current,selected))refusal='changed';
      }catch{refusal='changed';}
    }
    if(active!==session)return;
    let result;
    try{result=refusal?{state:refusal}:await command.run(until,choice);}
    catch(e){result={state:errors.has(e.message)?e.message:'unavailable'};}
    if(active!==session)return;
    if(port){
      try{port.postMessage(result);}catch{ /* The user closed the result window. */ }
    }
    receipt.state=result.state;
    await call({kind:'result',id:job.id,state:result.state});
  }finally{port?.disconnect();}
}
async function run(session){
  const call=body=>rpc(session.key,session.family,body,fetch,session.cancel.signal,session.agentPort??17863);
  let delay=1000;
  while(active===session){
    try{
      await call({kind:'probe'});
      if(!session.ownership){
        const profile=await ownershipTestProfile(chrome);
        if(profile){session.ownership=createOwnership(chrome,{family:session.family,...profile});session.prepare=null;}
      }
      if(active!==session)return;
      update('online');
      delay=1000;
      while(active===session){
        const job=await call({kind:'poll'});
        if(active!==session)return;
        if(job.id)await execute(session,job,call);
      }
    }catch{
      if(active!==session)return;
      session.ownership?.dispose();
      session.ownership=null;
      session.domOwnership?.dispose();
      session.domOwnership=null;
      session.prepare=null;
      selected=null;
      update('offline');
      await new Promise(resolve=>setTimeout(resolve,delay));
      delay=Math.min(delay*2,12000);
    }
  }
}
async function reset(){
  const old=active;
  active=null;
  old?.cancel.abort();
  old?.ownership?.dispose();
  old?.domOwnership?.dispose();
  approval?.finish(false);
  selected=null;
  if(old)await rpc(old.key,old.family,{kind:'disconnect'},fetch,AbortSignal.timeout(1100),old.agentPort??17863).catch(()=>null);
  const record=await vault();
  if(!record?.enabled){update(record?'paused':'unpaired');return;}
  active={...record,cancel:new AbortController()};
  update('offline');
  void run(active);
}
let changes=Promise.resolve();
function start(refresh=false){
  if(started&&!refresh)return changes;
  started=true;
  changes=changes.then(reset).catch(()=>{started=false;update('offline');});
  return changes;
}
chrome.runtime.onMessage.addListener((m,s,reply)=>{
  if(s.id!==chrome.runtime.id||s.url!==panel)return;
  if(m==='status'){reply(status);return;}
  if(m==='refresh'){start(true).then(()=>reply(status));return true;}
  if(m?.kind==='dom_status'){
    chrome.storage.session.get('domTab').then(({domTab})=>{
      reply({bound:Boolean(domTab&&domTab.tabId===m.tabId),origin:domTab?.origin||null});
    });
    return true;
  }
  if(m?.kind==='grant_dom_tab'){
    (async()=>{
      const origin=safePrimitiveOrigin(m.origin);
      if(!origin||!Number.isSafeInteger(m.tabId)||!Number.isSafeInteger(m.windowId))return false;
      const tab=await chrome.tabs.get(m.tabId).catch(()=>null);
      if(!tab||tab.incognito||tab.windowId!==m.windowId||!tab.url?.startsWith(origin))return false;
      await chrome.storage.session.set({domTab:{tabId:m.tabId,windowId:m.windowId,origin}});
      if(active){
        active.domOwnership??=createOwnership(chrome,{family:active.family,profileSessionId:'dom-'+active.family});
        await active.domOwnership.grant(tab,{rights:['dom'],origins:[origin]}).catch(()=>null);
      }
      return true;
    })().then(reply);
    return true;
  }
  if(m?.kind==='revoke_dom_tab'){
    (async()=>{
      await chrome.storage.session.remove('domTab');
      active?.domOwnership?.clear('revoked');
      if(active)active.domOwnership=null;
      return true;
    })().then(reply);
    return true;
  }
});
chrome.runtime.onSuspend?.addListener(()=>active?.ownership?.clear('suspend'));
chrome.storage.onChanged.addListener((changes,area)=>{if(area==='local'&&changes.tabOwnershipTestProfile)start(true);});
chrome.runtime.onStartup.addListener(()=>start());
chrome.runtime.onInstalled.addListener(()=>start());
chrome.alarms.onAlarm.addListener(a=>{if(a.name==='resume')start();});
chrome.alarms.get('resume').then(alarm=>{
  if(!alarm)return chrome.alarms.create('resume',{periodInMinutes:0.5});
});
start();
