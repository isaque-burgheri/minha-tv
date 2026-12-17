// Remote control navigation for photos.google.com: one tile is selected, arrows jump to the next one.
// __tv.go(dx, dy) -> "photo" | "link" | "wait" | "menu" (past the left or top edge) | "none"; __tv.ok() -> picture address, or "" after a click.
window.__tv || (window.__tv = (function () {
  var cur = null, href = '', timer = 0;
  var ring = document.createElement('div');
  ring.style.cssText = 'position:fixed;display:none;z-index:2147483647;pointer-events:none;box-sizing:border-box;' +
    'border:6px solid #ffc93c;border-radius:10px;box-shadow:0 0 0 3px #000,0 0 24px #000';

  function picture(e) {
    var all = [e].concat(Array.prototype.slice.call(e.querySelectorAll('img,div,span')));
    for (var i = 0; i < all.length; i++) {
      if (all[i].tagName === 'IMG') {
        var s = all[i].currentSrc || all[i].src;
        if (/^https?:/.test(s)) return s;
      } else {
        var m = /url\(["']?(https?:[^"')]+)/.exec(getComputedStyle(all[i]).backgroundImage);
        if (m) return m[1];
      }
    }
    return '';
  }
  function tiles() {
    return Array.prototype.filter.call(document.querySelectorAll('a[href]'), function (a) {
      var r = a.getBoundingClientRect();
      if (!/\/(photo|album|share)\//.test(a.href)) return false;   // not the memories
      return r.width >= 70 && r.height >= 70 && r.bottom > -innerHeight && r.top < 2 * innerHeight &&
        r.right > 0 && r.left < innerWidth && getComputedStyle(a).visibility !== 'hidden' && picture(a);
    });
  }
  function isPhoto(a) { return /\/photo\//.test(a.href); }
  function kind() { return isPhoto(cur) ? 'photo' : 'link'; }
  function draw() {
    if (!ring.isConnected && document.body) document.body.appendChild(ring);
    if (!cur || !cur.isConnected) { ring.style.display = 'none'; return; }
    var r = cur.getBoundingClientRect();
    ring.style.display = 'block';
    ring.style.left = r.left - 5 + 'px'; ring.style.top = r.top - 5 + 'px';
    ring.style.width = r.width + 10 + 'px'; ring.style.height = r.height + 10 + 'px';
  }
  function select(a) {
    cur = a; href = a.href;
    var r = a.getBoundingClientRect();
    if (r.top < 90 || r.bottom > innerHeight - 20) a.scrollIntoView({block: 'center'});
    draw();
    return kind();
  }
  // Google Photos recycles its tiles while scrolling: find the same photo again.
  function current(list) {
    if (cur && cur.isConnected && list.indexOf(cur) >= 0) return cur;
    cur = null;
    for (var i = 0; i < list.length; i++) if (list[i].href === href) cur = list[i];
    return cur;
  }
  function first(list) {
    var seen = list.filter(function (a) { var r = a.getBoundingClientRect(); return r.top >= 0 && r.bottom <= innerHeight; });
    return (seen.length ? seen : list).sort(function (a, b) {
      var p = a.getBoundingClientRect(), q = b.getBoundingClientRect();
      return Math.abs(p.top - q.top) > 20 ? p.top - q.top : p.left - q.left;
    })[0];
  }
  function scroller(a) {
    for (var e = a && a.parentElement; e; e = e.parentElement) {
      if (e.scrollHeight > e.clientHeight + 20 && /auto|scroll/.test(getComputedStyle(e).overflowY)) return e;
    }
    return document.scrollingElement;
  }
  function pick(list, from, dx, dy) {
    var r = from.getBoundingClientRect(), best = null, low = 1e9;
    list.forEach(function (a) {
      if (a === from) return;
      var q = a.getBoundingClientRect(), score;
      if (dy) {
        var gap = dy > 0 ? q.top - r.bottom : r.top - q.bottom;
        if (gap < -8) return;
        score = gap * 4 + Math.abs(q.left + q.width / 2 - r.left - r.width / 2);
      } else {
        if (Math.min(q.bottom, r.bottom) - Math.max(q.top, r.top) < Math.min(q.height, r.height) / 2) return;
        score = dx > 0 ? q.left - r.right : r.left - q.right;
        if (score < -8) return;
      }
      if (score < low) { low = score; best = a; }
    });
    if (!best && dx > 0) {   // the end of a row goes on in the next one
      var rows = list.filter(function (a) {
        var q = a.getBoundingClientRect();
        return q.top >= r.bottom - 8;
      });
      rows.sort(function (a, b) {
        var p = a.getBoundingClientRect(), q = b.getBoundingClientRect();
        return Math.abs(p.top - q.top) > 20 ? p.top - q.top : p.left - q.left;
      });
      best = rows[0];
    }
    return best;
  }
  function go(dx, dy, again) {
    var list = tiles();
    if (!list.length) return 'none';
    var from = current(list);
    if (!from) return select(first(list));
    var next = pick(list, from, dx, dy);
    if (next) return select(next);
    if (dx < 0) return 'menu';
    var s = scroller(from), down = dy > 0 || dx > 0, before = s.scrollTop;
    s.scrollTop += (down ? 1 : -1) * innerHeight * .6;
    if (s.scrollTop === before) return down ? kind() : dy < 0 ? 'menu' : kind();
    if (!again) { clearTimeout(timer); timer = setTimeout(function () { go(dx, dy, true); }, 350); }
    return 'wait';
  }
  setInterval(function () {
    var list;
    if (!cur || !cur.isConnected) { list = tiles(); if (list.length && !current(list)) select(first(list)); }
    draw();
  }, 250);
  return {
    go: go,
    ok: function () {
      var a = current(tiles());
      if (!a) return '';
      if (isPhoto(a)) return picture(a);
      cur = null; href = ''; a.click();
      return '';
    },
    hide: function (off) { ring.style.visibility = off ? 'hidden' : 'visible'; },
    count: function () { return tiles().length; }
  };
})());
