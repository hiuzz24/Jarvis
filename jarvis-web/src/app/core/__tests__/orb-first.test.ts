import assert from 'node:assert/strict';
import fs from 'node:fs';
import { test } from 'node:test';
import { orbPhase, isDrag, snapOrb } from '../../features/ambient/orb-model.ts';
import { sanitizeAmbientText } from '../../features/ambient/ambient-model.ts';
import { approvalShortcut } from '../design/command-surface.ts';
import { describeTaskErrorCode } from '../chat/task-summary-model.ts';

const idle = { decision:false,task:undefined,running:false,listening:false,thinking:false,error:false };
test('the seven orb visuals preserve real approval and privacy precedence', () => {
  assert.equal(orbPhase(idle),'idle');
  assert.equal(orbPhase({...idle,listening:true}),'listening');
  assert.equal(orbPhase({...idle,thinking:true}),'thinking');
  assert.equal(orbPhase({...idle,error:true}),'error');
  assert.equal(orbPhase({...idle,running:true,thinking:true}),'executing');
  for (const task of ['WAITING_USER','PRIVATE','UAC_SECURE_DESKTOP']) {
    assert.equal(orbPhase({...idle,running:true,task}),'private');
    assert.equal(orbPhase({...idle,running:true,decision:true,task}),'approval');
  }
  assert.match(describeTaskErrorCode('UAC_SECURE_DESKTOP') ?? '', /UAC/);
  assert.match(describeTaskErrorCode('CLARIFICATION_LIMIT') ?? '', /dừng hỏi thêm/);
  assert.match(describeTaskErrorCode('NATIVE_OBSERVATION_REQUIRED') ?? '', /quan sát lại/);
});
test('5px radial drag threshold and near-edge snapping do not move a centered click', () => {
  assert.equal(isDrag(2,4),false);
  assert.equal(isDrag(-3,4),true);
  assert.equal(isDrag(5,0),true);
  assert.equal(snapOrb(64,840,false),64);
  assert.equal(snapOrb(64,840,true),52);
  assert.equal(snapOrb(775,840,true),788);
  assert.equal(snapOrb(405,840,true),405);
  assert.equal(snapOrb(405,104,true),52);
});
test('Enter and Esc are opt-in card-only shortcuts, never active with IME, modifiers, repeat or stale focus', () => {
  const key = {key:'Enter',altKey:false,shiftKey:false,ctrlKey:false,metaKey:false,repeat:false,isComposing:false,defaultPrevented:false};
  const card = fs.readFileSync(new URL('../../features/tools/approval-card.ts',import.meta.url),'utf8');
  assert.match(card, /const plainKeys = this\.compact\(\) &&/);
  const dashboard = fs.readFileSync(new URL('../../features/dashboard/dashboard.html',import.meta.url),'utf8');
  assert.match(dashboard, /\[compact\]="!deck\.open\(\)"/);
  for (const [input,result] of [['Enter',true],['Escape',false]] as const) {
    const e = {...key,key:input};
    assert.equal(approvalShortcut(e,true,true), result);
    assert.equal(approvalShortcut(e,true,false), null);
    assert.equal(approvalShortcut(e,false,true), null);
    for (const flag of ['altKey','ctrlKey','metaKey','shiftKey','repeat','isComposing','defaultPrevented']) {
      assert.equal(approvalShortcut({...e,[flag]:true},true,true),null);
    }
  }
});
test('short answers break only at a word boundary and strip technical payloads', () => {
  assert.equal(sanitizeAmbientText('Một câu trả lời đủ dài để rút gọn.', 'Xem thêm', 13), 'Một câu trả…');
  assert.equal(sanitizeAmbientText('QUOTA_EXHAUSTED {"id":2}', 'Xem thêm', 13), 'Xem thêm');
});
test('native startup has transparent Skydive host windows with same-origin guard and global hotkeys', () => {
  const read = (file:string) => fs.readFileSync(new URL(file,import.meta.url),'utf8');
  const rust = read('../../../../../jarvis-desktop/src-tauri/src/main.rs');
  assert.equal(rust.split('WebviewWindowBuilder::new(').length - 1, 2);
  for (const token of ['.decorations(false)', '.transparent(true)', '.always_on_top(true)', '.shadow(false)',
    '.content_protected(false)', 'same_origin_guard', 'WEBVIEW2_DEFAULT_BACKGROUND_COLOR', 'Color(0, 0, 0, 0)']) assert.ok(rust.includes(token), token);
  assert.doesNotMatch(rust,/global_shortcut/);
  const tray = read('../../../../../jarvis-desktop/src-tauri/src/tray_host.rs');
  assert.match(tray, /MOD_CONTROL \| MOD_NOREPEAT/);
  assert.match(tray, /Action::Toggle/);
  assert.match(tray, /Action::ToggleText/);
  assert.match(read('../../features/auth/owner-form.ts'),/\.showAuthWindow\(\)/);
});
test('preview has no backend proxy and cannot launch the installed runtime', () => {
  const read = (file:string) => fs.readFileSync(new URL(file,import.meta.url),'utf8');
  assert.deepEqual(JSON.parse(read('../../../../proxy.offline.json')), {});
  const config = JSON.parse(read('../../../../angular.json')).projects['jarvis-web'].architect;
  assert.equal(config.build.options.browser, 'src/main.ts');
  assert.equal(config.build.configurations['orb-preview'].browser, 'src/orb-preview.ts');
  assert.equal(Object.hasOwn(config, 'serve'), false);
  const pkg = JSON.parse(read('../../../../package.json'));
  assert.equal(Object.hasOwn(pkg.scripts, 'start'), false);
  assert.equal(pkg.scripts.build, 'ng build');
  const preview = read('../../../../preview-orb.ps1');
  assert.match(preview, /build --configuration orb-preview/);
  assert.match(preview, /-- --orb-preview/);
  const gateway = read('../../../../../jarvis-desktop/src-tauri/src/gateway.rs');
  assert.match(gateway, /crate::preview\(\) \|\| state.ready/);
  assert.match(read('../../../../../jarvis-desktop/src-tauri/src/main.rs'),/cfg!\(debug_assertions\)/);
});
