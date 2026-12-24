import {safePrimitiveOrigin, safePrimitiveUrl} from './ownership.mjs';

export const PRIMITIVE_TOOLS = new Set(['browser_snapshot', 'browser_click', 'browser_type', 'browser_scroll', 'browser_media']);

// Isolated-world self-contained functions (passed to chrome.scripting.executeScript).
// Never reference outer-scope helpers inside these functions because MV3 serializes func.toString().

export function domSnapshot(browser, documentId, maxBytes = 3500, maxRefs = 50) {
  if (location.protocol !== 'https:' || document.visibilityState !== 'visible') {
    return { state: 'changed' };
  }
  const sensitivePath = /\/(?:login|signin|sign-in|auth|oauth|sso|otp|2fa|mfa|verify|checkout|payment|pay|billing|card|password|reset-password|account\/security)(?:\/|$|\?)/i;
  const sensitiveAttr = /(?:pass(?:word|code)|mật\s*khẩu|mat\s*khau|otp|totp|2fa|mfa|\bpin\b|cvv|cvc|card[\s_-]?num|số\s*thẻ|thanh\s*toán|checkout|credit[\s_-]?card|iban|routing)/i;
  const sensitiveAuto = /^(?:current-password|new-password|one-time-code|cc-)/i;
  const secretText = /(?:https?:\/\/|file:\/|bearer\s+\S+|sk-[a-z0-9._-]{8,}|gsk_[a-z0-9_-]{16,}|(?:password|token|credential|api[_ -]?key|secret)\s*[:=]\s*\S+|\S+@\S+|\b[A-Za-z0-9_-]{32,}\b)/gi;

  const isVisible = el => {
    if (!el || !el.isConnected) return false;
    if (typeof el.checkVisibility === 'function' && !el.checkVisibility({ opacityProperty: true, visibilityProperty: true })) return false;
    const r = el.getBoundingClientRect();
    return r.width >= 8 && r.height >= 8 && r.right > 0 && r.bottom > 0 && r.left < innerWidth && r.top < innerHeight;
  };
  const hasPasswordInForm = el => {
    const form = el.closest?.('form');
    if (!form) return false;
    return Boolean(form.querySelector?.('input[type="password"]'));
  };
  const isSensitiveEl = el => {
    if (!el) return false;
    const tag = (el.tagName || '').toLowerCase();
    const type = (el.getAttribute?.('type') || el.type || '').toLowerCase();
    if (tag === 'input' && type === 'password') return true;
    const ac = (el.getAttribute?.('autocomplete') || '').trim();
    if (ac && sensitiveAuto.test(ac)) return true;
    const attrs = [
      el.getAttribute?.('name'),
      el.getAttribute?.('id'),
      el.getAttribute?.('aria-label'),
      el.getAttribute?.('placeholder'),
      el.getAttribute?.('data-testid')
    ].filter(Boolean).join(' ');
    if (attrs && sensitiveAttr.test(attrs)) return true;
    if (hasPasswordInForm(el)) return true;
    return false;
  };
  const visiblePasswordInputs = () => {
    const list = document.querySelectorAll?.('input[type="password"]') || [];
    for (const pw of list) {
      if (isVisible(pw)) return true;
    }
    return false;
  };

  if (sensitivePath.test(location.pathname || '') || visiblePasswordInputs()) {
    globalThis.__nexaSnapshot = null;
    return {
      state: 'private',
      data: {
        browser,
        status: 'PRIVATE',
        snapshotId: '',
        documentId,
        urlHost: location.hostname || '',
        title: '',
        refs: [],
        truncated: false,
        reason: 'SENSITIVE_PAGE'
      }
    };
  }

  const sanitize = (raw, limit) => {
    const clean = String(raw || '')
      .replace(/[\p{Cc}\p{Cf}]/gu, ' ')
      .replace(secretText, '[đã ẩn]')
      .replace(/\s+/g, ' ')
      .trim();
    return clean.slice(0, limit).trimEnd();
  };

  const selector = 'a[href],button,[role="button"],input:not([type="hidden"]),textarea,select,[role="searchbox"],[role="textbox"],[role="combobox"],[role="tab"],[role="menuitem"],[role="checkbox"],[role="radio"]';
  const snapshotId = 'snap_' + crypto.randomUUID().replace(/-/g, '').slice(0, 16);
  const title = sanitize(document.title || '', 72);
  const data = {
    browser,
    status: 'OK',
    snapshotId,
    documentId,
    urlHost: location.hostname || '',
    title,
    refs: [],
    truncated: false
  };
  const encoder = new TextEncoder();
  const refMap = new Map();
  let nextIdx = 1;

  const youtube = ['www.youtube.com', 'youtube.com', 'm.youtube.com', 'music.youtube.com'].includes(location.hostname);
  const media = youtube ? document.querySelectorAll('video,audio') : [];
  for (const el of new Set([...media, ...document.querySelectorAll(selector)])) {
    if (el.disabled || el.getAttribute?.('aria-disabled') === 'true') continue;
    if (el.closest?.('[hidden],[inert],[aria-hidden="true"],[data-ad],.adsbygoogle,[rel~="sponsored"]')) continue;
    if (!isVisible(el)) continue;
    if (isSensitiveEl(el)) continue;

    const tag = (el.tagName || '').toLowerCase();
    const role = (el.getAttribute?.('role') || '').toLowerCase();
    const type = (el.getAttribute?.('type') || '').toLowerCase();
    let kind = 'item';
    if (youtube && (tag === 'video' || tag === 'audio')) kind = 'media';
    else if (tag === 'a') kind = 'link';
    else if (tag === 'button' || role === 'button' || (tag === 'input' && (type === 'submit' || type === 'button'))) kind = 'btn';
    else if (tag === 'input' && type === 'checkbox' || role === 'checkbox') kind = 'check';
    else if (tag === 'input' && type === 'radio' || role === 'radio') kind = 'radio';
    else if (tag === 'select' || role === 'combobox') kind = 'select';
    else if (tag === 'input' || tag === 'textarea' || role === 'searchbox' || role === 'textbox') kind = 'input';
    else if (role === 'tab') kind = 'tab';

    // Never read el.value; only read static accessibility/display labels.
    const rawLabel = el.getAttribute?.('aria-label')
      || el.getAttribute?.('placeholder')
      || el.getAttribute?.('title')
      || (tag === 'input' ? (type === 'submit' || type === 'button' ? el.getAttribute?.('value') : '') : (el.innerText || el.textContent || ''));
    const label = kind === 'media' ? 'YouTube media player' : sanitize(rawLabel, 48);
    if (!label && kind !== 'input') continue;

    if (data.refs.length >= maxRefs) {
      data.truncated = true;
      break;
    }
    const r = 'e' + nextIdx;
    const candidate = { r, k: kind, n: label };
    data.refs.push(candidate);
    if (encoder.encode(JSON.stringify(data)).length > maxBytes) {
      data.refs.pop();
      data.truncated = true;
      break;
    }
    refMap.set(r, { el: new WeakRef(el), kind, tag, mediaSource: kind === 'media' ? String(el.currentSrc || el.src || '') : undefined });
    nextIdx++;
  }

  globalThis.__nexaSnapshot = {
    id: snapshotId,
    documentId,
    url: location.href,
    createdAt: Date.now(),
    refs: refMap
  };
  return { state: 'verified', data };
}

// Serialized into the isolated extension world. A bounded, synchronous mutation on one native media object.
export function domMedia(browser, snapshotId, documentId, ref, action) {
  const snap = globalThis.__nexaSnapshot;
  if (!snap || snap.id !== snapshotId || snap.documentId !== documentId || snap.url !== location.href
      || location.protocol !== 'https:' || document.visibilityState !== 'visible'
      || !['www.youtube.com','youtube.com','m.youtube.com','music.youtube.com'].includes(location.hostname)
      || !['mute','unmute'].includes(action)) return { state: 'changed' };
  if ([...(snap.refs?.values() || [])].filter(item => item.kind === 'media').length !== 1) return { state:'ambiguous' };
  const entry = snap.refs?.get(ref), el = entry?.el?.deref();
  if (!el || !el.isConnected || entry.kind !== 'media' || !['video','audio'].includes(entry.tag)
      || typeof HTMLMediaElement !== 'function' || !(el instanceof HTMLMediaElement)
      || entry.mediaSource !== String(el.currentSrc || el.src || '') || el.mediaKeys) return { state: 'changed' };
  const box = el.getBoundingClientRect();
  if (box.width < 8 || box.height < 8 || box.right <= 0 || box.bottom <= 0 || box.left >= innerWidth || box.top >= innerHeight)
    return { state: 'changed' };
  if (el.closest?.('[hidden],[inert],[aria-hidden="true"],[data-ad]')) return { state: 'changed' };
  const native = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'muted');
  if (!native?.get || !native?.set) return { state: 'unavailable' };
  const before = native.get.call(el), desired = action === 'mute';
  if (before !== desired) native.set.call(el, desired);
  const muted = native.get.call(el);
  if (typeof muted !== 'boolean' || muted !== desired) return { state: 'unavailable' };
  return { state: 'verified', data: { browser, status:'VERIFIED', snapshotId, documentId, ref, action, muted, changed:before !== muted } };
}

export function domClick(browser, snapshotId, documentId, ref) {
  const snap = globalThis.__nexaSnapshot;
  if (!snap || snap.id !== snapshotId || snap.documentId !== documentId || location.protocol !== 'https:') {
    return { state: 'changed' };
  }
  const entry = snap.refs?.get(ref);
  const el = entry?.el?.deref();
  if (!el || !el.isConnected || el.disabled || el.getAttribute?.('aria-disabled') === 'true') {
    return { state: 'changed' };
  }
  const sensitivePath = /\/(?:login|signin|sign-in|auth|oauth|sso|otp|2fa|mfa|verify|checkout|payment|pay|billing|card|password|reset-password|account\/security)(?:\/|$|\?)/i;
  const sensitiveAttr = /(?:pass(?:word|code)|mật\s*khẩu|mat\s*khau|otp|totp|2fa|mfa|\bpin\b|cvv|cvc|card[\s_-]?num|số\s*thẻ|thanh\s*toán|checkout|credit[\s_-]?card|iban|routing)/i;
  const form = el.closest?.('form');
  const attrs = [
    el.getAttribute?.('name'), el.getAttribute?.('id'), el.getAttribute?.('aria-label'),
    el.getAttribute?.('placeholder'), el.getAttribute?.('data-testid'), el.innerText || el.textContent || ''
  ].filter(Boolean).join(' ');
  const isSensitive = sensitivePath.test(location.pathname || '')
    || Boolean(form?.querySelector?.('input[type="password"]'))
    || sensitiveAttr.test(attrs);
  if (isSensitive) {
    return {
      state: 'waiting_user',
      data: {
        browser,
        status: 'WAITING_USER',
        snapshotId,
        documentId,
        ref,
        navigated: false,
        reason: 'SENSITIVE_FIELD'
      }
    };
  }
  const beforeHref = location.href;
  el.click();
  const navigated = location.href !== beforeHref;
  if (navigated) {
    globalThis.__nexaSnapshot = null;
  }
  return {
    state: 'verified',
    data: {
      browser,
      status: 'VERIFIED',
      snapshotId,
      documentId,
      ref,
      navigated
    }
  };
}

export function domType(browser, snapshotId, documentId, ref, text) {
  const snap = globalThis.__nexaSnapshot;
  if (!snap || snap.id !== snapshotId || snap.documentId !== documentId || location.protocol !== 'https:') {
    return { state: 'changed' };
  }
  const entry = snap.refs?.get(ref);
  const el = entry?.el?.deref();
  if (!el || !el.isConnected || el.disabled || el.readOnly || el.getAttribute?.('aria-disabled') === 'true') {
    return { state: 'changed' };
  }
  const tag = (el.tagName || '').toLowerCase();
  const type = (el.getAttribute?.('type') || el.type || 'text').toLowerCase();
  const sensitivePath = /\/(?:login|signin|sign-in|auth|oauth|sso|otp|2fa|mfa|verify|checkout|payment|pay|billing|card|password|reset-password|account\/security)(?:\/|$|\?)/i;
  const sensitiveAttr = /(?:pass(?:word|code)|mật\s*khẩu|mat\s*khau|otp|totp|2fa|mfa|\bpin\b|cvv|cvc|card[\s_-]?num|số\s*thẻ|thanh\s*toán|checkout|credit[\s_-]?card|iban|routing)/i;
  const sensitiveAuto = /^(?:current-password|new-password|one-time-code|cc-)/i;
  const form = el.closest?.('form');
  const ac = (el.getAttribute?.('autocomplete') || '').trim();
  const attrs = [
    el.getAttribute?.('name'), el.getAttribute?.('id'), el.getAttribute?.('aria-label'),
    el.getAttribute?.('placeholder'), el.getAttribute?.('data-testid')
  ].filter(Boolean).join(' ');
  const isSensitive = sensitivePath.test(location.pathname || '')
    || (tag === 'input' && type === 'password')
    || (ac && sensitiveAuto.test(ac))
    || Boolean(form?.querySelector?.('input[type="password"]'))
    || sensitiveAttr.test(attrs);
  if (isSensitive) {
    return {
      state: 'waiting_user',
      data: {
        browser,
        status: 'WAITING_USER',
        snapshotId,
        documentId,
        ref,
        length: 0,
        reason: 'SENSITIVE_FIELD'
      }
    };
  }
  if (tag !== 'textarea' && !(tag === 'input' && !['file', 'hidden', 'checkbox', 'radio', 'submit', 'button', 'image', 'reset'].includes(type))) {
    return { state: 'changed' };
  }
  const credPattern = /(?:\b(?:bearer\s+\S+|sk-[a-z0-9._-]{8,}|gsk_[a-z0-9_-]{16,}|(?:password|token|credential|api[_ -]?key|otp|cvv|pin)\s*[:=]\s*\S+)|\b(?:\d{4}[ -]?){3}\d{4}\b)/i;
  if (typeof text !== 'string' || !text.length || text.length > 200 || credPattern.test(text)) {
    return { state: 'denied' };
  }
  el.focus?.();
  const proto = tag === 'textarea' ? globalThis.HTMLTextAreaElement?.prototype : globalThis.HTMLInputElement?.prototype;
  const setter = proto ? Object.getOwnPropertyDescriptor(proto, 'value')?.set : null;
  if (setter) setter.call(el, text);
  else el.value = text;
  if (typeof InputEvent === 'function') {
    el.dispatchEvent?.(new InputEvent('input', { bubbles: true, data: text, inputType: 'insertText' }));
  } else if (typeof Event === 'function') {
    el.dispatchEvent?.(new Event('input', { bubbles: true }));
  }
  if (typeof Event === 'function') {
    el.dispatchEvent?.(new Event('change', { bubbles: true }));
  }
  return {
    state: 'verified',
    data: {
      browser,
      status: 'VERIFIED',
      snapshotId,
      documentId,
      ref,
      length: text.length
    }
  };
}

export function domScroll(browser, documentId, direction) {
  if (location.protocol !== 'https:' || document.visibilityState !== 'visible') {
    return { state: 'changed' };
  }
  const sensitivePath = /\/(?:login|signin|sign-in|auth|oauth|sso|otp|2fa|mfa|verify|checkout|payment|pay|billing|card|password|reset-password|account\/security)(?:\/|$|\?)/i;
  if (sensitivePath.test(location.pathname || '')) {
    return {
      state: 'private',
      data: {
        browser,
        status: 'PRIVATE',
        documentId,
        direction,
        scrolled: false,
        reason: 'SENSITIVE_PAGE'
      }
    };
  }
  const before = window.scrollY || 0;
  const step = Math.max(200, Math.round((window.innerHeight || 800) * 0.75));
  if (direction === 'down') window.scrollBy?.(0, step);
  else if (direction === 'up') window.scrollBy?.(0, -step);
  else if (direction === 'top') window.scrollTo?.(0, 0);
  else if (direction === 'bottom') window.scrollTo?.(0, document.documentElement?.scrollHeight || 10000);
  else return { state: 'denied' };
  const after = window.scrollY || 0;
  return {
    state: 'verified',
    data: {
      browser,
      status: 'VERIFIED',
      documentId,
      direction,
      scrolled: after !== before
    }
  };
}

// Extension-worker orchestrator for the 4 primitives. Enforces Tab Ownership + documentId + origin consent.
export async function runPrimitive(api, ownership, domTab, args, until) {
  if (!Number.isSafeInteger(until) || Date.now() > until) return { state: 'changed' };
  const tool = args._tool;
  const browser = args.browser;
  if (!PRIMITIVE_TOOLS.has(tool) || !domTab || !Number.isSafeInteger(domTab.tabId)) {
    return { state: 'missing' };
  }
  const origin = safePrimitiveOrigin(domTab.origin);
  if (!origin || !await api.permissions.contains({ origins: [origin + '/*'] })) {
    return { state: 'denied' };
  }
  const liveTab = await api.tabs.get(domTab.tabId).catch(() => null);
  if (!liveTab || liveTab.incognito || liveTab.discarded || liveTab.pendingUrl || liveTab.windowId !== domTab.windowId) {
    return { state: 'changed' };
  }
  const parsed = safePrimitiveUrl(liveTab.url);
  if (!parsed || parsed.origin !== origin) {
    return { state: 'denied' };
  }

  if (tool === 'browser_snapshot' || tool === 'browser_scroll') {
    const bound = await ownership.grant(liveTab, { rights: ['dom'], origins: [origin] }).catch(e => {
      throw Error(e?.message || 'changed');
    });
    if (Date.now() > until) return { state: 'changed' };
    const func = tool === 'browser_snapshot' ? domSnapshot : domScroll;
    const funcArgs = tool === 'browser_snapshot'
      ? [browser, bound.documentId, 3500, 50]
      : [browser, bound.documentId, args.direction];
    const frames = await api.scripting.executeScript({
      target: { tabId: bound.id, documentIds: [bound.documentId] },
      func,
      args: funcArgs
    }).catch(() => []);
    const frame = frames.length === 1 && frames[0];
    if (!frame || frame.frameId !== 0 || frame.documentId !== bound.documentId || !frame.result) {
      return { state: 'changed' };
    }
    return { ...frame.result, tabId: bound.id };
  }

  // browser_click / browser_type: strict tabId + documentId + snapshot_id match required.
  const expectedTabId = Number(args._tabId);
  const expectedDocId = args._documentId;
  if (!Number.isSafeInteger(expectedTabId) || expectedTabId !== domTab.tabId || !expectedDocId) {
    return { state: 'changed' };
  }
  const candidates = await ownership.candidates('dom');
  const current = candidates.find(t => t.id === expectedTabId && t.documentId === expectedDocId);
  if (!current) {
    return { state: 'changed' };
  }
  await ownership.validate(current, 'dom');
  if (Date.now() > until) return { state: 'changed' };

  const func = tool === 'browser_media' ? domMedia : tool === 'browser_click' ? domClick : domType;
  const funcArgs = tool === 'browser_media'
    ? [browser, args.snapshot_id, expectedDocId, args.ref, args.action]
    : tool === 'browser_click' ? [browser, args.snapshot_id, expectedDocId, args.ref]
    : [browser, args.snapshot_id, expectedDocId, args.ref, args.text];
  const frames = await api.scripting.executeScript({
    target: { tabId: current.id, documentIds: [expectedDocId] },
    func,
    args: funcArgs
  }).catch(() => []);
  const frame = frames.length === 1 && frames[0];
  if (!frame || frame.frameId !== 0 || frame.documentId !== expectedDocId || !frame.result) {
    return { state: 'changed' };
  }
  if (tool === 'browser_media') {
    await ownership.validate(current, 'dom');
    if (Date.now() > until) return { state: 'changed' };
  }
  return { ...frame.result, tabId: current.id };
}
