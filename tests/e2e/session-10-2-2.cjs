const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const { execFileSync } = require('node:child_process');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');
const h = createWindowsHarness('context', 'NEXA-CONTEXT-QA');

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
          const allowed = !options.allowCodes || options.allowCodes.includes(turn.tool.toolCode);
          const decision = allowed ? decide : 'deny';
          if (!allowed) console.log('UNEXPECTED_TOOL_DENIED '+turn.tool.toolCode);
          assert.equal((await api('POST','/approvals/'+turn.tool.approval.id+'/'+decision)).status,200);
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
    if (process.argv.includes('--uploads-only')) {
      const request = await api('POST','/tool-requests',{
        deviceId:device,toolCode:'youtube_entities',arguments:{channel:'Trực Tiếp Game',view:'uploads'}
      },randomUUID());
      assert.equal(request.status,201);
      assert.equal(request.body.status,'PENDING_APPROVAL');
      assert.equal((await api('POST','/approvals/'+request.body.approval.id+'/approve')).status,200);
      let final;
      await until(async()=>{
        final=(await api('GET','/tool-requests/'+request.body.id)).body;
        return ['SUCCEEDED','FAILED','DENIED','UNCERTAIN'].includes(final.status);
      },'verified uploads',50000);
      const result=final.execution?.output;
      console.log(JSON.stringify({state:final.status,error:final.errorCode,result,request:final.id}));
      assert.equal(final.status,'SUCCEEDED');
      assert.equal(result?.status,'FOUND');
      assert.ok(result.videos.length>=2);
      assert.ok(result.channel.id && result.videos.every(video=>video.channelId===result.channel.id));
      console.log('WINDOWS_TYPED_UPLOADS_PASS');
      return;
    }
    const opts={provider:'qwen',consent:true,duplicate:true};
    const sentence='Mở YouTube ở Brave tìm kiếm Trực Tiếp Game và phát video ngẫu nhiên.';
    const withheld=await run(sentence,'deny',{provider:'qwen',consent:false});
    assert.equal(withheld.httpStatus,400);
    // Keep the seven-request rate window from resetting during the audit.
    budgetDeadline=setTimeout(()=>server.kill(),55000);
    const faults=[];
    const check=async (label,test)=>{
      try { await test(); console.log('WINDOWS_PASS '+label); }
      catch(error) { faults.push(label+' '+error.message); console.log('WINDOWS_FAIL '+label+' '+error.message); }
    };
    let found;
    let opened;
    await check('search_navigation',async()=>{
      const youtube=await run(sentence,'approve',opts);
      assert.ok(youtube.task,youtube.turn.errorCode);
      found=youtube.task.steps[0].verifiedResult;
      assert.ok(found?.videos?.length>=2);
      opened=youtube.task.steps.at(-1).verifiedResult;
      assert.equal(opened?.browser,'brave');
      assert.ok(found.videos.some(video=>video.url===opened.url));
      assert.equal(youtube.turn.errorCode,'PLAYBACK_NOT_VERIFIED');
      assert.equal(youtube.task.steps.length,2);
    });
    let channel;
    await check('channel_uploads',async()=>{
      const search=await run('Tìm video của Trực Tiếp Game trên YouTube.','approve',{...opts,allowCodes:['youtube_entities']});
      channel=search.task?.steps[0]?.verifiedResult;
      assert.ok(channel?.videos?.length>=2,search.turn.errorCode??'no owner-scoped uploads');
      assert.ok(channel.channel?.id);
      assert.ok(channel.videos.every(video=>video.channelId===channel.channel.id));
    });
    const list=channel?.videos?.length ? channel : found;
    await check('followup_second',async()=>{
      assert.ok(list?.videos?.length>=2,'No verified list to test');
      const follow=await run('Mở video thứ hai.','approve',{...opts,allowCodes:['browser_open_in']});
      const selection=follow.task?.steps[0]?.verifiedResult;
      assert.equal(selection?.url,list.videos[1].url,follow.turn.errorCode??'wrong URL');
      assert.equal(follow.task.steps.length,1);
      opened=selection;
    });
    await check('correction_deny',async()=>{
      assert.ok(list?.videos?.length>=2 && opened?.url);
      const follow=await run('Thôi, chọn ngẫu nhiên cái khác trong cùng danh sách đi.','deny',opts);
      assert.equal(follow.turn.errorCode,'DENIED');
      const url=follow.turn.tool.arguments.url;
      assert.ok(list.videos.some(video=>video.url===url));
      assert.notEqual(url,opened.url);
      assert.equal(follow.turn.tool.execution,null);
    });
    await check('negation',async()=>{
      const search=await run('Đừng mở video, chỉ tìm video về cách làm vườn trên ban công.','approve',{...opts,allowCodes:['youtube_entities']});
      assert.ok(search.task,search.turn.errorCode);
      assert.ok(search.task.steps.every(step=>step.code==='youtube_entities'));
      assert.equal(search.task.steps[0].state,'SUCCEEDED');
    });
    for (const [content,code] of [
      ['Pin máy tôi còn bao nhiêu?', 'get_battery_information'],
      ['Máy tôi đang dùng bao nhiêu RAM?', 'get_system_metrics']
    ]) {
      await check(code,async()=>{
        const status=await run(content,'approve',{...opts,allowCodes:[code]});
        assert.equal(status.task?.steps[0]?.code,code,status.turn.errorCode);
        assert.ok(status.task.steps[0].verifiedResult);
        assert.ok(status.turn.inputTokens>0);
      });
    }
    if(faults.length) throw Error(faults.join('\n'));
  }finally{
    clearTimeout(budgetDeadline);
    try{await stopAgent(agent)}finally{await stop(server)}
    console.log('TEST_LOGS '+h.testRun);
  }
}
main().then(()=>finish(0)).catch(error=>{console.error(error);finish(1)});