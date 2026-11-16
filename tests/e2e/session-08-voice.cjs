const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const { setTimeout: delay } = require('node:timers/promises');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');
const h = createWindowsHarness('s08voice', 'JARVIS-S08-VOICE');

async function main() {
  let server, agent, cookie;
  try {
    server = h.startServer(1);
    await h.waitHttp(h.base + '/api/v1/health', server);
    async function api(method, path, data, key) {
      const headers = { Origin: h.base, ...(cookie ? { Cookie: cookie } : {}) };
      if (method !== 'GET') {
        const response = await fetch(h.base + '/api/v1/auth/csrf', { headers });
        if (response.headers.get('set-cookie')) cookie = response.headers.get('set-cookie').split(';')[0];
        headers.Cookie = cookie;
        const csrf = await response.json();
        headers[csrf.headerName] = csrf.token;
      }
      if (key) headers['Idempotency-Key'] = key;
      if (data) headers['Content-Type'] = 'application/json';
      const response = await fetch(h.base + '/api/v1' + path, { method, headers, body: data ? JSON.stringify(data) : undefined });
      if (response.headers.get('set-cookie')) cookie = response.headers.get('set-cookie').split(';')[0];
      assert.ok(response.ok, method + ' ' + path + ' ' + response.status);
      const raw = await response.text();
      return raw ? JSON.parse(raw) : null;
    }
    const account = { username: 'voice-owner', password: randomUUID() };
    await api('POST','/setup/owner',account);
    await api('POST','/auth/login',account);
    const pairing = await api('POST','/devices/pair/start');
    agent = h.startAgent(h.state);
    await until(() => agent.output().includes('Pairing code:'), 'pairing');
    agent.terminal.write(pairing.code + '\r');
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'Agent');
    const device = (await api('GET','/devices'))[0].id;
    const base = '/devices/' + device;
    const speech = base + '/speech';
    assert.equal((await api('GET','/speech/catalog')).configured,true);
    await api('PUT',base + '/permissions/get_system_metrics/policy',{mode:'TRUSTED_SCOPE',scope:{}});
    await api('PUT',base + '/permissions/get_system_volume/policy',{mode:'TRUSTED_SCOPE',scope:{}});
    await api('PUT',speech + '/settings',{enabled:true,automatic:true,includeChat:false,voice:'longanhuan_v3.1',volume:50,speed:1});
    const conversation = await api('POST','/conversations',{title:'Session 08 Voice'});
    const messages = '/conversations/' + conversation.id + '/messages';
    const jobs = () => api('GET',speech + '/jobs');
    const task = await api('POST',messages,{deviceId:device,provider:'qwen',model:'qwen-plus-character',
      cloudConsent:false,content:'Kiểm tra RAM rồi kiểm tra CPU.'},randomUUID());
    await until(async () => (await api('GET',messages))[0].status === 'SUCCEEDED','verified two-step result',40000);
    let voice;
    await until(async () => {
      voice = (await jobs()).find(j=>j.turnId===task.id);
      return voice && ['FINISHED','FAILED'].includes(voice.status);
    },'one final synthesis',100000);
    assert.equal(voice.status,'FINISHED',JSON.stringify(voice));
    assert.equal((await jobs()).filter(j=>j.turnId===task.id).length,1);
    assert.equal((await api('GET',speech + '/usage')).calls,1);
    await delay(1600);
    await api('POST',speech + '/replay/' + task.id);
    await until(async () => (await jobs())[0].status === 'SPEAKING','replay');
    await api('POST',speech + '/stop');
    assert.equal((await jobs())[0].status,'STOPPED');
    const usage = await api('GET',speech + '/usage');
    assert.equal(usage.calls,1);
    const reply = await api('POST',messages,{deviceId:device,provider:'qwen',model:'qwen-plus-character',
      cloudConsent:true,content:'Giải thích Spring Boot bằng một câu tiếng Việt.'},randomUUID());
    let state;
    await until(async()=>{state=(await api('GET',messages)).find(t=>t.id===reply.id);return ['SUCCEEDED','FAILED'].includes(state.status);},'Qwen Chat',50000);
    const provider=(await api('GET','/ai/providers/status')).providers.find(p=>p.model==='qwen-plus-character');
    console.log(JSON.stringify({taskVoice:voice.status,usage,replay:'STOPPED',chat:state.status,cloud:provider.lastCheck}));
    assert.equal(state.status,'SUCCEEDED');
    assert.equal(provider.lastCheck.httpStatus,200);
  } finally {
    if (agent && !agent.ended()) await stopAgent(agent);
    await stop(server);
  }
}
main().then(()=>finish(0)).catch(error=>{console.error(error);finish(1);});
