type Step={state:string;code:string;errorCode:string|null;arguments?:Record<string,unknown>|null};
type Task={state:string;steps:Step[]};
export type RecoveryGuide={message:string;browser:string|null;preset:'video'|'controls'|null};

function browserName(value:unknown){
  switch(value){
    case 'brave':return 'Brave';
    case 'edge':case 'msedge':return 'Edge';
    case 'chrome':return 'Chrome';
    case 'firefox':return 'Firefox';
    default:return null;
  }
}

const recoverable=new Set(['TAB_LIMIT','BROWSER_UNAVAILABLE','TAB_NOT_FOUND','TARGET_CLOSED','WINDOW_NOT_FOUND',
  'CONTENT_NOT_READY','PLAYBACK_NOT_VERIFIED','PLAYBACK_BLOCKED','BROWSER_CONTEXT_REQUIRED']);
export function hasRecoveryCode(code?:string|null){return recoverable.has(code??'');}

// Only structured, allowlisted context. Never carry a URL, personal text or a previous approval.
export function recoveryGuide(task?:Task|null):RecoveryGuide|null{
  if(!task||!['FAILED','PARTIALLY_SUCCEEDED'].includes(task.state))return null;
  if(task.steps.some(s=>['DENIED','CANCELLED','RUNNING','PENDING_APPROVAL','REQUIRES_RECONCILIATION'].includes(s.state)
    ||['ACCESS_DENIED','PERMISSION_REQUIRED','CLOUD_CONSENT_DENIED','CANCELLED','DENIED'].includes(s.errorCode??'')))return null;
  const failed=task.steps.filter(s=>s.state==='FAILED');
  if(failed.length!==1)return null;
  const step=failed[0],error=step.errorCode??'';
  if(!['youtube_media','browser_open_in','video_control','personal_tab','focus_window','window_control','window_assist'].includes(step.code))return null;
  const done=task.steps.filter(s=>s.state==='SUCCEEDED').length;
  const prefix=done?'Đã xong '+done+' bước. Không tự chạy lại các bước này. ':'';
  const browser=browserName(step.arguments?.['browser']);
  if(error==='BROWSER_UNAVAILABLE'||error==='TAB_LIMIT'){
    const tip=error==='TAB_LIMIT'?'Chọn đúng một tab trong tiện ích NEXA hoặc nêu tên cụ thể hơn.'
      :'Kiểm tra kết nối tiện ích NEXA với Agent trước khi thử lại.';
    return {browser,preset:null,message:prefix+tip};
  }
  if(!hasRecoveryCode(error))return null;
  const action=step.arguments?.['action'];
  const video=['video_control','youtube_media'].includes(step.code)||error.startsWith('PLAYBACK_')||
    (step.code==='personal_tab'&&typeof action==='string'&&
     ['resume','pause','next_video','captions','pip','fullscreen','speed_up','speed_down','louder','quieter','seek_forward','seek_back','seek_forward_30','seek_back_30'].includes(action));
  const first=error==='WINDOW_NOT_FOUND'?'Chọn đúng một cửa sổ đang mở.'
    :'Kiểm tra tab'+(browser?' trong '+browser:'')+' bằng tiện ích NEXA trước.';
  return {browser,preset:video?'video':'controls',message:prefix+first+
    ' Nếu vẫn chưa rõ, kiểm tra cửa sổ trên thiết bị đã chọn rồi chọn vùng ảnh để hỏi Vision. Chưa gửi ảnh.'};
}

export function recovery(task?:Task|null){return recoveryGuide(task)?.message??'';}
