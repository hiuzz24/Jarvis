const assert = require('node:assert/strict');
const { spawn, spawnSync } = require('node:child_process');
const { once } = require('node:events');
const net = require('node:net');
const fs = require('node:fs');
const path = require('node:path');
const { randomUUID } = require('node:crypto');
const { setTimeout: delay } = require('node:timers/promises');
const pty = require('node-pty');

function createWindowsHarness(session, hostname) {
  assert.equal(process.platform, 'win32', 'This E2E uses a Windows Agent and ConPTY.');
  const root = path.resolve(__dirname, '..', '..');
  const local = path.join(root, '.local');
  const webRoot = path.join(root, 'jarvis-web');
  assert.ok(process.env.JAVA_HOME, 'Set JAVA_HOME for this run to a JDK 21 directory.');
  const java = path.join(process.env.JAVA_HOME, 'bin', 'java.exe');
  const serverPort = Number(process.env.JARVIS_E2E_SERVER_PORT ?? 18080);
  const webPort = Number(process.env.JARVIS_E2E_WEB_PORT ?? 14200);
  for (const port of [serverPort, webPort]) assert.ok(Number.isInteger(port) && port > 0 && port <= 65535);
  assert.notEqual(serverPort, webPort);
  const base = 'http://127.0.0.1:' + serverPort;
  const webUrl = 'http://127.0.0.1:' + webPort;
  const databasePassword = process.env.JARVIS_E2E_DB_PASSWORD;
  assert.ok(databasePassword, 'Set JARVIS_E2E_DB_PASSWORD for a dedicated PostgreSQL test instance.');
  const databasePort = Number(process.env.JARVIS_E2E_DB_PORT ?? 55433);
  assert.ok(Number.isInteger(databasePort) && databasePort > 0 && databasePort <= 65535);
  const schema = session + '_e2e_' + randomUUID().replaceAll('-', '');
  const { QWEN_API_KEY, QWEN_TTS_API_KEY, DASHSCOPE_API_KEY, OPENROUTER_API_KEY, GEMINI_API_KEY, GOOGLE_API_KEY, ...childEnv } = process.env;
  const dbEnv = {
    ...childEnv,
    QWEN_API_KEY,
    ...(QWEN_TTS_API_KEY ? { QWEN_TTS_API_KEY } : {}),
    SPRING_DATASOURCE_URL: 'jdbc:postgresql://127.0.0.1:' + databasePort + '/jarvis?currentSchema=' + schema,
    SPRING_DATASOURCE_USERNAME: 'jarvis',
    SPRING_DATASOURCE_PASSWORD: databasePassword,
    SPRING_FLYWAY_SCHEMAS: schema,
    JARVIS_BROWSER_ORIGINS: webUrl + ',' + base + (process.env.JARVIS_E2E_DESKTOP === 'true' ? ',http://127.0.0.1:8080' : ''),
  };
  fs.mkdirSync(local, { recursive: true });
  const testRun = fs.mkdtempSync(path.join(local, 'e2e-' + session + '-'));
  const state = path.join(testRun, 'agent-state');

  function start(executable, args, cwd, env, logName) {
    const log = fs.openSync(path.join(testRun, logName), 'w');
    const child = spawn(executable, args, { cwd, env, windowsHide: true, stdio: ['ignore', log, log] });
    fs.closeSync(log);
    return child;
  }

  function startServer(index) {
    return start(java, ['-jar', path.join(root, 'jarvis-server/target/jarvis-server-0.0.1.jar'),
      '--server.port=' + serverPort], root, dbEnv, 'server-' + index + '.log');
  }

  function startWeb() {
    const proxy = path.join(testRun, 'proxy.conf.json');
    fs.writeFileSync(proxy, JSON.stringify({ '/api/**': { target: base } }));
    return start(process.execPath, [path.join(webRoot, 'node_modules/@angular/cli/bin/ng.js'), 'serve',
      '--port', String(webPort), '--proxy-config', proxy], webRoot, childEnv, 'web.log');
  }

  function startAgent(directory) {
    const terminal = pty.spawn(java, ['-Djarvis.agent.port=' + serverPort, '-jar',
      path.join(root, 'jarvis-agent/target/jarvis-agent-0.0.1.jar')], {
      name: 'xterm-256color', cols: 120, rows: 25, cwd: root,
      env: { ...childEnv, JARVIS_AGENT_STATE_DIR: directory, COMPUTERNAME: hostname },
    });
    let output = '';
    let ended = false;
    terminal.onData((text) => { output += text; });
    terminal.onExit(() => { ended = true; });
    return { terminal, output: () => output, ended: () => ended };
  }

  async function waitHttp(url, child) {
    await until(async () => {
      assert.equal(child.exitCode, null, 'Process exited while serving ' + url + ' (logs in ' + testRun + ')');
      const response = await fetch(url).catch(() => null);
      return response?.ok;
    }, url, 45_000);
  }

  const assertPortsFree = () => Promise.all([assertFree(serverPort), assertFree(webPort)]);
  return { base, webUrl, testRun, state, startServer, startWeb, startAgent, waitHttp, assertPortsFree };
}

async function stop(child) {
  if (!child || child.exitCode !== null || child.signalCode !== null) return;
  const done = once(child, 'exit');
  child.kill();
  await Promise.race([done, delay(5000).then(() => {
    if (child.exitCode === null && child.signalCode === null) throw Error('Process did not stop');
  })]);
}

async function stopAgent(agent) {
  if (agent && !agent.ended()) {
    agent.terminal.write('\x03');
    await until(agent.ended, 'Agent exit after Ctrl+C', 7000);
  }
}

async function until(check, label, ms = 20_000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    if (await check()) return;
    await delay(180);
  }
  throw Error('Timed out waiting for ' + label);
}

async function assertFree(port) {
  const listener = net.createServer();
  listener.listen(port, '127.0.0.1');
  await once(listener, 'listening');
  await new Promise((resolve, reject) => listener.close((error) => error ? reject(error) : resolve()));
}

function finish(code) {
  // ConPTY may retain a native handle after all child processes have stopped.
  process.stdout.write('', () => process.stderr.write('', () => process.exit(code)));
}

function notepadProcesses() {
  // Only read process metadata from the current Windows session. No window is modified or closed.
  const command = [
    '$sessionId=(Get-Process -Id $PID).SessionId',
    '$items=@(Get-Process -Name Notepad -ErrorAction SilentlyContinue | Where-Object SessionId -eq $sessionId',
    "| Select-Object Id,SessionId,@{Name='WindowHandle';Expression={$_.MainWindowHandle.ToInt64().ToString()}},",
    "@{Name='StartedUtc';Expression={$_.StartTime.ToUniversalTime().ToString('o')}})",
    'ConvertTo-Json -InputObject $items -Compress',
  ].join('\n');
  const output = spawnSync('pwsh.exe', ['-NoProfile', '-Command', command], {
    windowsHide: true, encoding: 'utf8', timeout: 5000,
  });
  assert.equal(output.status, 0, output.error?.message ?? output.stderr);
  return JSON.parse(output.stdout.trim());
}

module.exports = { createWindowsHarness, stop, stopAgent, until, finish, notepadProcesses };
