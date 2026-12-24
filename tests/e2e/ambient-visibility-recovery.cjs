const { chromium }=require('playwright-core');
(async()=>{
const origin=process.env.NEXA_AMBIENT_PROBE_ORIGIN||'http://127.0.0.1:8080';
const browser=await chromium.launch({executablePath:'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',headless:true});
try{
const page=await browser.newPage();
let nativeVisible=false; let probes=0;
await page.route('**/*',route=>{
 const url=new URL(route.request().url());
 if(url.origin!==origin)return route.abort();
 if(url.pathname==='/_desktop/version'){probes++;return route.fulfill({json:{application:'NEXA',buildId:'offline-fixture'},headers:{'x-jarvis-desktop-shell':'1','x-jarvis-ambient-visible':nativeVisible?'1':'0'}});}
 if(url.pathname.startsWith('/api/')||url.pathname.startsWith('/_desktop/'))return route.fulfill({json:url.pathname==='/api/v1/auth/me'?{id:'00000000-0000-0000-0000-000000000001',username:'fixture'}:[]});
 return route.continue();
});
await page.goto(origin+'/ambient',{timeout:10000});
await page.waitForFunction(()=>document.documentElement.dataset.surface==='ambient',null,{timeout:8000});
const stage=page.locator('.ambient-stage');await stage.waitFor({state:'attached',timeout:5000});
await page.waitForFunction(()=>document.querySelector('.ambient-stage')?.getAttribute('data-ambient-state')==='hidden',null,{timeout:4000});
const before=probes;
nativeVisible=true;
if(process.env.NEXA_AMBIENT_PROBE_SIGNAL!=='none') await page.evaluate(()=>window.dispatchEvent(new Event('focus')));
let recovered=true;
try{await page.waitForFunction(()=>document.querySelector('.ambient-stage')?.getAttribute('data-ambient-state')!=='hidden',null,{timeout:4000});}catch{recovered=false}
console.log(JSON.stringify({recovered,state:await stage.getAttribute('data-ambient-state'),probesAfterShow:probes-before}));
process.exitCode=recovered?0:1;
}finally{await browser.close();}
})().catch(e=>{console.error(e.message);process.exitCode=2;});
