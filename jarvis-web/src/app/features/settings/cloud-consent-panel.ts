import { Component, ChangeDetectionStrategy, inject, signal } from '@angular/core';
import { CloudConsentService, CloudConsent } from '../../core/services/cloud-consent-service';
@Component({selector:'nexa-cloud-consent-panel',changeDetection:ChangeDetectionStrategy.OnPush,template:`
<section aria-label="Quyền gửi dữ liệu Cloud AI"><h3>Cloud Consent</h3>
<p>Áp dụng cho câu lệnh, ngữ cảnh cùng provider, metadata công cụ và kết quả cần thiết. Không cấp quyền thực thi Windows.</p>
@for(v of consent.values();track v.provider){<label>{{v.provider==='gemini'?'Google Gemini':'Alibaba Qwen'}}
<select [value]="v.mode" (change)="save(v,$event)" [disabled]="busy()"><option value="ASK">Hỏi mỗi lần</option><option value="ALWAYS">Luôn cho phép</option><option value="NEVER">Không cho phép</option></select></label>}
<p role="status">{{message()}}</p></section>`})
export class CloudConsentPanel {readonly consent=inject(CloudConsentService);readonly busy=signal(false);readonly message=signal('');constructor(){this.consent.refresh();}
 save(value:CloudConsent,event:Event){const mode=(event.target as HTMLSelectElement).value as CloudConsent['mode'];this.busy.set(true);this.consent.update(value,mode).subscribe({next:()=>{this.busy.set(false);this.message.set('Đã lưu quyền theo tài khoản Owner.');this.consent.refresh();},error:()=>{this.busy.set(false);this.message.set('Không lưu được quyền.');this.consent.refresh();}});}}
