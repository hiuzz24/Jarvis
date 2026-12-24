import type { ToolRequest } from './tool';
export interface Advisory { key: string; message: string; receipt: string }
const minute = 60000;
const percent = (n: unknown, threshold: number) => typeof n==='number' && n>=threshold && n<=100;

export function advisories(history: readonly ToolRequest[], device: string, now: number): Advisory[] {
  if (!device) return [];
  const messages: Advisory[] = [];
  const rows = history.filter(row => row.deviceId===device);
  const recent = rows.filter(row => {
    const age = now - Date.parse(row.execution?.finishedAt ?? '');
    return row.status==='SUCCEEDED' && age>=0 && age<5*minute;
  }).sort((a,b)=>Date.parse(b.execution!.finishedAt!) - Date.parse(a.execution!.finishedAt!));
  const battery = recent.find(row => row.toolCode==='get_battery_information');
  const power = battery?.execution?.output;
  if (battery && power?.['available']===true && power['charging']===false && power['acConnected']===false &&
      percent(power['percent'],0) && Number(power['percent'])<=20) {
    messages.push({key:'battery',receipt:battery.id,message:'Lần đo gần nhất còn '+power['percent']+'% pin. Bạn nên cắm sạc.'});
  }
  const windows = recent.find(row => row.toolCode==='list_open_windows');
  const list = windows?.execution?.output?.['windows'];
  if (windows && Array.isArray(list) && list.some(x=>x && typeof x==='object' && 'hung' in x && x.hung===true)) {
    messages.push({key:'hung',receipt:windows.id,message:'Windows vừa ghi nhận cửa sổ không phản hồi. Kiểm tra trước khi đóng để tránh mất dữ liệu.'});
  }
  const samples = recent.filter(row=>['get_system_metrics','system_info'].includes(row.toolCode)
    && row.execution?.output?.['cpuPercent']!=null).slice(0,2);
  if (samples.length===2 && samples[0].id!==samples[1].id) {
    for(const [key,label] of [['cpuPercent','CPU'],['usedPercent','RAM']] as const) {
      if (samples.every(row=>percent(row.execution?.output?.[key],90))) {
        messages.push({key,receipt:samples[0].id,message:label+' đạt ít nhất 90% trong hai lần đo gần nhất. Nên kiểm tra ứng dụng đang chạy.'});
      }
    }
  }
  for (const row of rows) {
    const age = now-Date.parse(row.execution?.dispatchedAt ?? '');
    if (row.status==='RUNNING' && age>=2*minute) {
      messages.push({key:'long',receipt:row.id,message:'Một bước đã chạy '+Math.floor(age/minute)+' phút. Xem tiến trình trước khi gửi lại.'});
      break;
    }
  }
  return messages;
}

export class Feedback {
  private readonly scope:string;
  private readonly storage?:Pick<Storage,'getItem'|'setItem'>;
  constructor(scope='',storage?:Pick<Storage,'getItem'|'setItem'>){
    this.scope=scope;
    this.storage=storage;
  }
  private key(item:Advisory){return 'nexa.feedback.v1/'+this.scope+'/'+item.key;}
  private mute = new Map<string,number>();
  private seen = new Map<string,string>();
  allow(item: Advisory, now: number) {
    if(this.scope && this.storage){
      try{
        const entry=JSON.parse(this.storage.getItem(this.key(item))??'null');
        if(entry && typeof entry.receipt==='string' && Number.isSafeInteger(entry.until) && entry.until<=now+60*minute){
          return item.receipt!==entry.receipt && now>=entry.until;
        }
      }catch{/* In-memory fallback if the browser blocks storage. */}
    }
    return this.seen.get(item.key)!==item.receipt && now>=(this.mute.get(item.key)??0);
  }
  dismiss(item: Advisory, now: number, less: boolean) {
    this.seen.set(item.key,item.receipt);
    const until=now+(less?60:10)*minute;
    this.mute.set(item.key,until);
    if(this.scope && this.storage){
      try{this.storage.setItem(this.key(item),JSON.stringify({receipt:item.receipt,until}));}
      catch{/* Keep the in-memory dismissal. */}
    }
  }
}
