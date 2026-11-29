// Builds each page's contents list from its sections and highlights the one in view.
(function () {
  var sections = Array.prototype.slice.call(document.querySelectorAll('main section[id], .md > h3'));
  var lists = Array.prototype.slice.call(document.querySelectorAll('[data-toc]'));
  if (!sections.length || !lists.length) return;

  sections.forEach(function (s, i) { if (!s.id) s.id = 'part-' + i; });
  lists.forEach(function (list) {
    sections.forEach(function (s) {
      var h = s.tagName === 'H3' ? s : s.querySelector('h1, h2');
      if (!h) return;
      var a = document.createElement('a');
      a.href = '#' + s.id;
      a.textContent = s.getAttribute('data-toc-label') || h.textContent.replace(/\s+/g, ' ').trim();
      list.appendChild(a);
    });
  });

  document.querySelectorAll('.mobile-nav a').forEach(function (a) {
    a.addEventListener('click', function () { a.closest('details').open = false; });
  });

  if (!('IntersectionObserver' in window)) return;
  var links = Array.prototype.slice.call(document.querySelectorAll('.rail [data-toc] a'));
  var obs = new IntersectionObserver(function (entries) {
    entries.forEach(function (e) {
      if (!e.isIntersecting) return;
      links.forEach(function (a) {
        a.classList.toggle('active', a.getAttribute('href') === '#' + e.target.id);
      });
    });
  }, { rootMargin: '-15% 0px -70% 0px' });
  sections.forEach(function (s) { obs.observe(s); });
})();

// Ticks and the auto-refresh choice stay in this browser.
(function () {
  var store = window.localStorage;
  document.querySelectorAll('input[data-key]').forEach(function (box) {
    var key = 'tick:' + box.dataset.key;
    box.checked = store.getItem(key) === '1';
    box.addEventListener('change', function () { store.setItem(key, box.checked ? '1' : '0'); });
  });
  var auto = document.getElementById('auto');
  auto.checked = store.getItem('auto') === '1';
  auto.addEventListener('change', function () { store.setItem('auto', auto.checked ? '1' : '0'); });
  setInterval(function () { if (auto.checked) location.reload(); }, 15000);
})();
