(function (root, factory) {
  'use strict';
  var api = factory();
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.HongguoEngagement = api;
}(typeof window !== 'undefined' ? window : this, function () {
  'use strict';
  function text(key, fallback) {
    var root = typeof window !== 'undefined' ? window : this;
    return root && root.HongguoI18n && typeof root.HongguoI18n.t === 'function' ? root.HongguoI18n.t(key, null, fallback) : fallback;
  }
  function countText(value) {
    if (!validCount(value)) return '—';
    if (value < 10000) return String(value);
    var unit = value >= 100000000 ? 100000000 : 10000;
    return (Math.floor(value / unit * 10) / 10).toFixed(1).replace(/\.0$/, '') + (unit === 10000 ? text('ui.unitTenThousand', '万') : text('ui.unitBillion', '亿'));
  }
  function validCount(value) {
    return typeof value === 'number' && isFinite(value) && value >= 0 && value <= 9007199254740991 && Math.floor(value) === value;
  }
  function complete(value) { return value && validCount(value.likes) && validCount(value.favorites) && validCount(value.comments); }
  function create(options) {
    var epoch = 0, target = null, data = null, request = null, cache = {}, retryTimer = null;
    var now = options.now || Date.now, later = options.setTimeout || setTimeout, unschedule = options.clearTimeout || clearTimeout;
    function key(item) { return item.series_id + ':' + item.vid; }
    var prewarmRequests = {};
    function cancel() {
      if (retryTimer !== null) unschedule(retryTimer); retryTimer = null;
      if (request && request.abort) request.abort(); request = null;
      Object.keys(prewarmRequests).forEach(function (id) {
        var pending = prewarmRequests[id];
        if (pending && pending.request && pending.request.abort) pending.request.abort();
      });
      prewarmRequests = {};
      ++epoch;
    }
    function clear() { cancel(); target = null; data = null; options.render(null, null); }
    function select(item, force) {
      if (!item || !item.series_id || !item.vid) { clear(); return; }
      var same = target && key(target) === key(item), stored = cache[key(item)];
      if (!force && same && (request || retryTimer !== null || complete(data) && stored && now() - stored.at < 45000)) { options.render(target, data); return; }
      cancel(); target = { series_id: item.series_id, vid: item.vid }; data = null;
      var id = key(target), current = target, generation = epoch;
      if (stored && (same || now() - stored.at < 45000)) data = stored.data;
      options.render(target, data);
      if (complete(data) && stored && now() - stored.at < 45000 && !force) return;
      function active() { return epoch === generation && target === current; }
      function retry(attempt, error) {
        // Retry a transient/partial read twice; never loop on login or bad IDs.
        if (!active() || attempt >= 2 || error && error.status && error.status < 500 && error.status !== 408 && error.status !== 429) return;
        retryTimer = later(function () {
          if (!active()) return;
          retryTimer = null;
          if (!options.canRetry || options.canRetry()) load(attempt + 1);
        }, attempt === 0 ? 1000 : 3000);
      }
      function load(attempt) {
        request = options.request(current);
        request.promise.then(function (result) {
          if (!active()) return;
          request = null;
          if (!result || result.series_id !== current.series_id || result.vid !== current.vid) { retry(attempt); return; }
          var value = { likes: result.likes, favorites: result.favorites, comments: result.comments, episode_cover: result.episode_cover || '' };
          // A partial refresh must not erase valid counts already on screen.
          if (data) ['likes', 'favorites', 'comments'].forEach(function (field) {
            if (!validCount(value[field]) && validCount(data[field])) value[field] = data[field];
          });
          if (result.metadata) value.metadata = result.metadata;
          if (result.rank_badge) value.rank_badge = result.rank_badge;
          data = value;
          var keys = Object.keys(cache); if (keys.length >= 48) delete cache[keys[0]];
          cache[id] = { at: now(), data: data }; options.render(target, data);
          if (!complete(data)) retry(attempt);
        }, function (error) {
          if (!active()) return;
          request = null; options.render(target, data); retry(attempt, error);
        });
      }
      load(0);
    }
    function adjust(kind, amount, item) {
      if (!target || !item || key(target) !== key(item) || !data) return;
      var field = kind === 'like' ? 'likes' : 'favorites';
      if (typeof data[field] !== 'number') return;
      if (field === 'favorites') Object.keys(cache).forEach(function (id) {
        if (id.indexOf(target.series_id + ':') === 0 && typeof cache[id].data.favorites === 'number') cache[id].data.favorites = Math.max(0, cache[id].data.favorites + amount);
      });
      else data.likes = Math.max(0, data.likes + amount);
      options.render(target, data);
    }
    function commentTotal(item, total) {
      if (target && item && key(target) === key(item) && validCount(total)) {
        if (!data) data = {};
        data.comments = total;
        cache[key(target)] = { at: now(), data: data }; options.render(target, data);
      }
    }
    function prewarm(item) {
      if (!item || !item.series_id || !item.vid) return Promise.resolve(null);
      var id = key(item), stored = cache[id];
      if (stored && now() - stored.at < 45000) return Promise.resolve(stored.data);
      if (prewarmRequests[id]) return prewarmRequests[id].promise;
      var current = { series_id: item.series_id, vid: item.vid };
      var pending = { request: options.request(current), promise: null };
      prewarmRequests[id] = pending;
      pending.promise = pending.request.promise.then(function (result) {
        if (prewarmRequests[id] !== pending || !result || result.series_id !== current.series_id || result.vid !== current.vid) return null;
        var value = { likes: result.likes, favorites: result.favorites, comments: result.comments, episode_cover: result.episode_cover || '' };
        if (result.metadata) value.metadata = result.metadata;
        if (result.rank_badge) value.rank_badge = result.rank_badge;
        var keys = Object.keys(cache); if (keys.length >= 48) delete cache[keys[0]];
        cache[id] = { at: now(), data: value };
        return value;
      }, function () { return null; });
      pending.promise = pending.promise.then(function (value) {
        if (prewarmRequests[id] === pending) delete prewarmRequests[id];
        return value;
      }, function () {
        if (prewarmRequests[id] === pending) delete prewarmRequests[id];
        return null;
      });
      return pending.promise;
    }
    return { select: select, prewarm: prewarm, clear: clear, adjust: adjust, commentTotal: commentTotal,
      resetAccount: function () { clear(); cache = {}; } };
  }
  return { countText: countText, create: create };
}));
