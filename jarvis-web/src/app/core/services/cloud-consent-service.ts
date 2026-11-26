import { Injectable, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { AuthService } from './auth-service';
export interface CloudConsent { provider:string; mode:'ASK'|'ALWAYS'|'NEVER'; policyVersion:string; dataScope:string; revision:number; }
@Injectable({providedIn:'root'})
export class CloudConsentService {
 private readonly http=inject(HttpClient); private readonly auth=inject(AuthService);
 readonly values=signal<CloudConsent[]>([]);
 refresh():void { this.http.get<CloudConsent[]>('/api/v1/cloud-consents').subscribe({next:v=>this.values.set(v),error:()=>this.values.set([])}); }
 always(provider:string):boolean {const v=this.values().find(v=>v.provider===provider);return v?.mode==='ALWAYS' && v.policyVersion==='cloud-text-v1' && v.dataScope==='message,recent-provider-context,tool-catalog,verified-results';}
 update(value:CloudConsent,mode:CloudConsent['mode']) {return this.auth.mutate<CloudConsent>('PUT','/api/v1/cloud-consents/'+value.provider,{mode,policyVersion:value.policyVersion,dataScope:value.dataScope});}
}
