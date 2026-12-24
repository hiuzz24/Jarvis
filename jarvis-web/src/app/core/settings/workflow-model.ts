export interface Routine {
  name: string;
  command: string;
  trigger: 'TIME' | 'APP' | 'ONLINE' | 'MANUAL';
  value: string;
  enabled: boolean;
}
export interface Workflow { id: string; spec: Routine }

function key(value: string) {
  return value.trim().normalize('NFC').toLocaleLowerCase('vi');
}

export function byName(rows: Workflow[], text: string) {
  const matches = rows.filter(r => r.spec.enabled && key(r.spec.name.replace(/[.!?]+\s*$/, '')) === key(text.replace(/[.!?]+\s*$/, '')));
  return matches.length === 1 ? matches[0] : undefined;
}

export class Triggers {
  private readonly scope:string;
  private readonly storage?:Pick<Storage,'getItem'|'setItem'>;
  constructor(scope='',storage?:Pick<Storage,'getItem'|'setItem'>){
    this.scope=scope;
    this.storage=storage;
  }
  private claim(id:string,stamp:string){
    if(!this.storage||!this.scope)return true;
    const k='nexa.reminder.v1/'+this.scope+'/'+id;
    try{
      if(this.storage.getItem(k)===stamp)return false;
      this.storage.setItem(k,stamp);
      return true;
    }catch{return false;}
  }
  private online?: boolean;
  private seen?: Set<string>;
  private fired = new Map<string, string>();

  collect(rows: Workflow[], now: Date, connected: boolean, apps: {id:string; name:string}[]) {
    const clock = now.toTimeString().slice(0,5);
    const day = now.toDateString();
    const fresh = apps.filter(app => this.seen && !this.seen.has(app.id));
    const reconnect = connected && this.online === false;
    this.online = connected;
    this.seen = new Set(apps.map(a => a.id));
    return rows.filter(({id, spec}) => {
      if (!spec.enabled || !connected) return false;
      if (spec.trigger === 'ONLINE') return reconnect && this.claim(id,'online/'+Math.floor(now.getTime()/60000));
      if (spec.trigger === 'APP') {
        const event=fresh.find(a=>key(a.name)===key(spec.value));
        return !!event && this.claim(id,'app/'+event.id);
      }
      if (spec.trigger !== 'TIME' || clock !== spec.value || this.fired.get(id) === day) return false;
      this.fired.set(id, day);
      return this.claim(id,day);
    });
  }
}
