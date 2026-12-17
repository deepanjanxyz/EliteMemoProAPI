// System theme by default; ?theme=light|dark|black overrides it for a look.
const asked = new URLSearchParams(location.search).get('theme');
if (asked) document.documentElement.dataset.theme = asked;
