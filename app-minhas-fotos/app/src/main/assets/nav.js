// Remote control navigation for photos.google.com: one tile is selected, arrows jump to the next one.
// __tv.go(dx, dy) -> "photo" | "link" | "wait" | "menu" (past the left or top edge) | "none"; __tv.ok() opens the tile.
// With a photo open (its address has /photo/) the tiles underneath are left alone, and the selection follows the photo.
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
  function id(address) { var m = /\/photo\/([^\/?#]+)/.exec(address); return m ? m[1] : address; }
  function viewing() { return /\/photo\//.test(location.pathname); }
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
    for (var i = 0; i < list.length; i++) if (id(list[i].href) === id(href)) cur = list[i];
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
  // The photos around the selected one in reading order, whether their pictures are there yet or not.
  function strip() {
    var rows = [], l = Array.prototype.filter.call(document.querySelectorAll('a[href*="/photo/"]'), function (a) {
      var r = a.getBoundingClientRect();
      return r.width >= 40 && r.height >= 40;
    }).map(function (a) { return {a: a, r: a.getBoundingClientRect()}; });
    l.sort(function (p, q) { return p.r.top - q.r.top; });
    l.forEach(function (t) {
      var row = rows[rows.length - 1];
      if (row && t.r.top - row[0].r.top < 20) row.push(t); else rows.push([t]);
    });
    return [].concat.apply([], rows.map(function (row) {
      return row.sort(function (p, q) { return p.r.left - q.r.left; });
    })).map(function (t) { return t.a; });
  }
  function video(a) {
    return /^\s*v[ií]deo/i.test(a.getAttribute('aria-label') || '') || /\b\d+:\d\d\b/.test(a.textContent);
  }
  // Moves the selection d photos on: ["ok", picture, is it a video, [pictures to fetch ahead], the nearest video's picture among them] | ["wait"] | ["end"] | ["lost"].
  function step(d) {
    var l = strip(), i = -1;
    l.forEach(function (a, n) { if (id(a.href) === id(href)) i = n; });
    if (i < 0) return ['lost'];
    var a = l[i + d];
    if (!a) {
      var s = scroller(l[i]), before = s.scrollTop;
      s.scrollTop += d * innerHeight * .5;
      return [s.scrollTop === before ? 'end' : 'wait'];
    }
    if (!picture(a)) { a.scrollIntoView({block: 'center'}); return ['wait']; }
    var ahead = [], film = '';
    (d < 0 ? [-1, -2, 1] : [1, 2, -1]).forEach(function (n) {
      var p = l[i + d + n] && picture(l[i + d + n]);
      if (p) ahead.push(p);
      if (p && !film && video(l[i + d + n])) film = p;
    });
    select(a);
    a.scrollIntoView({block: 'center'});
    return ['ok', picture(a), video(a), ahead, film];
  }
  // Videos play in a frame from YouTube, which takes these messages from the page around it (its iframe API).
  var told = null, state = -1;
  function film() {
    return Array.prototype.filter.call(document.querySelectorAll('iframe[src^="https://youtube.googleapis.com/"]'), function (e) {
      var r = e.getBoundingClientRect();
      return r.width > 100 && r.right > 0 && r.left < innerWidth;
    })[0];
  }
  function tell(frame, message) { frame.contentWindow.postMessage(JSON.stringify(message), 'https://youtube.googleapis.com'); }
  function command(frame, name) { tell(frame, {event: 'command', func: name, args: ''}); }
  addEventListener('message', function (e) {
    if (!told || e.source !== told.contentWindow) return;
    try {
      var m = JSON.parse(e.data), now = m.event === 'onStateChange' ? m.info : m.info && m.info.playerState;
      if (typeof now === 'number') state = now;   // 0 ended, 1 playing, 2 paused, 3 loading
    } catch (other) { }
  });
  setInterval(function () {
    var list;
    if (viewing()) { cur = null; href = location.href; ring.style.display = 'none'; return; }
    if (!cur || !cur.isConnected) { list = tiles(); if (list.length && !current(list)) select(first(list)); }
    draw();
  }, 250);
  return {
    go: go,
    step: step,
    ok: function () {
      var a = current(tiles());
      if (!a) return 'none';
      var k = kind();
      cur = null;
      if (k === 'link') href = '';
      ring.style.display = 'none';
      a.click();
      return k;
    },
    hide: function (off) { ring.style.visibility = off ? 'hidden' : 'visible'; },
    // Starts the video just opened: "" until its player is there, "playing" once it plays.
    start: function () {
      var f = film();
      if (!f) return '';
      if (told !== f) { told = f; state = -1; }
      if (state === 1) return 'playing';
      tell(f, {event: 'listening', id: 1});
      if (state !== 3) command(f, 'playVideo');
      return 'starting';
    },
    // OK on the open video: pause, or go on (from the beginning once it ended).
    play: function () {
      var f = film();
      if (f) command(f, state === 1 || state === 3 ? 'pauseVideo' : 'playVideo');
    },
    // What OK does here: "photo" for the app to show (videos too), else the tile's own click (albums).
    kind: function () {
      var a = current(tiles());
      return !a ? 'none' : isPhoto(a) ? 'photo' : 'click';
    },
    // The picture of the selected tile when it is a video, else "".
    film: function () {
      var a = !viewing() && current(tiles());
      return a && isPhoto(a) && video(a) ? picture(a) : '';
    },
    count: function () { return tiles().length; }
  };
})());
