// Local, in-memory only. One instance per paired ownership registry; never restored after restart.
const stores = new WeakMap();
const copy = value => value === undefined ? undefined : structuredClone(value);
const identityFields = ['id', 'windowId', 'documentId', 'url', 'profileSessionId'];
const same = (a, b) => !!a && !!b && identityFields.every(k => a[k] === b[k]);
function binding(tab) {
  if (!Number.isInteger(tab?.id) || !Number.isInteger(tab.windowId) || !tab.documentId || typeof tab.url !== 'string') throw Error('changed');
  return Object.fromEntries(identityFields.filter(k => tab[k] !== undefined).map(k => [k, tab[k]]));
}
function matchesVideo(tab, videoId) {
  const url = new URL(tab.url);
  return url.origin === 'https://www.youtube.com' && url.pathname === '/watch' &&
    url.searchParams.get('v') === videoId && /^[-\w]{11}$/.test(videoId || '');
}
export function createMediaContext({now = () => Date.now(), ttlMs = 120000, maxContexts = 8} = {}) {
  if (!Number.isFinite(ttlMs) || ttlMs <= 0 || ttlMs > 300000 || !Number.isInteger(maxContexts) || maxContexts < 1 || maxContexts > 8) throw Error('denied');
  const entries = new Map();
  let last;
  function prune() {
    for (const [id, value] of entries) {
      if (now() < value.expiresAt) continue;
      entries.delete(id);
      if (last === id) last = undefined;
    }
  }
  function put(value) {
    prune();
    entries.delete(value.binding.id);
    entries.set(value.binding.id, value);
    while (entries.size > maxContexts) {
      const id = entries.keys().next().value;
      entries.delete(id);
      if (last === id) last = undefined;
    }
    return copy(value);
  }
  function get(tab) {
    prune();
    const value = entries.get(tab?.id);
    if (value && !same(value.binding, tab)) {
      invalidateTab(tab.id);
      return;
    }
    return value;
  }
  function invalidateTab(id) {
    if (id === null || id === undefined) {
      entries.clear();
      last = undefined;
      return;
    }
    entries.delete(id);
    if (last === id) last = undefined;
  }
  function list(tab, rows) {
    const value = get(tab);
    if (!value?.rows) return;
    if (rows && JSON.stringify(value.rows) !== JSON.stringify(rows)) {
      invalidateTab(tab.id);
      return;
    }
    return copy(value);
  }
  return {
    search(tab, query) {
      const b = binding(tab), url = new URL(b.url);
      if (url.origin !== 'https://www.youtube.com' || url.pathname !== '/results' || url.searchParams.get('search_query') !== query || !query || query.length > 500) throw Error('missing');
      const value = get(tab);
      if (value?.query === query) return copy(value);
      return put({binding:b, source:b, query, expiresAt:now() + ttlMs});
    },
    verify(tab, rows) {
      const value = get(tab);
      if (!value || !Array.isArray(rows) || !rows.length || rows.length > 30) throw Error('missing');
      const ids = new Set();
      for (const row of rows) {
        if (!/^[-\w]{11}$/.test(row?.id) || typeof row.title !== 'string' || !row.title || row.title.length > 160 ||
            typeof row.channel !== 'string' || row.channel.length > 160 || ids.has(row.id) ||
            Object.keys(row).some(k => !['id', 'title', 'channel'].includes(k))) throw Error('missing');
        ids.add(row.id);
      }
      value.rows = copy(rows);
      return copy(value);
    },
    list,
    // The captured observation survives our own navigation/rebound notifications only after
    // the caller receives and validates the reconciled destination from ownership.navigate.
    // Its original deadline is retained; an arbitrary navigation never calls this method.
    moved(previous, next, videoId, observed) {
      const value = get(previous) || copy(observed);
      if (value && (!same(value.binding, previous) || now() >= value.expiresAt)) throw Error('changed');
      if (!value?.rows || !value.rows.some(r => r.id === videoId) || previous.id !== next.id || previous.windowId !== next.windowId || !matchesVideo(next, videoId)) throw Error('changed');
      value.binding = binding(next);
      value.videoId = videoId;
      last = next.id;
      return put(value);
    },
    playing(tab, videoId, mediaKey) {
      const b = binding(tab);
      if (!matchesVideo(tab, videoId)) throw Error('changed');
      const value = get(tab) || {binding:b, expiresAt:now() + ttlMs};
      value.videoId = videoId;
      if (mediaKey) value.mediaKey = mediaKey;
      last = b.id;
      return put(value);
    },
    current(tab) {
      const value = get(tab);
      return value?.videoId ? copy(value) : undefined;
    },
    known() {
      prune();
      const value = entries.get(last);
      return value?.videoId ? copy(value.binding) : undefined;
    },
    invalidateTab,
    clear:() => invalidateTab(null)
  };
}
export function mediaContextFor(ownership) {
  if (!ownership || typeof ownership !== 'object') throw Error('denied');
  if (!stores.has(ownership)) {
    const context = createMediaContext();
    stores.set(ownership, context);
    ownership.onInvalidate?.(({tabId}) => context.invalidateTab(tabId));
  }
  return stores.get(ownership);
}
