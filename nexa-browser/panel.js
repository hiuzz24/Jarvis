import {rememberOrigin} from './sites.mjs';
import {rememberVideo} from './target.mjs';
import {scanSelected} from './inspect.mjs';
import {vault,browserFamily,pair} from './pair.mjs';
import {rpc} from './wire.mjs';
const el=id=>document.getElementById(id);
const status=s=>el('status').textContent=s;
const notice=s=>el('notice').textContent=s;
const labels={online:'Đã kết nối với Agent',offline:'Đang tìm lại Agent…',paused:'Đã ngắt kết nối',unpaired:'Chưa ghép đôi'};

async function settings(){
  const family=await browserFamily();
  const {chosen}=await chrome.storage.session.get('chosen');
  el('target').textContent=family.toUpperCase()+' · '+(chosen?.host||'Chưa chọn tab HTTPS');
  const controls=el('controls');
  let expiry;
  const stale=()=>{controls.textContent='Trang đã thay đổi hoặc chưa được chọn. Hãy mở lại tiện ích trên tab đích.';};
  const zones=el('zones');
  const preview=el('targetPreview'),mark=el('markTarget'),result=el('inspectionResult');
  let revision=0;
  function dismiss(){
    revision++;
    mark.onclick=null;
    preview.hidden=true;
    el('targetCaption').textContent='';
    result.textContent='';
  }
  el('cancelTarget').onclick=dismiss;
  const clear=()=>{dismiss();controls.replaceChildren();zones.replaceChildren();zones.hidden=true;};
  el('scan').onclick=()=>scan(false);
  el('nextLink').onclick=()=>scan(true);
  el('episodes').onclick=()=>scan(false,true);
  async function scan(nextOnly,episodes=false){
    el('scan').disabled=el('episodes').disabled=el('nextLink').disabled=true;
    clear();
    controls.replaceChildren();
    clearTimeout(expiry);
    try{
      const rows=await scanSelected(chrome,chosen);
      if(!Array.isArray(rows))return stale();
      let filter=0;
      const render=()=>{
        dismiss();
        controls.replaceChildren();
        for(const b of zones.children)b.setAttribute('aria-pressed',String(+b.value===filter));
        rows.forEach(({kind,name,zone,next,key,preview:box},index)=>{
          if((episodes&&kind!=='Tập phim')||(nextOnly&&!next)||(filter&&zone!==filter))return;
          const item=document.createElement('button');
          item.textContent=(zone?'Ô '+zone:'Ngoài khung')+' · '+(next?'Tiếp theo':kind)+(name?' · '+name:'');
          item.onclick=()=>{
            dismiss();
            const current=revision;
            el('targetCaption').textContent=item.textContent;
            const map=el('targetMap');
            map.hidden=!box;
            if(box){
              map.style.width=Math.min(300,150*box.aspect)+'px';
              map.style.aspectRatio=String(box.aspect);
              for(const k of ['left','top','width','height'])el('targetRect').style[k]=(100*box[k])+'%';
            }
            el('targetHint').textContent=box?'Vị trí trong trang lúc quét. Chỉ làm nổi mục này.':
              'Mục nằm ngoài khung hoặc chỉ hiện một phần. Khi xác nhận, trang sẽ cuộn tới mục này.';
            preview.hidden=false;
            mark.onclick=async()=>{
              if(current!==revision)return;
              dismiss();
              const request=revision;
              item.disabled=true;
              const signature=JSON.stringify([kind,name,zone,next,key]);
              const verified=await scanSelected(chrome,chosen,index,signature).catch(()=>null);
              if(request!==revision)return;
              if(!verified){clear();stale();return;}
              result.textContent='Đã đánh dấu tạm thời. Chưa bấm vào mục trên trang.';
            };
            mark.focus();
          };
          controls.append(item,document.createElement('br'));
        });
        if(!controls.childElementCount)controls.textContent=episodes?'Không thấy liên kết tập phim có đánh dấu trong vùng đã quét.':nextOnly?'Không thấy liên kết rel=next cùng trang. Dùng Vision để xác định nút trong trình phát.':'Không tìm thấy thành phần phù hợp.';
      };
      if(!nextOnly&&rows.length){
        zones.hidden=false;
        for(let i=1;i<=9;i++){
          const button=document.createElement('button');
          button.value=String(i);
          button.textContent='Ô '+i+' · '+rows.filter(row=>row.zone===i).length;
          button.onclick=()=>{filter=filter===i?0:i;render();};
          zones.append(button);
        }
      }
      render();
      expiry=setTimeout(clear,60000);
    }catch{stale();}
    finally{el('scan').disabled=el('episodes').disabled=el('nextLink').disabled=false;}
  };
  let busy=false;
  async function refresh(){
    if(busy)return;
    const record=await vault();
    const value=await chrome.runtime.sendMessage('status');
    if(busy)return;
    status(labels[value]||'Đang kiểm tra…');
    el('pause').hidden=el('forget').hidden=!record;
    el('pause').textContent=record?.enabled?'Ngắt kết nối':'Kết nối lại';
    el('pair').hidden=!!record && value==='online';
    el('pair').textContent=record?'Ghép lại':'Ghép đôi với Windows';
  }
  async function change(record){
    await vault(record);
    await chrome.runtime.sendMessage('refresh');
  }
  el('pair').onclick=async()=>{
    if(busy)return;
    busy=true;
    el('pair').disabled=el('pause').disabled=el('forget').disabled=true;
    notice('');
    status('Đang tìm Agent trên máy…');
    try{
      const record=await pair(family,code=>{
        el('code').textContent=code;
        status('Đối chiếu mã và xác nhận bên Windows.');
      });
      await rpc(record.key,family,{kind:'probe'});
      await change(record);
      notice('Đã lưu ghép đôi trong hồ sơ này. Bạn có thể đóng cửa sổ.');
    }catch{
      notice('Chưa ghép đôi. Kiểm tra Agent hỗ trợ ghép tự động, màn hình đã mở khóa và xác nhận trong 20 giây.');
    }finally{
      busy=false;
      el('code').textContent='';
      el('pair').disabled=el('pause').disabled=el('forget').disabled=false;
      await refresh();
    }
  };
  el('pause').onclick=async()=>{
    const record=await vault();
    if(record){notice('');await change({...record,enabled:!record.enabled});await refresh();}
  };
  el('forget').onclick=async()=>{
    if(!confirm('Quên ghép đôi trong hồ sơ này và bỏ quyền tùy chọn?'))return;
    await chrome.storage.local.remove('origins');
    await chrome.permissions.remove({permissions:['tabs'],origins:['https://www.youtube.com/*']});
    await chrome.storage.session.remove(['chosen','videoTabs','domTab']);
    await chrome.runtime.sendMessage({kind:'revoke_dom_tab'}).catch(()=>null);
    await change(null);
    location.reload();
  };
  el('remember').onclick=async()=>{
    if(!chosen||!confirm('Chỉ lưu trang chủ HTTPS của '+chosen.host+' trong hồ sơ này?'))return;
    notice(await rememberOrigin(chrome,chosen)?'Đã ghi nhớ tên miền.':'Hãy chọn lại trang HTTPS không có tham số.');
  };
  el('clearSites').onclick=async()=>{
    if(confirm('Xóa danh sách tên miền đã ghi nhớ trong NEXA?')){
      await chrome.storage.local.remove('origins');notice('Đã xóa danh sách.');
    }
  };
  for(const [id,scope,desc] of [['titles',{permissions:['tabs']},'tìm tab theo tên'],
      ['youtube',{origins:['https://www.youtube.com/*']},'tự chọn tab YouTube']]){
    const button=el(id);
    let enabled=false;
    const sync=async()=>{
      enabled=await chrome.permissions.contains(scope);
      button.textContent=(enabled?'Tắt quyền ':'Cho phép ')+desc;
    };
    await sync();
    button.onclick=async()=>{
      if(enabled)await chrome.permissions.remove(scope);
      else await chrome.permissions.request(scope);
      await sync();
    };
  }
  const refreshTabs=async()=>{
    const {videoTabs=[]}=await chrome.storage.session.get('videoTabs');
    const pinned=videoTabs.some(v=>v.id===chosen?.id&&v.digest===chosen.digest);
    el('site').hidden=!chosen||chosen.host==='www.youtube.com';
    el('site').textContent=pinned?'Bỏ tự chọn video trên tab này':'Tự chọn video trên tab này trong phiên';
    el('site').onclick=async()=>{
      if(!await rememberVideo(chrome,chosen,!pinned))notice('Tab thay đổi hoặc đã đủ 8 tab. Hãy kiểm tra lại.');
      await refreshTabs();
    };
    el('sites').textContent=videoTabs.length?'':'Chưa ghi nhớ tab nào.';
    for(const v of videoTabs){
      const remove=document.createElement('button');
      remove.textContent='Bỏ tab · '+v.host;
      remove.onclick=async()=>{await rememberVideo(chrome,v,false);await refreshTabs();};
      el('sites').append(remove);
    }
  };
  await refreshTabs();
  const grantDomBtn=el('grantDom');
  const domStatusEl=el('domStatus');
  if(chosen?.host){
    const chosenOrigin='https://'+chosen.host;
    const syncDom=async()=>{
      const [hasPerm,domState]=await Promise.all([
        chrome.permissions.contains({origins:[chosenOrigin+'/*']}),
        chrome.runtime.sendMessage({kind:'dom_status',tabId:chosen.id}).catch(()=>null)
      ]);
      const bound=Boolean(hasPerm && domState?.bound && domState.origin===chosenOrigin);
      grantDomBtn.hidden=false;
      grantDomBtn.textContent=bound
        ?'Thu hồi quyền thao tác trên '+chosen.host
        :'Cho phép NEXA thao tác trên trang '+chosen.host;
      domStatusEl.textContent=bound
        ?'Tab này đang được cấp quyền cho Agent Loop (chỉ trên '+chosen.host+', chặn mật khẩu/OTP/thanh toán).'
        :'Chưa cấp quyền thao tác DOM cho tab này.';
    };
    await syncDom();
    grantDomBtn.onclick=async()=>{
      const domState=await chrome.runtime.sendMessage({kind:'dom_status',tabId:chosen.id}).catch(()=>null);
      const hasPerm=await chrome.permissions.contains({origins:[chosenOrigin+'/*']});
      if(hasPerm && domState?.bound && domState.origin===chosenOrigin){
        await chrome.runtime.sendMessage({kind:'revoke_dom_tab',tabId:chosen.id}).catch(()=>null);
        if(chosen.host!=='www.youtube.com'){
          await chrome.permissions.remove({origins:[chosenOrigin+'/*']}).catch(()=>null);
        }
        notice('Đã thu hồi quyền thao tác trên '+chosen.host+'.');
      }else{
        const granted=await chrome.permissions.request({origins:[chosenOrigin+'/*']});
        if(!granted){
          notice('Bạn chưa cấp quyền truy cập cho '+chosen.host+'.');
          await syncDom();
          return;
        }
        const ok=await chrome.runtime.sendMessage({
          kind:'grant_dom_tab',tabId:chosen.id,windowId:chosen.windowId,origin:chosenOrigin,documentId:chosen.documentId
        }).catch(()=>false);
        notice(ok?'Đã cấp quyền thao tác cho tab '+chosen.host+'.':'Tab đã thay đổi; hãy mở lại tiện ích trên tab đích.');
      }
      await syncDom();
    };
  }
  el('settings').hidden=false;
  await refresh();
  setInterval(refresh,2000);
}

function confirmation(){
  const port=chrome.runtime.connect({name:'confirm'});
  let received=false;
  port.onMessage.addListener(message=>{
    if(message.description){
      el('question').textContent=message.description;
      el('choices').replaceChildren();
      el('allow').hidden=!!message.choices?.length;
      message.choices?.forEach((label,choice)=>{
        const button=document.createElement('button');
        button.textContent=(choice+1)+'. '+label;
        button.onclick=()=>answer({choice});
        el('choices').append(button,document.createElement('br'));
      });
      el('confirm').hidden=false;
      status(message.choices?.length?'Chọn một tab để cho phép chuyển tới đó trong 8 giây.':'Xác nhận thao tác trong 8 giây');
      return;
    }
    received=true;
    status(({sent:'Đã gửi lệnh.',verified:'Đã xác minh.',local:'Kết quả trên máy.'})[message.state]||'Chưa xác minh được kết quả.');
    if(message.state==='local')el('output').textContent=message.text;
    setTimeout(()=>{el('output').textContent='';window.close();},message.state==='local'?60000:1800);
  });
  port.onDisconnect.addListener(()=>{if(!received)window.close();});
  const answer=ok=>{el('confirm').hidden=true;port.postMessage(ok);};
  el('deny').onclick=()=>answer(false);
  el('allow').onclick=()=>answer(true);
}
if(location.hash)confirmation();
else settings().catch(()=>status('Không thể đọc cấu hình tiện ích.'));
