const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const { execFileSync } = require('node:child_process');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');
const h = createWindowsHarness('planner', 'NEXA-PLANNER-QA');

async function main() {
  let server, agent, budgetDeadline;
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
        inputTokens:turn.inputTokens,outputTokens:turn.outputTokens,elapsedMs:Date.now()-started,
        dispatchAt:turn.tool?.execution?.dispatchedAt,finishedAt:turn.tool?.execution?.finishedAt,
        task:task?.state,steps:task?.steps?.map(({code,state,verifiedResult,errorCode})=>({code,state,verifiedResult,errorCode}))}));
      return {turn,task};
    }
    for(const code of ['youtube_entities','browser_open_in','get_battery_information','get_system_metrics']) {
      assert.equal((await api('PUT','/devices/'+device+'/permissions/'+code+'/policy',{mode:'ALWAYS_ASK'})).status,200);
    }
    const opts={provider:'qwen',consent:true,duplicate:true};
    const sentence='Mở YouTube ở Brave tìm kiếm Trực Tiếp Game và phát video ngẫu nhiên.';
    const withheld=await run(sentence,'deny',{provider:'qwen',consent:false});
    assert.equal(withheld.httpStatus,400);
    // Keep the seven-request rate window from resetting during the audit.
    budgetDeadline=setTimeout(()=>server.kill(),55000);
    const faults=[];
    let found;
    try {
      const youtube=await run(sentence,'approve',opts);
      assert.ok(youtube.task, youtube.turn.errorCode);
      assert.equal(youtube.task.steps[0].code,'youtube_entities');
      found=youtube.task.steps[0].verifiedResult;
      assert.ok(found?.videos?.length);
      const opened=youtube.task.steps.at(-1).verifiedResult;
      assert.equal(opened?.browser,'brave');
      assert.ok(found.videos.some(video=>video.url===opened.url));
      assert.equal(youtube.turn.errorCode,'PLAYBACK_NOT_VERIFIED');
      assert.equal(youtube.task.state,'PARTIALLY_SUCCEEDED');
      assert.equal(youtube.task.steps.length,2);
      console.log('WINDOWS_YOUTUBE_NAVIGATION_PASS_PLAYBACK_PARTIAL');
    } catch(e) { faults.push('YouTube '+e.message); }
    if (process.argv.includes("--youtube-only")) {
      if (faults.length) throw Error(faults.join("\n"));
      return;
    }
    if(found?.videos?.length>1) {
      try {
        const follow=await run('Mở video thứ hai trong danh sách vừa tìm, vẫn bằng Brave.', 'deny', opts);
        assert.equal(follow.turn.errorCode,'DENIED');
        assert.equal(follow.turn.tool.arguments.url,found.videos[1].url);
        assert.equal(follow.turn.tool.execution,null);
        console.log('FOLLOWUP_VERIFIED_REFERENCE_DENY_PASS');
      } catch(e) { faults.push('Follow-up '+e.message); }
    }
    for(const [content,code] of [
      ['Máy tôi còn bao nhiêu phần trăm pin?', 'get_battery_information'],
      ['Cho tôi biết RAM máy đang sử dụng bao nhiêu.', 'get_system_metrics']
    ]) {
      try {
        const status=await run(content,'approve',opts);
        assert.equal(status.turn.status,'SUCCEEDED',status.turn.errorCode);
        assert.equal(status.task.steps[0].code,code);
        assert.ok(status.task.steps[0].verifiedResult);
        assert.ok(status.turn.inputTokens>0);
        console.log('WINDOWS_VERIFIED '+code);
      } catch(e) { faults.push(code+' '+e.message); }
    }
    if(faults.length) throw Error(faults.join('\n'));
  }finally{
    clearTimeout(budgetDeadline);
    try{await stopAgent(agent)}finally{await stop(server)}
    console.log('TEST_LOGS '+h.testRun);
  }
}
main().then(()=>finish(0)).catch(error=>{console.error(error);finish(1)});