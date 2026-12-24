import test from 'node:test';
import assert from 'node:assert/strict';
import {createOwnership, safePrimitiveOrigin, safePrimitiveUrl} from '../nexa-browser/ownership.mjs';
import {domSnapshot, domClick, domType, domScroll, domMedia, runPrimitive} from '../nexa-browser/dom.mjs';

const until = () => Date.now() + 2000;

function makeEl({tag = 'button', type = '', attrs = {}, text = '', value = '', rect = {left: 10, top: 10, width: 100, height: 30, right: 110, bottom: 40}, form = null, disabled = false} = {}) {
  const el = {
    tagName: tag.toUpperCase(),
    type,
    disabled,
    readOnly: false,
    isConnected: true,
    innerText: text,
    textContent: text,
    value,
    clicked: false,
    focused: false,
    events: [],
    getAttribute(k) { return attrs[k] ?? (k === 'type' ? type : null); },
    getBoundingClientRect() { return rect; },
    checkVisibility() { return true; },
    closest(sel) {
      if (sel === 'form') return form;
      return null;
    },
    click() { this.clicked = true; },
    focus() { this.focused = true; },
    dispatchEvent(ev) { this.events.push(ev.type); }
  };
  return el;
}

function withMockDom({href, title = 'Wikipedia', elements = [], passwordInputs = [], preserveSnapshot = false}, fn) {
  const prev = {
    location: globalThis.location,
    document: globalThis.document,
    window: globalThis.window,
    innerWidth: globalThis.innerWidth,
    innerHeight: globalThis.innerHeight,
    __nexaSnapshot: globalThis.__nexaSnapshot
  };
  const u = new URL(href);
  const loc = { href: u.href, protocol: u.protocol, hostname: u.hostname, pathname: u.pathname };
  let scrollY = 0;
  const win = {
    get scrollY() { return scrollY; },
    innerHeight: 800,
    scrollBy(dx, dy) { scrollY = Math.max(0, scrollY + dy); },
    scrollTo(x, y) { scrollY = Math.max(0, y); }
  };
  const doc = {
    title,
    visibilityState: 'visible',
    documentElement: { scrollHeight: 3000 },
    querySelectorAll(sel) {
      if (sel === 'input[type="password"]') return passwordInputs;
      return elements;
    }
  };
  globalThis.location = loc;
  globalThis.document = doc;
  globalThis.window = win;
  globalThis.innerWidth = 1280;
  globalThis.innerHeight = 800;
  try {
    return fn({ loc, doc, win });
  } finally {
    globalThis.location = prev.location;
    globalThis.document = prev.document;
    globalThis.window = prev.window;
    globalThis.innerWidth = prev.innerWidth;
    globalThis.innerHeight = prev.innerHeight;
    if (!preserveSnapshot) globalThis.__nexaSnapshot = prev.__nexaSnapshot;
  }
}

function extensionFixture({grantedOrigins = ['https://vi.wikipedia.org/*']} = {}) {
  const rows = new Map();
  const events = {};
  const granted = new Set(grantedOrigins);
  const event = name => ({ addListener: fn => { events[name] = fn; }, removeListener: () => {} });
  let domHandlers = {};

  const api = {
    permissions: {
      contains: async ({origins = []}) => origins.every(o => granted.has(o)),
      onRemoved: event('permission')
    },
    tabs: {
      onRemoved: event('removed'), onUpdated: event('updated'),
      onReplaced: event('replaced'), onDetached: event('detached'), onAttached: event('attached'),
      get: async id => rows.get(id) || null
    },
    scripting: {
      executeScript: async ({target, func, args}) => {
        const t = rows.get(target.tabId);
        if (!t) return [];
        if (target.documentIds && !target.documentIds.includes(t.doc)) return [];
        if (func.name === 'sameDocument') {
          return [{ frameId: 0, documentId: t.doc, result: t.url === args[0] }];
        }
        const result = domHandlers.exec ? domHandlers.exec(t, func, args) : func(...args);
        return [{ frameId: 0, documentId: t.doc, result }];
      }
    }
  };
  const ownership = createOwnership(api, { family: 'brave', profileSessionId: 'dom-brave' });
  return { api, ownership, rows, events, granted, setExec: fn => { domHandlers.exec = fn; } };
}

test('safePrimitiveOrigin accepts public HTTPS and rejects HTTP/localhost/IP/private', () => {
  assert.equal(safePrimitiveOrigin('https://vi.wikipedia.org'), 'https://vi.wikipedia.org');
  assert.equal(safePrimitiveUrl('https://vi.wikipedia.org/wiki/Trang_Ch%C3%ADnh')?.origin, 'https://vi.wikipedia.org');
  for (const bad of [
    'http://vi.wikipedia.org',
    'https://localhost',
    'https://127.0.0.1',
    'https://intranet.local',
    'https://user:pass@example.com',
    'https://example.com:8443'
  ]) {
    assert.equal(safePrimitiveOrigin(bad), null, bad);
  }
});

test('domSnapshot stays <= 3500 bytes, truncates cleanly on 100+ refs, and never leaks input.value', () => {
  const elements = [
    makeEl({ tag: 'input', type: 'search', attrs: { 'aria-label': 'Tìm kiếm trên Wikipedia' }, value: 'SECRET_VALUE_MUST_NOT_APPEAR' })
  ];
  for (let i = 0; i < 100; i++) {
    elements.push(makeEl({ tag: 'a', attrs: { href: '/wiki/Item_' + i }, text: 'Bài viết nổi bật số ' + i + ' trên Wikipedia tiếng Việt' }));
  }
  withMockDom({ href: 'https://vi.wikipedia.org/wiki/Trang_Ch%C3%ADnh', title: 'Wikipedia', elements }, () => {
    const res = domSnapshot('brave', 'DOC_1234567890AB', 3500, 50);
    assert.equal(res.state, 'verified');
    assert.equal(res.data.status, 'OK');
    assert.equal(res.data.truncated, true);
    assert.ok(res.data.refs.length > 0 && res.data.refs.length <= 50);
    const jsonStr = JSON.stringify(res.data);
    assert.ok(new TextEncoder().encode(jsonStr).length <= 3500, 'Snapshot exceeded 3500 B: ' + new TextEncoder().encode(jsonStr).length);
    assert.ok(!jsonStr.includes('SECRET_VALUE_MUST_NOT_APPEAR'));
  });
});

test('sensitive pages and password/OTP/payment fields return PRIVATE or WAITING_USER without typing or clicking', () => {
  // 1. Sensitive URL (/login, /checkout) -> PRIVATE on snapshot
  for (const url of ['https://shop.example.com/login', 'https://shop.example.com/checkout/pay']) {
    withMockDom({ href: url, elements: [makeEl({ tag: 'button', text: 'Tiếp tục' })] }, () => {
      const res = domSnapshot('brave', 'DOC_SENSITIVE123');
      assert.equal(res.state, 'private');
      assert.equal(res.data.status, 'PRIVATE');
      assert.equal(res.data.refs.length, 0);
      assert.equal(res.data.snapshotId, '');
    });
  }

  // 2. Visible password input on otherwise normal URL -> PRIVATE on snapshot
  withMockDom({
    href: 'https://portal.example.com/home',
    elements: [makeEl({ tag: 'input', type: 'text', attrs: { name: 'user' } })],
    passwordInputs: [makeEl({ tag: 'input', type: 'password', attrs: { name: 'pw' } })]
  }, () => {
    const res = domSnapshot('brave', 'DOC_PW_PAGE12345');
    assert.equal(res.state, 'private');
    assert.equal(res.data.status, 'PRIVATE');
  });

  // 3. OTP input (autocomplete="one-time-code") -> skipped in snapshot AND blocked as WAITING_USER if targeted in domType
  const otpInput = makeEl({ tag: 'input', type: 'text', attrs: { autocomplete: 'one-time-code', placeholder: 'Nhập mã OTP' } });
  const cardInput = makeEl({ tag: 'input', type: 'text', attrs: { name: 'card_number', autocomplete: 'cc-number' } });
  const payBtn = makeEl({ tag: 'button', text: 'Thanh toán ngay', attrs: { 'data-testid': 'checkout-submit' } });
  withMockDom({ href: 'https://app.example.com/step2', elements: [otpInput, cardInput, payBtn] }, () => {
    const snap = domSnapshot('brave', 'DOC_OTP_12345678');
    assert.equal(snap.state, 'verified');
    assert.equal(snap.data.refs.length, 0, 'Sensitive fields must be omitted from snapshot refs');

    // Simulate a field mutating into OTP/payment after snapshot: domType/domClick must still return WAITING_USER without acting
    globalThis.__nexaSnapshot.refs.set('e1', { el: new WeakRef(otpInput), kind: 'input', tag: 'input' });
    globalThis.__nexaSnapshot.refs.set('e2', { el: new WeakRef(payBtn), kind: 'btn', tag: 'button' });

    const typeRes = domType('brave', snap.data.snapshotId, 'DOC_OTP_12345678', 'e1', '123456');
    assert.equal(typeRes.state, 'waiting_user');
    assert.equal(typeRes.data.status, 'WAITING_USER');
    assert.equal(typeRes.data.length, 0);
    assert.equal(otpInput.value, '');

    const clickRes = domClick('brave', snap.data.snapshotId, 'DOC_OTP_12345678', 'e2');
    assert.equal(clickRes.state, 'waiting_user');
    assert.equal(clickRes.data.status, 'WAITING_USER');
    assert.equal(payBtn.clicked, false);
  });
});

test('documentId mismatch fails closed and same-tab navigation allows fresh snapshot', async () => {
  const { api, ownership, rows, events, setExec } = extensionFixture();
  const tab = { id: 7, windowId: 1, url: 'https://vi.wikipedia.org/wiki/Trang_Ch%C3%ADnh', active: true, incognito: false, doc: 'DOC_PAGE_1_AAAAAA' };
  rows.set(7, tab);
  const domTab = { tabId: 7, windowId: 1, origin: 'https://vi.wikipedia.org' };

  const searchBox = makeEl({ tag: 'input', type: 'search', attrs: { 'aria-label': 'Tìm kiếm trên Wikipedia' } });
  const searchBtn = makeEl({ tag: 'button', text: 'Tìm kiếm' });
  let currentElements = [searchBox, searchBtn];
  let currentTitle = 'Wikipedia';

  setExec((liveTab, func, args) =>
    withMockDom({ href: liveTab.url, title: currentTitle, elements: currentElements, preserveSnapshot: true }, () => func(...args))
  );

  // 1. Snapshot on DOC_PAGE_1
  const s1 = await runPrimitive(api, ownership, domTab, { _tool: 'browser_snapshot', browser: 'brave' }, until());
  assert.equal(s1.state, 'verified');
  assert.equal(s1.tabId, 7);
  assert.equal(s1.data.documentId, 'DOC_PAGE_1_AAAAAA');
  assert.equal(s1.data.refs.length, 2);

  // 2. Type into e1 with matching documentId + snapshot_id -> succeeds
  const t1 = await runPrimitive(api, ownership, domTab, {
    _tool: 'browser_type', browser: 'brave', snapshot_id: s1.data.snapshotId, ref: 'e1', text: 'Hà Nội',
    _tabId: '7', _documentId: 'DOC_PAGE_1_AAAAAA'
  }, until());
  assert.equal(t1.state, 'verified');
  assert.equal(t1.data.length, 6);
  assert.equal(searchBox.value, 'Hà Nội');

  // 3. Mismatched documentId fails closed (changed) without clicking
  const wrongDoc = await runPrimitive(api, ownership, domTab, {
    _tool: 'browser_click', browser: 'brave', snapshot_id: s1.data.snapshotId, ref: 'e2',
    _tabId: '7', _documentId: 'DOC_STALE_WRONG00'
  }, until());
  assert.equal(wrongDoc.state, 'changed');
  assert.equal(searchBtn.clicked, false);

  // 4. Tab navigates within consented origin -> old documentId fails closed, fresh snapshot rebinds new documentId
  tab.url = 'https://vi.wikipedia.org/wiki/H%C3%A0_N%E1%BB%99i';
  tab.doc = 'DOC_PAGE_2_BBBBBB';
  currentTitle = 'Hà Nội - Wikipedia';
  currentElements = [makeEl({ tag: 'a', attrs: { href: '/wiki/Lich_su' }, text: 'Lịch sử Hà Nội' })];
  events.updated(7, { url: tab.url, status: 'complete' }, tab);

  const staleClick = await runPrimitive(api, ownership, domTab, {
    _tool: 'browser_click', browser: 'brave', snapshot_id: s1.data.snapshotId, ref: 'e2',
    _tabId: '7', _documentId: 'DOC_PAGE_1_AAAAAA'
  }, until());
  assert.equal(staleClick.state, 'changed');

  const s2 = await runPrimitive(api, ownership, domTab, { _tool: 'browser_snapshot', browser: 'brave' }, until());
  assert.equal(s2.state, 'verified');
  assert.equal(s2.data.documentId, 'DOC_PAGE_2_BBBBBB');
  assert.equal(s2.data.title, 'Hà Nội - Wikipedia');
  assert.notEqual(s2.data.snapshotId, s1.data.snapshotId);

  // 5. Navigation to unconsented origin fails closed (denied)
  tab.url = 'https://untrusted.example.com/';
  tab.doc = 'DOC_PAGE_3_CCCCCC';
  const unconsented = await runPrimitive(api, ownership, domTab, { _tool: 'browser_snapshot', browser: 'brave' }, until());
  assert.equal(unconsented.state, 'denied');
});

test('domScroll works on public page and returns PRIVATE on sensitive page', () => {
  withMockDom({ href: 'https://vi.wikipedia.org/wiki/H%C3%A0_N%E1%BB%99i' }, () => {
    const res = domScroll('brave', 'DOC_SCROLL_12345', 'down');
    assert.equal(res.state, 'verified');
    assert.equal(res.data.scrolled, true);
  });
  withMockDom({ href: 'https://bank.example.com/payment' }, () => {
    const res = domScroll('brave', 'DOC_SCROLL_12345', 'down');
    assert.equal(res.state, 'private');
    assert.equal(res.data.status, 'PRIVATE');
  });
});

class SyntheticMedia {
  get muted() { return this._muted ?? false; }
  set muted(value) { this._muted = value; this.muteWrites = (this.muteWrites || 0) + 1; }
}
function withMediaDom(options, fn) {
  const prior = globalThis.HTMLMediaElement;
  globalThis.HTMLMediaElement = SyntheticMedia;
  try { return withMockDom(options, fn); }
  finally { globalThis.HTMLMediaElement = prior; }
}
function mediaEl() {
  const el = makeEl({ tag:'video', attrs:{'aria-label':'Synthetic YouTube player'} });
  Object.setPrototypeOf(el, SyntheticMedia.prototype);
  el.currentSrc='blob:synthetic-video-1';
  return el;
}
test('YouTube media mute/unmute is exact-object, idempotent and leaves other media unchanged', () => {
  const first=mediaEl(),other=mediaEl();
  withMediaDom({href:'https://www.youtube.com/watch?v=abcdefghijk',elements:[first]},()=>{
    const snapshot=domSnapshot('brave','DOC_YOUTUBE_1');
    const ref=snapshot.data.refs.find(r=>r.k==='media');assert.ok(ref);
    const muted=domMedia('brave',snapshot.data.snapshotId,'DOC_YOUTUBE_1',ref.r,'mute');
    assert.equal(muted.state,'verified');assert.equal(muted.data.muted,true);assert.equal(muted.data.changed,true);
    assert.equal(first.muted,true);assert.equal(other.muted,false);assert.equal(first.muteWrites,1);
    assert.equal(domMedia('brave',snapshot.data.snapshotId,'DOC_YOUTUBE_1',ref.r,'mute').data.changed,false);
    assert.equal(first.muteWrites,1);
    assert.equal(domMedia('brave',snapshot.data.snapshotId,'DOC_YOUTUBE_1',ref.r,'unmute').data.muted,false);
    assert.equal(other.muted,false);
  });
});
test('YouTube media rejects stale snapshot/document/source and wrong ref before mutation', () => {
  const el=mediaEl();
  withMediaDom({href:'https://www.youtube.com/watch?v=abcdefghijk',elements:[el]},({loc})=>{
    const snapshot=domSnapshot('brave','DOC_YOUTUBE_1'),id=snapshot.data.snapshotId;
    for(const [snap,doc,ref]of [['snap_stale','DOC_YOUTUBE_1','e1'],[id,'DOC_OTHER','e1'],[id,'DOC_YOUTUBE_1','e9']])
      assert.notEqual(domMedia('brave',snap,doc,ref,'mute').state,'verified');
    el.currentSrc='blob:replacement';assert.notEqual(domMedia('brave',id,'DOC_YOUTUBE_1','e1','mute').state,'verified');
    el.currentSrc='blob:synthetic-video-1';loc.href='https://www.youtube.com/watch?v=zyxwvutsrqp';
    assert.notEqual(domMedia('brave',id,'DOC_YOUTUBE_1','e1','mute').state,'verified');
    assert.equal(el.muteWrites,undefined);
  });
});
test('YouTube media refuses multi-player ambiguity, other sites and hidden/DRM targets', () => {
  const first=mediaEl(),second=mediaEl();
  withMediaDom({href:'https://www.youtube.com/watch?v=abcdefghijk',elements:[first,second]},()=>{
    const snapshot=domSnapshot('brave','DOC_YOUTUBE_1');
    assert.equal(domMedia('brave',snapshot.data.snapshotId,'DOC_YOUTUBE_1','e1','mute').state,'ambiguous');
    assert.equal(first.muteWrites,undefined);assert.equal(second.muteWrites,undefined);
  });
  withMediaDom({href:'https://www.youtube.com/watch?v=abcdefghijk',elements:[first]},({doc})=>{
    const snapshot=domSnapshot('brave','DOC_YOUTUBE_1'),id=snapshot.data.snapshotId;
    first.mediaKeys={};assert.notEqual(domMedia('brave',id,'DOC_YOUTUBE_1','e1','mute').state,'verified');
    first.mediaKeys=null;doc.visibilityState='hidden';
    assert.notEqual(domMedia('brave',id,'DOC_YOUTUBE_1','e1','mute').state,'verified');
    assert.equal(first.muteWrites,undefined);
  });
  withMediaDom({href:'https://example.com/',elements:[first]},()=>{
    const snapshot=domSnapshot('brave','DOC_OTHER_1');
    assert.notEqual(domMedia('brave',snapshot.data.snapshotId,'DOC_OTHER_1','e1','mute').state,'verified');
    assert.equal(first.muteWrites,undefined);
  });
});
