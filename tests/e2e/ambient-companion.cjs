// Run with a development build's browser/ directory. All responses are local fixtures.
const assert = require('node:assert/strict');
const path = require('node:path');
const fs = require('node:fs');
const { chromium } = require('playwright-core');

const root = fs.realpathSync(process.argv[2]);
const screenshots = process.argv[3];
const origin = 'https://ambient.test';
async function main() {
  const browser = await chromium.launch({ channel: 'msedge', headless: true });
  try {
    const page = await browser.newPage({ reducedMotion: 'reduce', deviceScaleFactor: 2 });
    const errors = [];
    let drags=0, starts=0, cancels=0, opens=0;
    let desktop = true;
    page.on('pageerror', e => errors.push(e.message));
    await page.route('**/*', route => {
      const url = new URL(route.request().url());
      if (url.origin !== origin) return route.abort();
      const name = url.pathname;
      if (name === '/_desktop/version') return route.fulfill({
        json: {application:'NEXA',buildId:'fixture'},
        headers:{'x-jarvis-desktop-shell':desktop?'1':'0','x-jarvis-ambient-visible':'1','x-jarvis-ambient-drag':'1'}
      });
      if (name === '/_desktop/window' && url.searchParams.get('mode')==='ambient-drag') drags++;
      if (name === '/_desktop/window' && url.searchParams.get('mode')==='ambient') opens++;
      if (name === '/api/v1/auth/csrf') return route.fulfill({json:{headerName:'X-Test', token:'fixture'}});
      if (name === '/api/v1/voice/devices/fixture/start') {
        starts++;
        return route.fulfill({json:{id:route.request().postDataJSON().id,device:'fixture',at:Date.now(),state:'LISTENING',transcript:''}});
      }
      if (name === '/api/v1/voice/devices/fixture/cancel') cancels++;
      if (name === '/api/v1/ai/providers/status') return route.fulfill({json:{providers:[]}});
      if (name.startsWith('/api/') || name.startsWith('/_desktop/')) {
        const json = name === '/api/v1/auth/me' ? { id: 'demo', username: 'fixture' } : [];
        return route.fulfill({ json });
      }
      const file = path.resolve(root, ['/','/ambient'].includes(name) ? 'index.html' : name.slice(1));
      if (!file.startsWith(root + path.sep) || !fs.existsSync(file)) return route.abort();
      return route.fulfill({ path: file });
    });
    await page.addInitScript(() => {
      window.EventSource = class extends EventTarget { close() {} };
    });
    await page.addInitScript(() => {
      const schedule = window.setTimeout.bind(window);
      window.setTimeout = (fn,ms,...args) => schedule(fn,ms===45000 ? 800 : ms,...args);
    });
    await page.goto(origin + '/ambient');
    await page.waitForSelector('.ambient-stage', {timeout:8000});
    await page.waitForFunction(() => document.querySelector('.chibi-img')?.naturalWidth > 0);
    await page.evaluate(() => document.fonts.ready);
    for (const mode of ['light', 'dark']) {
      for (const state of ['idle','listening','thinking','executing','waiting_approval',
                           'cloud_consent','speaking','completion','partial','error','cancelled','offline']) {
        const approval = ['waiting_approval','cloud_consent'].includes(state);
        await page.setViewportSize(approval ? {width:408,height:186} : {width:state==='idle'?120:384,height:state==='idle'?140:154});
        await page.evaluate(({mode,state}) => {
          const a = ng.getComponent(document.querySelector('nexa-ambient'));
          const s = a.state;
          a.showBackgroundNotice.set(false);
          document.documentElement.dataset.colorMode = mode;
          s.feed.live.set(state !== 'offline');
          s.nativeVisible.set(true);
          s.approvalSurface.set('ambient');
          s.feed.tools.set(['executing','waiting_approval'].includes(state) ? [{
            id:'test', deviceName:'Laptop', toolCode:'browser_open_in', riskLevel:'MEDIUM',
            arguments:{browser:'brave',url:'https://www.youtube.com/results?search_query=lofi'},
            status:state === 'executing' ? 'RUNNING' : 'PENDING_APPROVAL',
            approval:{id:'demo', expiresAt:new Date(Date.now()+45000).toISOString()}
          }] : []);
          s.speechJobs.set(state==='speaking' ? [{status:'SPEAKING'}] : []);
          s.liveTranscript.set('Tìm nhạc lofi trên YouTube giúp mình');
          s.listeningActive.set(state==='listening');
          s.voiceCancelled.set(state==='cancelled');
          s.chatThinking.set(state==='thinking');
          s.lastChatError.set(state==='error');
          s.lastChatErrorMessage.set('Mất kết nối với thiết bị. Hãy thử lại khi máy đã kết nối.');
          a.pendingTextConsent.set(state==='cloud_consent' ? 'Tìm nhạc lofi trên YouTube giúp mình' : null);
          s.turns.set(['completion','partial','speaking'].includes(state) ? [{
            id:'t1',status:'SUCCEEDED', reply:'Mình đã mở trang tìm kiếm nhạc lofi trong Brave.'
          }] : []);
          s.latestTask.set(state==='partial' ? {id:'t1',state:'PARTIALLY_SUCCEEDED',steps:[]} :
            state==='executing' ? {id:'t2',state:'RUNNING',input:'Mở nhạc trong Brave',steps:[{state:'SUCCEEDED'},{state:'RUNNING'}]} : null);
          ng.applyChanges(a);
        }, {mode,state});
        await page.locator('[data-ambient-state="'+state+'"]').waitFor({timeout:2500});
        // WebView resizing and Angular's state update need not land on the same frame.
        await page.waitForFunction(({ width, height }) => {
          const shell = document.querySelector('.ambient-shell');
          return shell?.clientHeight === height && shell.clientWidth === width;
        }, page.viewportSize(), {timeout: 2000});
        assert.equal(await page.locator('.ambient-stage').evaluate(e=>e.clientHeight),
          approval ? 186 : state==='idle'?140:154, 'Stage must match the requested viewport');
        if (screenshots) await page.screenshot({ path:path.join(screenshots,mode+'-'+state+'.png'),omitBackground:true });
        if (state==='idle') {
          const avatar = page.getByRole('button',{name:'Nhập lệnh và chọn hội thoại',exact:true});
          await avatar.waitFor({timeout:2000});
          await page.evaluate(()=>ng.getComponent(document.querySelector('nexa-ambient')).showBackgroundNotice.set(true));
          await page.locator('.bg-notice').waitFor({state:'attached',timeout:2000});
          await avatar.click();
          await page.locator('.ambient-stage.resting').waitFor({timeout:2000});
          assert.equal(await page.locator('.companion-surface, textarea, .composer-pill').count(),0);
          await page.evaluate(() => {
            const a=ng.getComponent(document.querySelector('nexa-ambient'));
            a.state.voiceCancelled.set(false);
            a.state.feed.entries.set([{id:'fixture',status:'ONLINE'}]);
          });
          await page.evaluate(()=>{
            const s=ng.getComponent(document.querySelector('nexa-ambient')).state;
            s.conversations.set([{id:'one',title:'Việc hôm nay'},{id:'two',title:'Học tiếng Anh'}]);
            s.setActiveConversation('one');
          });
          // Accelerate the idle timeout independently of connection watchdogs.
          await page.locator('.character.asleep .chibi-stage.napping').waitFor({timeout:3000});
          if(screenshots) await page.screenshot({path:path.join(screenshots,mode+'-sleep.png'),omitBackground:true});
          const count=drags;
          const box=await avatar.boundingBox();
          await page.mouse.move(box.x+32,box.y+48);
          await page.mouse.down();
          await page.mouse.move(box.x+52,box.y+52,{steps:5});
          await page.mouse.up();
          await page.waitForTimeout(180);
          assert.equal(drags,count+1);
          assert.equal(await page.locator('.character.asleep').count(),0);
          assert.equal(await page.locator('textarea').count(),0);
          await avatar.click();
          const input = page.locator('textarea');
          await page.setViewportSize({width:412,height:216});
          await page.waitForFunction(()=>document.activeElement?.tagName==='TEXTAREA',null,{timeout:2000});
          await page.getByLabel('Chọn hội thoại',{exact:true}).selectOption('two');
          assert.equal(await page.evaluate(()=>ng.getComponent(document.querySelector('nexa-ambient')).state.activeConversationId()),'two');
          await input.fill('Nháp thử nghiệm');
          await input.press('Shift+Enter');
          await input.pressSequentially('NEXA');
          assert.equal(await input.inputValue(), 'Nháp thử nghiệm\nNEXA');
          if (screenshots) await page.screenshot({path:path.join(screenshots,mode+'-typing.png'),omitBackground:true});
          await avatar.click();
          await page.setViewportSize({width:120,height:140});
          assert.equal(await page.locator('textarea').count(),0);
          await avatar.click();
          await page.setViewportSize({width:412,height:234});
          assert.equal(await input.inputValue(), 'Nháp thử nghiệm\nNEXA');
          await input.press('Escape');
          assert.equal(starts,mode==='light'?0:1);
          await page.evaluate(()=>ng.getComponent(document.querySelector('nexa-ambient')).textDraft.set(''));
          assert.equal(await page.evaluate(()=>typeof crypto.randomUUID),'function');
          await avatar.click();
          await page.getByRole('button',{name:'Kích hoạt trợ lý giọng nói NEXA'}).click();
          await page.waitForSelector('[data-ambient-state="listening"]',{timeout:2000});
          assert.equal(starts,mode==='light'?1:2);
          await page.setViewportSize({width:384,height:154});
          await page.getByRole('button',{name:'Gõ lệnh'}).click();
          await input.waitFor({timeout:2000});
          await input.press('Escape');
          await page.waitForFunction(()=>!document.querySelector('textarea'));
          assert.equal(await page.evaluate(()=>ng.getComponent(document.querySelector('nexa-ambient')).state.listeningActive()),false);
          continue;
        }
        assert.equal(await page.locator('textarea, .composer-pill').count(),0);
        const result = await page.evaluate(() => {
          const panel = document.querySelector('.companion-surface');
          const avatar = document.querySelector('.companion-avatar').getBoundingClientRect();
          const rect = panel.getBoundingClientRect();
          const body = document.querySelector('.surface-body');
          return {
            transparent: document.documentElement.dataset.surface === 'ambient',
            right: rect.right <= avatar.left + 1,
            fits: rect.top>=0 && rect.bottom<=innerHeight+1 && avatar.right <= innerWidth+1 &&
              panel.scrollWidth<=panel.clientWidth+1 && body.scrollHeight<=body.clientHeight+1,
            close: panel.querySelectorAll('[aria-label="Đóng Ambient"]').length,
          };
        });
        if (!result.fits) console.log(state, await page.locator('.surface-body').evaluate(e=>[e.clientHeight,e.scrollHeight,e.innerText.length]));
        assert.deepEqual(result,{transparent:true,right:true,fits:true,close:1},mode+' '+state+' '+JSON.stringify(result));
        if (['completion','partial','cancelled','error','offline'].includes(state)) {
          const pet=page.locator('.pet');
          await pet.click();
          await page.locator('.ambient-stage.resting').waitFor({timeout:2000});
          assert.equal(await page.locator('textarea, .companion-surface').count(),0,mode+' '+state+' must collapse on first tap');
          assert.equal(await page.locator('.ambient-stage.resting').count(),1);
          await pet.click();
          await page.locator('textarea').waitFor({timeout:2000});
          await pet.click();
          await page.locator('.ambient-stage.resting').waitFor({timeout:2000});
          assert.equal(await page.locator('textarea, .companion-surface').count(),0);
        }
        if (approval) {
          await page.locator('.pet').click({force:true});
          assert.equal(await page.locator('nexa-ambient-composer').count(),0);
          const choices = page.locator('nexa-ambient-approval button');
          assert.equal(await choices.count(),2);
          await page.keyboard.press('Enter');
          assert.equal(await choices.first().innerText(),state==='cloud_consent'?'Hủy':'Từ chối');
          if (state==='cloud_consent') {
            await page.evaluate(() => ng.getComponent(document.querySelector('nexa-ambient'))
              .pendingTextConsent.set('Đoạn văn bản cần xác nhận. '.repeat(7)));
            await choices.last().scrollIntoViewIfNeeded();
            assert.ok(await choices.last().evaluate(e=>e.getBoundingClientRect().bottom<=innerHeight));
            await choices.first().click();
            await choices.first().waitFor({state:'detached',timeout:2000});
          }
        }
      }
    }
    assert.equal(cancels,2);
    assert.equal(opens,0);
    await page.setViewportSize({width:1120,height:800});
    for (const enabled of [false,true]) {
      desktop=enabled;
      await page.goto(origin+'/?nexaBoot=test');
      await page.waitForSelector('jarvis-owner-layout',{timeout:4000});
      await page.waitForFunction(()=>!!ng.getComponent(document.querySelector('jarvis-owner-layout')).state.buildMeta(),null,{timeout:3000});
      if(enabled) await page.waitForFunction(()=>ng.getComponent(document.querySelector('jarvis-owner-layout')).state.approvalSurface()==='ambient',null,{timeout:3000});
      await page.waitForLoadState('networkidle',{timeout:5000});
      assert.equal(opens,enabled?1:0,'desktop-only launch');
      assert.equal(starts,2,'opening the companion does not start recording');
    }
    assert.deepEqual(errors,[]);
    console.log('Ambient passed 12 states in both modes, including draft recovery.');
  } finally { await browser.close(); }
}
main().catch(error=>{console.error(error);process.exitCode=1});
