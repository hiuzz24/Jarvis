const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { spawn } = require('node:child_process');
const { randomUUID } = require('node:crypto');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');

const root = path.resolve(__dirname, '..', '..');
const state = process.env.JARVIS_AGENT_STATE_DIR;
const h = createWindowsHarness('s082launcher', 'JARVIS-S082-TEST');
assert.ok(state?.startsWith(path.join(root, '.local') + path.sep));
assert.notEqual(h.base, 'http://127.0.0.1:8081');
assert.notEqual(h.webUrl, 'http://127.0.0.1:4200');

async function bootstrap() {
  // Use the launcher's actual test database rather than the regression harness's per-run schema.
  const jar = path.join(root, 'jarvis-server/target/jarvis-server-0.0.1.jar');
  const server = spawn(path.join(process.env.JAVA_HOME, 'bin/java.exe'),
    ['-jar', jar, '--server.port=' + new URL(h.base).port], { cwd: root, windowsHide: true, stdio: 'ignore',
      env: { ...process.env, JARVIS_BROWSER_ORIGINS: h.base + ',' + h.webUrl } });
  let agent;
  let cookie;
  try {
    await h.waitHttp(h.base + '/api/v1/health', server);
    async function post(route, body) {
      const headers = { Origin: h.base, ...(cookie ? { Cookie: cookie } : {}) };
      const response = await fetch(h.base + '/api/v1/auth/csrf', { headers });
      assert.equal(response.status, 200, 'CSRF for ' + route);
      cookie = response.headers.get('set-cookie')?.split(';')[0] ?? cookie;
      const csrf = await response.json();
      headers[csrf.headerName] = csrf.token;
      headers.Cookie = cookie;
      if (body) headers['Content-Type'] = 'application/json';
      const result = await fetch(h.base + '/api/v1' + route, { method: 'POST', headers,
        body: body ? JSON.stringify(body) : undefined });
      cookie = result.headers.get('set-cookie')?.split(';')[0] ?? cookie;
      return result;
    }
    const owner = { username: 'session082-test', password: process.env.JARVIS_E2E_OWNER_PASSWORD ?? randomUUID() };
    const setup = await post('/setup/owner', owner);
    assert.ok([201, 409].includes(setup.status), 'Owner setup HTTP ' + setup.status);
    assert.equal((await post('/auth/login', owner)).status, 200);
    const pairing = await post('/devices/pair/start');
    assert.equal(pairing.status, 201);
    const code = (await pairing.json()).code;
    agent = h.startAgent(state);
    await until(() => agent.output().includes('Pairing code:'), 'test pairing prompt');
    agent.terminal.write(code + '\r');
    await until(() => agent.output().includes('Heartbeat acknowledged'), 'test credential established');
  } finally {
    await stopAgent(agent);
    await stop(server);
  }
}

async function main() {
  if (!fs.existsSync(path.join(state, 'agent-credential.dpapi'))) await bootstrap();
  console.log('ISOLATED_PAIRING_READY');
}
main().then(() => finish(0)).catch(error => { console.error(error); finish(1); });
