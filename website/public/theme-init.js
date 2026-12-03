// Applies the stored or system theme before first paint (no flash). External file so the CSP needs no inline script.
(function () {
  try {
    var t = localStorage.getItem('pclink.theme');
    if (t !== 'light' && t !== 'dark') t = matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
    document.documentElement.dataset.theme = t;
  } catch (e) {}
})();
