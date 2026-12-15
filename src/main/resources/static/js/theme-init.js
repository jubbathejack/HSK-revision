(function () {
  var pref = 'system';
  try {
    var stored = window.localStorage.getItem('hsk_theme');
    if (stored === 'light' || stored === 'dark' || stored === 'system') {
      pref = stored;
    }
  } catch (_err) {
    pref = 'system';
  }

  var root = document.documentElement;
  if (pref === 'light' || pref === 'dark') {
    root.dataset.theme = pref;
  } else {
    delete root.dataset.theme;
  }

  var prefersDark = Boolean(window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches);
  var resolved = pref === 'dark' || (pref !== 'light' && prefersDark) ? 'dark' : 'light';
  var meta = document.getElementById('theme-color-meta');
  if (meta) {
    meta.setAttribute('content', resolved === 'dark' ? '#141210' : '#b42b23');
  }
})();
