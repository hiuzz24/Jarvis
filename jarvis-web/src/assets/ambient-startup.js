(() => {
  const params = new URLSearchParams(location.search);
  const recoveryKey = 'nexaAmbientRecovery';
  if (location.pathname !== '/ambient') return;

  const fallback = document.getElementById('ambient-startup-fallback');
  const retry = document.getElementById('ambient-startup-retry');
  const freshUrl = () => '/ambient?' + new URLSearchParams({ [recoveryKey]: String(Date.now()) });
  retry.addEventListener('click', () => location.replace(freshUrl()));

  function check() {
    const root = document.querySelector('jarvis-root');
    const ready = root?.querySelector('.ambient-stage, form');
    fallback.hidden = Boolean(ready);
    if (ready) return;
    if (!params.has(recoveryKey) && document.visibilityState === 'visible') {
      location.replace(freshUrl());
    }
  }

  // Delay recovery until routing and the owner request have had time to finish.
  const inspect = () => window.setTimeout(check, 6500);
  inspect();
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible') inspect();
  });
  const root = document.querySelector('jarvis-root');
  if (root) {
    new MutationObserver(() => {
      if (root.querySelector('.ambient-stage, form')) fallback.hidden = true;
    }).observe(root, { childList: true, subtree: true });
  }
})();

