// Runs in an isolated world, only in the top frame of the user-selected document.
export async function pageAction(action,query,url,until,mediaKey=null) {
  const fail=state=>({state});
  const ok={state:'verified'},sent={state:'sent'};
  const background=mediaKey&&['pause','resume','seek_forward','seek_back','seek_forward_30','seek_back_30','speed_up','speed_down','louder','quieter','captions'].includes(action);
  const current=()=>location.href===url && location.protocol==='https:' && (document.visibilityState==='visible'||background);
  if (!current() || Date.now()>until) return fail('changed');
  const wait=ms=>new Promise(resolve=>setTimeout(resolve,ms));
  const local=text=>({state:'local',text});
  if(action==='find') return window.find(query,false,false,true) ? ok : fail('missing');
  if(action==='scroll_up'||action==='scroll_down') {
    const y=scrollY,down=action==='scroll_down';
    window.scrollBy({top:innerHeight*(down?.8:-.8),behavior:'instant'});
    await wait(60);
    if(!current() || Date.now()>until)return fail('changed');
    return (down?scrollY>y:scrollY<y)?ok:fail('unavailable');
  }
  if(['read','summarize','translate_en','translate_vi'].includes(action)) {
    const source=document.querySelector('article,main,[role=main]');
    const text=[...(source||document.body).querySelectorAll('p,h1,h2,li')]
      .filter(n=>n.getClientRects().length && !n.closest('form,[contenteditable],[hidden],[aria-hidden=true]'))
      .slice(0,100).map(n=>n.innerText.trim()).join('\n').trim().slice(0,5000);
    if(!text) return fail('missing');
    if(action==='read') return local(text);
    if(action==='summarize') {
      const lines=text.split(/(?<=[.!?])\s+|\n+/).filter(s=>s.length>=25);
      const words=s=>s.toLowerCase().match(/[\p{L}]{4,}/gu)||[];
      const count=new Map();
      for(const w of words(text)) count.set(w,(count.get(w)||0)+1);
      const ranked=lines.map((s,i)=>({s,i,score:words(s).reduce((sum,w)=>sum+count.get(w),0)/Math.sqrt(s.length)}));
      return local((ranked.sort((a,b)=>b.score-a.score).slice(0,3).sort((a,b)=>a.i-b.i).map(x=>x.s).join('\n')||text).slice(0,900));
    }
    const sourceLanguage=document.documentElement.lang.split('-')[0], targetLanguage=action.slice(-2);
    const opts={sourceLanguage,targetLanguage};
    if(!sourceLanguage || !globalThis.Translator || await Translator.availability(opts)!=='available')return fail('unavailable');
    const translator=await Translator.create(opts);
    try{return local((await translator.translate(text.slice(0,1800))).slice(0,3000));}finally{translator.destroy();}
  }
  const youtube=location.hostname==='www.youtube.com' && location.port==='';
  if(['link','channel','video_title','playlist_item'].includes(action)){
    if(!youtube && action!=='link')return fail('denied');
    const normalize=s=>s.trim().normalize('NFC').toLowerCase().replace(/\s+/g,' ');
    const paths={channel:'a[href^="/@"],a[href^="/channel/"]',video_title:'a#video-title,a#video-title-link',
      playlist_item:'ytd-playlist-panel-video-renderer a#wc-endpoint',link:'a[href]'};
    const urls=new Set();
    for(const a of document.querySelectorAll(paths[action])){
      if(!a.getClientRects().length || a.hasAttribute('download')) continue;
      const name=action==='playlist_item'?a.closest('ytd-playlist-panel-video-renderer')?.querySelector('#index')?.textContent:
        (a.title||a.innerText);
      if(!name || normalize(name)!==normalize(query))continue;
      const dest=new URL(a.href);
      if(dest.origin!==location.origin || dest.username || dest.password)continue;
      if(action==='channel'&&!/^\/(?:@[^/]+|channel\/[a-zA-Z0-9_-]+)\/?$/.test(dest.pathname))continue;
      if(['playlist_item','video_title'].includes(action) && (dest.pathname!=='/watch'||!/^[-\w]{11}$/.test(dest.searchParams.get('v')||'')))continue;
      urls.add(dest.href);
    }
    if(urls.size!==1)return fail(urls.size?'ambiguous':'missing');
    // Show the exact destination locally before navigating. No arbitrary DOM click.
    const [dest]=urls;
    if(!window.confirm('NEXA · Mở liên kết này?\n'+dest))return fail('denied');
    if(!current()||Date.now()>until+3500)return fail('changed');
    location.assign(dest);return sent;
  }
  const generic=!youtube;
  if(generic && !(action==='resume'&&mediaKey) && (!['captions','pause','seek_forward_30','seek_back_30','seek_forward','seek_back','speed_up','speed_down','quieter','louder','pip','fullscreen'].includes(action)
      || location.hostname.includes('youtube.') || !document.querySelectorAll))return fail('missing');
  if(youtube && (location.pathname!=='/watch' || !/^[-\w]{11}$/.test(new URL(url).searchParams.get('v')||'')))return fail('missing');
  const container=youtube?document.querySelector('#movie_player'):document;
  const videos=container?.querySelectorAll(generic?'video':'video.html5-main-video');
  if(videos?.length!==1)return fail(videos?.length?'ambiguous':'missing');
  const player=generic?videos[0]:container;
  if(mediaKey){
    const bound=globalThis.__nexaMediaKeys?.get(videos[0]);
    if(document.visibilityState!=='visible' && action!=='resume' && videos[0].paused)return fail('changed');
    if(bound?.key!==mediaKey||bound.src!==videos[0].currentSrc)return fail('changed');
  }
  if(player.classList.contains('ad-showing'))return fail('missing');
  if(generic){
    const rect=player.getBoundingClientRect();
    if((!player.controls && !(mediaKey&&player.closest('.video-js,.plyr,.shaka-video-container'))) || player.mediaKeys || player.readyState<2 || !player.currentSrc ||
        !player.checkVisibility?.({opacityProperty:true,visibilityProperty:true}) ||
        rect.width<120 || rect.height<68 || rect.right<=0 || rect.bottom<=0 ||
        rect.left>=innerWidth || rect.top>=innerHeight || player.closest('[hidden],[aria-hidden=true],[inert],.ad-showing,[data-ad],.adsbygoogle,.vjs-ad-playing'))
      return fail('unavailable');
  }
  const v=videos[0], time=v.currentTime, src=v.currentSrc;
  const unchanged=()=>{
    if(!current() || !v.isConnected || v.currentSrc!==src || player.classList.contains('ad-showing'))return false;
    if(mediaKey && globalThis.__nexaMediaKeys?.get(v)?.key!==mediaKey)return false;
    if(!generic && document.querySelector('#movie_player')!==player)return false;
    if(generic && (v.mediaKeys || v.closest('[hidden],[aria-hidden=true],[inert],.ad-showing,[data-ad],.adsbygoogle,.vjs-ad-playing')))return false;
    const live=container.querySelectorAll(generic?'video':'video.html5-main-video');
    return live.length===1 && live[0]===v;
  };
  // A browser prompt can outlive the job. Stop waiting without issuing a second action.
  async function once(request){
    const ms=Math.min(1500,until-Date.now()-80);
    if(ms<=0 || !unchanged())return false;
    let timer;
    try{
      return await Promise.race([
        Promise.resolve(request()).then(()=>true),
        new Promise(resolve=>{timer=setTimeout(()=>resolve(false),ms);})
      ]);
    }catch{return false;}
    finally{clearTimeout(timer);}
  }
  async function verify(matches){
    // Observe a delayed effect, never reissue the write or toggle.
    for(const delay of [80,120,180]){
      if(Date.now()+delay>until)break;
      await wait(delay);
      if(!unchanged())return fail('changed');
      if(Date.now()>until)break;
      if(matches())return ok;
    }
    return fail('unavailable');
  }
  async function adjust(field,delta,min,max){
    const initial=v[field],target=Math.min(max,Math.max(min,initial+delta));
    if(!Number.isFinite(target)||Math.abs(target-initial)<.0001)return fail('unavailable');
    v[field]=target;
    return verify(()=>Math.abs(v[field]-target)<.0001);
  }
  switch(action){
    case 'pause': if(!v.paused)v.pause();return verify(()=>v.paused);
    case 'resume':
      if(mediaKey&&(!v.paused||!(v.currentTime>0)))return fail('changed');
      if(v.ended)return fail('missing');
      if(v.paused && !await once(()=>v.play()))return fail('unavailable');
      await wait(Math.max(0,Math.min(700,until-Date.now()-100)));
      return verify(()=>!v.paused && !v.ended && v.currentTime-time>=.15);
    case 'seek_forward_30':case 'seek_back_30':case 'seek_forward':case 'seek_back':{
      if(!Number.isFinite(v.duration)||v.seeking)return fail('unavailable');
      const forward=action.startsWith('seek_forward'),delta=action.endsWith('_30')?30:10;
      const target=Math.max(0,Math.min(v.duration,time+(forward?delta:-delta)));
      const distance=Math.abs(target-time);
      if(!Number.isFinite(distance)||distance<.1)return fail('unavailable');
      v.currentTime=target;
      const end=Math.min(until-100,Date.now()+700);
      while(v.seeking && unchanged() && Date.now()<end)await wait(30);
      return verify(()=>!v.seeking && (forward?v.currentTime>time:v.currentTime<time) &&
        Math.abs(v.currentTime-target)<=Math.min(distance/2,v.paused?.15:1));
    }
    case 'speed_up':case 'speed_down':return adjust('playbackRate',action==='speed_up'?.25:-.25,.25,2);
    case 'quieter':case 'louder':return adjust('volume',action==='louder'?.1:-.1,0,1);
    case 'fullscreen':{
      const old=document.fullscreenElement;
      if(old && old!==player)return fail('unavailable');
      if(!await once(()=>old?document.exitFullscreen():player.requestFullscreen()))return fail('unavailable');
      return verify(()=>document.fullscreenElement===(old?null:player));
    }
    case 'pip':{
      const old=document.pictureInPictureElement;
      if(old && old!==v || !document.pictureInPictureEnabled || v.disablePictureInPicture)return fail('unavailable');
      if(!await once(()=>old?document.exitPictureInPicture():v.requestPictureInPicture()))return fail('unavailable');
      return verify(()=>document.pictureInPictureElement===(old?null:v));
    }
    case 'captions':case 'next_video':{
      if(generic){
        if(action!=='captions')return fail('denied');
        const tracks=Array.from(v.textTracks).filter(t=>['subtitles','captions'].includes(t.kind));
        if(tracks.length!==1)return fail(tracks.length?'ambiguous':'missing');
        const track=tracks[0],mode=track.mode==='showing'?'disabled':'showing';
        track.mode=mode;
        return verify(()=>Array.from(v.textTracks).includes(track) && track.mode===mode);
      }
      const button=player.querySelector(action==='captions'?'.ytp-subtitles-button':'.ytp-next-button');
      if(!button || button.disabled || !button.getClientRects().length)return fail('missing');
      const before=button.getAttribute('aria-pressed');
      if(action==='captions' && !['true','false'].includes(before))return fail('unavailable');
      button.click();
      if(action==='next_video')return sent;
      return verify(()=>button.isConnected && button.getAttribute('aria-pressed')===(before==='true'?'false':'true'));
    }
    default:return fail('denied');
  }
}
