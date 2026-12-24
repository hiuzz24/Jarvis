import assert from 'node:assert/strict';
import fs from 'node:fs';
import { registerHooks } from 'node:module';
import path from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

registerHooks({
  resolve(specifier, context, nextResolve) {
    if (
      (specifier.startsWith('.') || specifier.startsWith('file:')) &&
      !/\.[a-z0-9]+$/i.test(specifier)
    ) {
      return nextResolve(`${specifier}.ts`, context);
    }
    return nextResolve(specifier, context);
  },
});

const transcriptMod = await import('../chat/transcript-model.ts');
const {
  reconcilePendingSend,
  reconcilePendingSendOnConversationChange,
} = transcriptMod;

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const jarvisWebApp = path.resolve(__dirname, '../..');

function readAppRel(relPath: string): string {
  return fs.readFileSync(path.join(jarvisWebApp, relPath), 'utf8');
}

function walkAppFiles(dir: string): string[] {
  const out: string[] = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) out.push(...walkAppFiles(full));
    else out.push(path.relative(jarvisWebApp, full).replace(/\\/g, '/'));
  }
  return out;
}

test('reconcilePendingSendOnConversationChange prevents first-message Sending flicker while still clearing genuine switches', () => {
  const basePending = {
    localId: 'loc-1',
    conversationId: null,
    content: 'Mở nhạc nhẹ trên Brave',
    state: 'sending' as const,
    createdAt: 1000,
    knownTurnIds: [] as readonly string[],
  };

  // Adopting newly created conversation during active send preserves pendingSend.
  const adopted = reconcilePendingSendOnConversationChange(
    basePending,
    null,
    'conv-new-1',
    true,
  );
  assert.ok(adopted !== null);
  assert.equal(adopted.conversationId, 'conv-new-1');
  assert.equal(adopted.state, 'sending');

  // Once the real turn arrives under the adopted conversationId, reconcilePendingSend clears cleanly.
  assert.equal(
    reconcilePendingSend(adopted, [{ id: 't-new', input: 'Mở nhạc nhẹ trên Brave' }], 'conv-new-1'),
    null,
  );

  // If NOT sending (idle transition) or switching between existing threads or clearing to null -> clears.
  assert.equal(
    reconcilePendingSendOnConversationChange(basePending, null, 'conv-new-1', false),
    null,
  );
  assert.equal(
    reconcilePendingSendOnConversationChange(
      { ...basePending, conversationId: 'conv-1' },
      'conv-1',
      'conv-2',
      true,
    ),
    null,
  );
  assert.equal(
    reconcilePendingSendOnConversationChange(
      { ...basePending, conversationId: 'conv-1' },
      'conv-1',
      null,
      false,
    ),
    null,
  );
  assert.equal(
    reconcilePendingSendOnConversationChange(null, null, 'conv-new-1', true),
    null,
  );

  // Dashboard wires reconcilePendingSendOnConversationChange inside its activeConversationId effect.
  const dashTs = readAppRel('features/dashboard/dashboard.ts');
  assert.ok(dashTs.includes('reconcilePendingSendOnConversationChange'));
});

test('all 13 verified dead UI files are removed and zero active files reference deleted selectors or modules', () => {
  const deletedFiles = [
    'features/tools/tool-panel.ts',
    'features/tools/tool-panel.html',
    'features/tools/tool-panel.scss',
    'features/history/history.ts',
    'shared/error-state.ts',
    'shared/ui/nexa-dialog.ts',
    'features/chat/chat.ts',
    'features/focus/conversation-drawer.ts',
    'shared/ui/nexa-drawer.ts',
    'shared/empty-state.ts',
    'features/tools/approval-dialog.ts',
    'features/tools/consent-dialog.ts',
    'shared/execution-card.ts',
  ];

  for (const rel of deletedFiles) {
    assert.equal(
      fs.existsSync(path.join(jarvisWebApp, rel)),
      false,
      `Expected deleted dead file to be absent: ${rel}`,
    );
  }

  // Devices component is actively embedded inside settings-devices and must remain.
  assert.equal(fs.existsSync(path.join(jarvisWebApp, 'features/devices/devices.ts')), true);

  const forbiddenRefs = [
    'jarvis-tool-panel',
    'jarvis-history',
    'jarvis-error-state',
    'nexa-dialog',
    'jarvis-chat',
    'nexa-conversation-drawer',
    'nexa-drawer',
    'jarvis-empty-state',
    'jarvis-approval-dialog',
    'nexa-consent-dialog',
    'jarvis-execution-card',
  ];

  const activeFiles = walkAppFiles(jarvisWebApp).filter(
    (rel) => !rel.includes('__tests__/') && /\.(ts|html|scss)$/.test(rel),
  );
  for (const rel of activeFiles) {
    const content = readAppRel(rel);
    for (const sym of forbiddenRefs) {
      assert.equal(
        content.includes(sym),
        false,
        `Active file ${rel} still references deleted symbol ${sym}`,
      );
    }
  }
});

test('owner-layout is decomposed into history sheet/header/connection-indicator with hover+focus visibility and token compliance', () => {
  for (const rel of [
    'layout/connection-indicator.ts',
    'layout/history-sheet.ts',
    'layout/owner-header.ts',
  ]) {
    assert.equal(fs.existsSync(path.join(jarvisWebApp, rel)), true, `Missing split layout file: ${rel}`);
  }

  const layoutTs = readAppRel('layout/owner-layout.ts');
  assert.ok(layoutTs.includes('NexaHistorySheetComponent'));
  assert.ok(layoutTs.includes('NexaOwnerHeaderComponent'));
  assert.ok(
    layoutTs.split('\n').length < 520,
    `owner-layout.ts should stay concise after splitting (got ${layoutTs.split('\n').length} lines)`,
  );

  // Hover actions also reveal on keyboard focus.
  const historyTs = readAppRel('layout/history-sheet.ts');
  assert.ok(historyTs.includes('.conv-row:hover .conv-delete'));
  assert.ok(historyTs.includes('.conv-row:focus-within .conv-delete'));

  const dashScss = readAppRel('features/dashboard/dashboard.scss');
  assert.ok(dashScss.includes('.journal-entry'));
  assert.ok(dashScss.includes('button:focus-visible'));

  const composerTs = readAppRel('shared/ui/nexa-composer.ts');
  assert.ok(composerTs.includes('.send-btn:focus-visible'));

  // Active non-artwork component/style files contain no hardcoded hex colors.
  const exempt = /^(core\/design\/design-tokens\.ts|core\/__tests__\/|features\/skydive\/)/;
  for (const rel of walkAppFiles(jarvisWebApp)) {
    if (exempt.test(rel) || !/\.(ts|scss)$/.test(rel)) continue;
    const text = readAppRel(rel);
    const hex = text.match(/#[0-9a-fA-F]{3,8}\b/g);
    assert.equal(hex, null, `Found unexpected hex color(s) in ${rel}: ${hex?.join(', ')}`);
  }

  // Ambient voice notice uses pure Vietnamese without stray "offline".
  const ambVoice = readAppRel('features/ambient/ambient-voice.ts');
  assert.equal(ambVoice.includes('tiếng Việt offline'), false);
});

test('four tabs, guarded settings, history and a single orb preserve access without a rail', () => {
  const owner = readAppRel('layout/owner-layout.ts');
  const header = readAppRel('layout/owner-header.ts');
  const shell = readAppRel('features/ambient/ambient-shell.ts');
  assert.doesNotMatch(owner, /nx-sidebar|sidebar-rail/);
  assert.match(header, /<nexa-connection-indicator/);
  for (const id of ['history-drawer-btn', 'open-settings-btn']) {
    assert.ok(header.includes('id="' + id + '"'), id);
  }
  for (const route of ['chung']) assert.ok(header.includes('routerLink="/settings/' + route + '"'));
  assert.match(readAppRel('core/navigation/nexa-routes.ts'), /quyen/);
  const settings = readAppRel('features/settings/settings.ts');
  const history = readAppRel('layout/history-sheet.ts');
  assert.match(settings,/id="open-devices-btn" routerLink="\/settings\/thiet-bi"/);
  assert.match(history,/id="new-chat-btn"/);
  assert.match(readAppRel('app.routes.ts'), /canActivate: \[ownerGuard\]/);
  assert.match(readAppRel('features/dashboard/dashboard.html'), /<router-outlet/);
  assert.doesNotMatch(settings + history, /<dialog nexaSheet/);
  assert.match(readAppRel('shared/ui/sheet.ts'), /\.showModal\(\)/);
  assert.match(shell, /<nexa-orb/);
  assert.match(shell, /\(pointerdown\)="press\(\$event\)"/);
  assert.match(shell, /this\.state\.startAmbientDrag\(\)/);
  assert.match(shell, /this\.deck\.open\.set\(true\)/);
});
