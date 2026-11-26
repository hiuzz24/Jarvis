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
    if(!mode) {
      const ungranted=await run('Pin máy tôi đang có bao nhiêu %?','deny',{provider:'qwen'});
      assert.equal(ungranted.turn.errorCode,'PERMISSION_REQUIRED');
      assert.equal(ungranted.turn.tool,null);
      assert.match(ungranted.turn.reply,/chưa được bật/);
    }
    const permissions='/devices/'+device+'/permissions/';
    for(const code of ['get_battery_information','get_system_metrics','youtube_entities','browser_open_in','set_system_volume']){
      assert.equal((await api('PUT',permissions+code+'/policy',{mode:'ALWAYS_ASK'})).status,200);
    }
    const sentences=[
      'Pin máy tôi đang có bao nhiêu %?',
      'Máy còn mấy phần trăm pin?',
      'Xem lượng RAM đang sử dụng.',
      'Mở YouTube ở Brave tìm kênh Trực Tiếp Game Garrymod và bật một video bất kỳ.'
    ];
    const providerStatus=()=>api('GET','/ai/providers/status').then(r=>r.body);
    const before=await providerStatus();
    if(mode){
      for(const content of sentences) {
        const result=await run(content);
        assert.equal(result.turn?.tool,null);
      }
      const withheld=await run(sentences[0],'deny',{provider:'qwen'});
      assert.equal(withheld.httpStatus,400);
      console.log('BASELINE_ROOT_CAUSE_REPRODUCED');
      return;
    }
    for(const content of sentences.slice(0,3)){
      const result=await run(content,'approve',{provider:'qwen'});
      assert.equal(result.turn.status,'SUCCEEDED');
      assert.equal(result.turn.tool.toolCode,content.includes('RAM')?'get_system_metrics':'get_battery_information');
      assert.ok(result.turn.tool.execution.output.sampledAt);
      assert.match(result.turn.toolResult,content.includes('RAM')?/GiB/:/Pin hiện còn|chưa đọc|không phát hiện pin/);
    }
    const denied=await run(sentences[0],'deny',{provider:'qwen'});
    assert.equal(denied.turn.tool.status,'DENIED');
    assert.equal(denied.turn.tool.execution,null);
    const request=await run(sentences[3],'approve',{provider:'qwen',duplicate:true});
    assert.equal(request.task.steps[0].code,'youtube_entities');
    assert.equal(request.task.steps[1].code,'browser_open_in');
    const found=request.task.steps[0].verifiedResult;
    assert.equal(found.status,'FOUND');
    assert.equal(found.channel.id,'UCc_gMV4N9vJtpy7GcMUHaVw');
    assert.ok(found.videos.length>0);
    assert.ok(found.videos.every(video=>video.channelId===found.channel.id));
    assert.equal(request.task.steps[1].verifiedResult.url,found.videos[0].url);
    assert.equal(request.task.steps[1].verifiedResult.browser,'brave');
    assert.equal(request.task.steps[1].verifiedResult.tabId,undefined);
    assert.equal(request.task.state,'PARTIALLY_SUCCEEDED');
    assert.equal(request.turn.errorCode,'PLAYBACK_NOT_VERIFIED');
    const selection=await run('Mở video đầu tiên.','approve',{duplicate:true});
    assert.equal(selection.turn.status,'SUCCEEDED');
    assert.equal(selection.task.steps[0].verifiedResult.url,found.videos[0].url);
    const other=(await api('POST','/conversations',{title:'Isolated context'})).body.id;
    const orphan=await run('Bật video đó','deny',{route:'/conversations/'+other+'/messages'});
    assert.equal(orphan.turn.tool,null);
    assert.equal(orphan.turn.errorCode,'YOUTUBE_SELECTION_REQUIRED');
    for(const content of ['Đừng mở Brave.','Làm sao xem pin?','Không được thay đổi âm lượng.']){
      const result=await run(content);
      assert.equal(result.turn.tool,null);
    }
    assert.deepEqual(await providerStatus(),before,'All deterministic commands must use zero Qwen calls');
    console.log('DETERMINISTIC_NO_CLOUD_PASS');
    // The existing Qwen segmentation validator must still reject unsupported steps.
    if(process.argv.includes('--cloud')){
      const input='Mở Edge, tìm tài liệu Spring Boot và tóm tắt.';
      const withheld=await run(input,'deny',{provider:'qwen',consent:false});
      assert.equal(withheld.turn.tool,null);
      assert.deepEqual(await providerStatus(),before);
      const proposal=await run(input,'deny',{provider:'qwen',consent:true});
      assert.equal(proposal.turn.tool,null);
      assert.equal(proposal.turn.errorCode,'TASK_PLAN_SCHEMA_INVALID');
      const after=await providerStatus();
      const qwen=after.providers.find(p=>p.model==='qwen-plus-character');
      assert.equal(qwen.lastCheck.httpStatus,200);
      console.log('QWEN_PROPOSAL_VALIDATION '+JSON.stringify(qwen.lastCheck));
    }
    console.log('WINDOWS_ROOT_CAUSE_PASS');
  }finally{
    try{await stopAgent(agent)}finally{await stop(server)}
  }
}
main().then(()=>finish(0)).catch(error=>{console.error(error);finish(1)});
