const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { randomUUID } = require('node:crypto');
const { execFileSync } = require('node:child_process');
const { chromium } = require('playwright-core');
const { createWindowsHarness, stop, stopAgent, until, finish } = require('./windows-harness.cjs');
const h = createWindowsHarness('apps', 'HIU-APPLICATIONS-E2E');
const fixtureName = 'JARVIS-App-Test-' + randomUUID();
const ps = script => execFileSync('powershell.exe', ['-NoProfile', '-NonInteractive', '-EncodedCommand',
    Buffer.from("$ProgressPreference='SilentlyContinue'\n" + script, 'utf16le').toString('base64')], { encoding: 'utf8', windowsHide: true, timeout: 15000 }).trim();
const quote = value => "'" + value.replaceAll("'", "''") + "'";
const programs = ps("[Environment]::GetFolderPath('Programs')");
const fixture = path.join(programs, fixtureName);
const portableDir = path.join(h.testRun, 'portable');
let server, web, browser, agent;
async function main() {
    await h.assertPortsFree();
    try {
        fs.mkdirSync(portableDir);
        fs.mkdirSync(fixture);
        const portable = path.join(portableDir, 'JarvisTestApp.exe');
        fs.copyFileSync('C:/Windows/System32/notepad.exe', portable);
        for (const index of [1, 2]) {
            const folder = path.join(fixture, 'Choice' + index);
            fs.mkdirSync(folder);
            const target = path.join(portableDir, 'Choice' + index + '.exe');
            fs.copyFileSync('C:/Windows/System32/notepad.exe', target);
            ps("$w=New-Object -ComObject WScript.Shell;$s=$w.CreateShortcut(" + quote(path.join(folder, 'Ambiguous Tool.lnk'))
                + ");$s.TargetPath=" + quote(target) + ";$s.Save()");
        }
        ps("$w=New-Object -ComObject WScript.Shell\n" +
            "foreach($n in @('Duplicate A','Duplicate B')){$s=$w.CreateShortcut((Join-Path " + quote(fixture) + " ($n+'.lnk')));$s.TargetPath=" + quote(portable) + ";$s.Save()}\n" +
            "$s=$w.CreateShortcut((Join-Path " + quote(fixture) + " 'Broken App.lnk'));$s.TargetPath=" + quote(path.join(portableDir, 'Missing.exe')) + ";$s.Save()\n" +
            "$s=$w.CreateShortcut((Join-Path " + quote(fixture) + " 'Dangerous App.lnk'));$s.TargetPath='C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe';$s.Arguments='-NoProfile';$s.Save()");
        server = h.startServer(1);
        web = h.startWeb();
        await Promise.all([h.waitHttp(h.base + '/api/v1/health', server), h.waitHttp(h.webUrl, web)]);
        browser = await chromium.launch({ executablePath: 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe', headless: false });
        const page = await browser.newPage({ viewport: { width: 1366, height: 768 } });
        const errors = [];
        page.on('pageerror', error => errors.push(error.message));
        const nav = name => page.getByRole('navigation', { name: 'Main navigation' }).getByRole('link', { name, exact: true });
        const password = randomUUID();
        const login = async () => { await page.getByLabel('Username').fill('apps-owner'); await page.getByLabel('Password', { exact: true }).fill(password); };
        async function api(method, endpoint, data, key) {
            const headers = { Origin: h.webUrl };
            if (method !== 'GET') {
                const csrf = await page.request.get(h.webUrl + '/api/v1/auth/csrf').then(r => r.json());
                headers[csrf.headerName] = csrf.token;
            }
            if (key)
                headers['Idempotency-Key'] = key;
            const response = await page.request.fetch(h.webUrl + '/api/v1' + endpoint, { method, data, headers });
            return { status: response.status(), body: await response.json() };
        }
        await page.goto(h.webUrl);
        await page.waitForURL('**/setup');
        await login();
        await page.getByRole('button', { name: 'Create Owner' }).click();
        await page.waitForURL('**/login');
        await login();
        await page.getByRole('button', { name: 'Sign in' }).click();
        await nav('Devices').click();
        await page.getByRole('button', { name: 'Add Device' }).click();
        const pairing = page.getByRole('dialog', { name: 'Pair a Desktop Agent' });
        const code = (await pairing.getByLabel('Pairing code').textContent()).trim();
        agent = h.startAgent(h.state);
        await until(() => agent.output().includes('Pairing code:'), 'pairing');
        agent.terminal.write(code + '\r');
        await until(() => agent.output().includes('Heartbeat acknowledged'), 'heartbeat');
        await pairing.getByRole('button', { name: 'Close' }).click();
        const device = (await api('GET', '/devices')).body[0].id;
        const endpoint = '/devices/' + device + '/applications';
        async function catalog(refresh = false, portablePath) {
            if (refresh)
                assert.equal((await api('POST', endpoint + '/refresh', { portablePath })).status, 200);
            let value;
            await until(async () => { const result = await api('GET', endpoint); assert.equal(result.status, 200); value = result.body; return !value.loading; }, 'real discovery', 110000);
            assert.equal(value.error, null);
            return value.applications;
        }
        await nav('Công cụ').click();
        await page.getByRole('heading', { name: 'Ứng dụng đã cài đặt', exact: true }).waitFor();
        let apps = await catalog();
        assert.equal(apps.filter(app => app.name === 'Ambiguous Tool').length, 2);
        await page.getByText('Đang cập nhật ứng dụng…', { exact: true }).waitFor({ state: 'hidden', timeout: 110000 });
        console.log('DISCOVERY ' + JSON.stringify({ total: apps.length, ordinary: apps.filter(a => a.autoEligible).length, packaged: apps.filter(a => a.mechanism === 'AUMID').length, sources: [...new Set(apps.map(a => a.source))] }));
        console.log('APPS ' + JSON.stringify(apps.filter(a => /Edge|IntelliJ|Code|Notepad/i.test(a.name)).map(a => ({ name: a.name, available: a.available, auto: a.autoEligible, reason: a.reason }))));
        assert.ok(apps.length > 10);
        const duplicate = apps.filter(a => a.target.toLowerCase() === portable.toLowerCase());
        assert.equal(duplicate.length, 1);
        assert.ok(!apps.find(a => a.name === 'Broken App').available);
        assert.ok(!apps.find(a => a.name === 'Dangerous App').available);
        await page.getByLabel('Tìm kiếm ứng dụng').fill(duplicate[0].name);
        assert.equal(await page.locator('.app').count(), 1);
        await page.getByLabel('Tìm kiếm ứng dụng').fill('');
        for (const [width, height] of [[1366, 768], [1728, 960]]) {
            await page.setViewportSize({ width, height });
            assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
        }
        const policy = '/devices/' + device + '/permissions/open_application/policy';
        const initialPermissions = (await api('GET', '/devices/' + device + '/permissions')).body;
        assert.equal(initialPermissions.find(item => item.toolCode === 'open_application').mode, 'ALWAYS_ASK');
        await api('PUT', policy, { mode: 'ALWAYS_ASK' });
        const request = app => api('POST', '/tool-requests', { deviceId: device, toolCode: 'open_application', arguments: { applicationId: app.id, fingerprint: app.fingerprint } }, randomUUID());
        assert.equal((await api('POST', '/tool-requests', { deviceId: device, toolCode: 'open_application',
            arguments: { applicationId: duplicate[0].id, fingerprint: duplicate[0].fingerprint, command: 'calc.exe & whoami' } }, randomUUID())).status, 400);
        async function complete(id) { let result; await until(async () => { result = (await api('GET', '/tool-requests/' + id)).body; return ['SUCCEEDED', 'FAILED', 'DENIED', 'CANCELLED', 'UNCERTAIN', 'EXPIRED'].includes(result.status); }, 'tool result', 30000); return result; }
        const ordinary = apps.find(a => a.autoEligible && /Microsoft Edge/i.test(a.name)) ?? apps.find(a => a.autoEligible && /IntelliJ|Visual Studio Code/i.test(a.name));
        assert.ok(ordinary, 'Installed signed ordinary application required');
        let result = await request(ordinary);
        assert.equal(result.body.status, 'PENDING_APPROVAL');
        await api('POST', '/approvals/' + result.body.approval.id + '/deny');
        const denied = await complete(result.body.id);
        assert.equal(denied.status, 'DENIED');
        assert.equal(denied.execution, null);
        result = await request(ordinary);
        await api('POST', '/approvals/' + result.body.approval.id + '/approve');
        const manual = await complete(result.body.id);
        assert.equal(manual.status, 'SUCCEEDED', JSON.stringify(manual));
        console.log('MANUAL ' + JSON.stringify({ name: ordinary.name, id: ordinary.id, pid: manual.execution.output.processId }));
        const packaged = apps.find(app => app.available && app.mechanism === 'AUMID' && /Calculator/i.test(app.name));
        if (packaged) {
            const proposal = await request(packaged);
            assert.equal(proposal.body.status, 'PENDING_APPROVAL');
            assert.equal(proposal.body.riskLevel, 'HIGH');
            assert.equal(proposal.body.application.name, packaged.name);
            await api('POST', '/approvals/' + proposal.body.approval.id + '/approve');
            const activated = await complete(proposal.body.id);
            assert.equal(activated.status, 'SUCCEEDED', JSON.stringify(activated));
            console.log('PACKAGED ' + JSON.stringify({ name: packaged.name, aumid: packaged.target,
                pid: activated.execution.output.processId }));
        }
        await page.locator('jarvis-installed-applications > section > details > summary').click();
        page.once('dialog', dialog => dialog.accept());
        await page.getByRole('button', { name: 'Tự mở ứng dụng thông thường', exact: true }).click();
        await until(async () => (await api('GET', '/devices/' + device + '/permissions')).body.find(p => p.toolCode === 'open_application').mode === 'TRUSTED_SCOPE', 'Owner auto-launch');
        await nav('Chat').click();
        await page.getByLabel('Conversation title').fill('Catalog Cloud routing');
        await page.getByRole('button', { name: 'New Conversation' }).click();
        await page.getByRole('heading', { name: 'Catalog Cloud routing', exact: true }).waitFor();
        await page.getByLabel('AI Model').selectOption('qwen-plus-character');
        const providers = (await api('GET', '/ai/providers/status')).body;
        assert.ok(providers.providers.find(item => item.model === 'qwen-plus-character').available);
        const conversation = new URL(page.url()).searchParams.get('conversation');
        const send = async (text) => {
            const before = (await api('GET', '/conversations/' + conversation + '/messages')).body.length;
            await page.getByLabel('Message', { exact: true }).fill(text);
            await page.getByRole('checkbox').check();
            await page.getByRole('button', { name: 'Send', exact: true }).click();
            let turn;
            await until(async () => { turn = (await api('GET', '/conversations/' + conversation + '/messages')).body[before]; return turn && ['SUCCEEDED', 'FAILED'].includes(turn.status); }, 'Cloud local routing', 110000);
            return turn;
        };
        const aliases = /Microsoft Edge/i.test(ordinary.name) ? ['Bật trình duyệt Edge.', 'Open Microsoft Edg.'] : /IntelliJ/i.test(ordinary.name) ? ['Mở IntelliJ cho tôi.', 'Mở IntelliJ IDEA.'] : ['Chạy VS Code.', 'Mở Visual Studio Code.'];
        for (const text of aliases) {
            const turn = await send(text);
            assert.equal(turn.model, 'qwen-plus-character');
            assert.equal(turn.tool?.status, 'SUCCEEDED', JSON.stringify(turn));
            assert.equal(turn.tool.trusted, true);
            assert.equal(turn.tool.approval, null);
            assert.equal(turn.tool.arguments.applicationId, ordinary.id);
            console.log('AUTO_CHAT ' + JSON.stringify({ text, name: ordinary.name, pid: turn.tool.execution.output.processId }));
        }
        const missing = await send('Mở JarvisApplicationDoesNotExist.');
        assert.equal(missing.tool, null);
        assert.match(missing.reply, /không tìm thấy/);
        const ambiguous = await send('Mở Ambiguous Tool.');
        assert.equal(ambiguous.tool, null);
        assert.match(ambiguous.reply, /Bạn muốn mở ứng dụng nào/);
        await api('PUT', policy, { mode: 'ALWAYS_ASK' });
        const revoked = await request(ordinary);
        assert.equal(revoked.body.status, 'PENDING_APPROVAL');
        await api('POST', '/approvals/' + revoked.body.approval.id + '/deny');
        await api('PUT', policy, { mode: 'TRUSTED_SCOPE' });
        const original = duplicate[0];
        fs.appendFileSync(portable, Buffer.from('JARVIS fixture identity mutation'));
        const stale = await request(original);
        assert.equal(stale.status, 201);
        if (stale.body.status === 'PENDING_APPROVAL')
            await api('POST', '/approvals/' + stale.body.approval.id + '/approve');
        const changed = await complete(stale.body.id);
        assert.equal(changed.status, 'FAILED');
        assert.equal(changed.errorCode, 'ACCESS_DENIED');
        const newFile = path.join(portableDir, 'NewPortable.exe');
        fs.copyFileSync('C:/Windows/System32/notepad.exe', newFile);
        apps = await catalog(true, newFile);
        const added = apps.find(a => a.target.toLowerCase() === newFile.toLowerCase());
        assert.ok(added);
        const newlyInstalled = await request(added);
        assert.equal(newlyInstalled.body.status, 'PENDING_APPROVAL');
        await api('POST', '/approvals/' + newlyInstalled.body.approval.id + '/deny');
        fs.unlinkSync(newFile);
        apps = await catalog(true);
        assert.equal(apps.find(a => a.id === added.id)?.available ?? false, false);
        console.log('PASS duplicates, broken/unsafe shortcuts, portable refresh/removal and identity mutation.');
        await stopAgent(agent);
        agent = undefined;
        assert.equal((await api('GET', endpoint)).status, 409);
        agent = h.startAgent(h.state);
        await until(() => agent.output().includes('Heartbeat acknowledged'), 'DPAPI reconnect');
        apps = await catalog();
        assert.ok(apps.length > 10);
        const acknowledgements = (agent.output().match(/Heartbeat acknowledged/g) || []).length;
        await stop(server);
        server = h.startServer(2);
        await h.waitHttp(h.base + '/api/v1/health', server);
        await until(() => (agent.output().match(/Heartbeat acknowledged/g) || []).length > acknowledgements, 'Agent reconnect after Server restart', 30000);
        apps = await catalog();
        assert.ok(apps.length > 10);
        const history = (await api('GET', '/tools/executions')).body;
        assert.ok(history.some(item => item.trusted && item.status === 'SUCCEEDED'));
        assert.deepEqual(errors, []);
        console.log('PASS offline/reconnect, history and Cloud routing with zero Qwen calls.');
        console.log('DYNAMIC APPLICATIONS WINDOWS PASS');
    }
    finally {
        if (agent && !agent.ended()) {
            try {
                await stopAgent(agent);
            }
            catch {
                agent.terminal.kill();
            }
        }
        await browser?.close();
        await Promise.all([stop(web), stop(server)]);
        if (path.dirname(fixture) === programs && path.basename(fixture) === fixtureName) {
            for (const index of [1, 2]) {
                const folder = path.join(fixture, 'Choice' + index);
                const link = path.join(folder, 'Ambiguous Tool.lnk');
                if (fs.existsSync(link))
                    fs.unlinkSync(link);
                if (fs.existsSync(folder))
                    fs.rmdirSync(folder);
            }
            for (const file of fs.readdirSync(fixture)) {
                if (!['Duplicate A.lnk', 'Duplicate B.lnk', 'Broken App.lnk', 'Dangerous App.lnk'].includes(file))
                    throw Error('Unexpected fixture');
                fs.unlinkSync(path.join(fixture, file));
            }
            fs.rmdirSync(fixture);
        }
    }
}
main().then(() => finish(0)).catch(error => { console.error(error); finish(1); });
