const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const { execFileSync } = require('node:child_process');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');
const h = createWindowsHarness('rcfix', 'JARVIS-RCFIX-TEST');

async function main() {
  let server, agent;
  let cookie;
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
      const raw = await response.text();
      return { status: response.status, body: raw ? JSON.parse(raw) : null };
    }
    const credentials = { username: 'rootcause-owner', password: randomUUID() };
    assert.equal((await api('POST','/setup/owner', credentials)).status, 201);
    assert.equal((await api('POST','/auth/login', credentials)).status, 200);
    const pairing = (await api('POST','/devices/pair/start')).body.code;
    agent = h.startAgent(h.state);
    await until(() => agent.output().includes('Pairing code:'), 'pairing');
    agent.terminal.write(pairing + '\r');
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'real Agent');
    const device = (await api('GET','/devices')).body[0].id;
    const mode = process.argv.includes('--baseline');
    const conversation = (await api('POST', '/conversations', { title: 'Root cause evidence' })).body.id;
    const messages = '/conversations/' + conversation + '/messages';
    async function run(content, decide = 'approve', options = {}) {
      const started = Date.now();
      const key = randomUUID();
      const route = options.route ?? messages;
      const input = {content, deviceId:device, provider:options.provider ?? 'mock', cloudConsent:options.consent ?? false};
      const posted = await api('POST', route, input, key);
      if (posted.status !== 202) {
        console.log(JSON.stringify({content,httpStatus:posted.status,accepted:false}));
        return {httpStatus:posted.status};
      }
      if(options.duplicate) assert.equal((await api('POST', route, input, key)).body.id,posted.body.id);
      let turn;
      const decided = new Set();
      await until(async () => {
        turn = (await api('GET', route)).body.find(item=>item.id===posted.body.id);
        if(turn?.tool?.status==='PENDING_APPROVAL' && !decided.has(turn.tool.id)){
          decided.add(turn.tool.id);
          assert.equal(turn.tool.execution,null);
          assert.equal((await api('POST','/approvals/'+turn.tool.approval.id+'/'+decide)).status,200);
        }
        return ['SUCCEEDED','FAILED','CANCELLED'].includes(turn?.status);
      }, content, 180000);
      assert.equal((await api('GET',route)).body.filter(row=>row.id===posted.body.id).length,1);
      const taskResponse = await api('GET','/ai/tasks/'+posted.body.id);
      const task = taskResponse.status===200 ? taskResponse.body : null;
      console.log(JSON.stringify({content,turnId:turn.id,status:turn.status,error:turn.errorCode,
        reply:turn.toolResult ?? turn.reply,tool:turn.tool?.toolCode,output:turn.tool?.execution?.output,approvals:decided.size,
        elapsedMs:Date.now()-started,
        dispatchAt:turn.tool?.execution?.dispatchedAt,finishedAt:turn.tool?.execution?.finishedAt,
        task:task?.state,steps:task?.steps?.map(({code,state,verifiedResult,errorCode})=>({code,state,verifiedResult,errorCode}))}));
      return {turn,task};
    }
    const sentence='mở youtube ở brave tìm kiếm trực tiếp game và phát video ngẫu nhiên';
    const ungranted=await run(sentence,'deny',{provider:'qwen'});
    assert.equal(ungranted.turn.errorCode,'PERMISSION_REQUIRED');
    assert.equal(ungranted.task.steps[0].code,'youtube_entities');
    for(const code of ['youtube_entities','browser_open_in']) {
      assert.equal((await api('PUT','/devices/'+device+'/permissions/'+code+'/policy',{mode:'ALWAYS_ASK'})).status,200);
    }
    const denied=await run(sentence,'deny',{provider:'qwen'});
    assert.equal(denied.turn.tool.status,'DENIED');
    assert.equal(denied.turn.tool.execution,null);
    const request=await run(sentence,'approve',{provider:'qwen',duplicate:true});
    assert.equal(request.task.steps[0].code,'youtube_entities');
    const found=request.task.steps[0].verifiedResult;
    assert.equal(found.status,'FOUND');
    assert.ok(found.videos.length>0);
    const opened=request.task.steps[1].verifiedResult;
    assert.equal(opened.browser,'brave');
    assert.ok(found.videos.some(video=>video.url===opened.url));
    assert.equal(request.task.state,'PARTIALLY_SUCCEEDED');
    assert.equal(request.turn.errorCode,'PLAYBACK_NOT_VERIFIED');
    console.log('WINDOWS_NATURAL_YOUTUBE_SEARCH_PASS');
  }finally{
    try{await stopAgent(agent)}finally{await stop(server)}
  }
}
main().then(()=>finish(0)).catch(error=>{console.error(error);finish(1)});