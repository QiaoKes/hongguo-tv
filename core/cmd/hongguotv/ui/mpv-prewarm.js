(function (root) {
  'use strict';
  // File caches remain independent. Native staging never needs a second decoder.
  function create(options) {
    var current = null, sequence = 0, timer = null;
    var now = options.now || Date.now;
    var schedule = options.setTimeout || setTimeout, unschedule = options.clearTimeout || clearTimeout;
    function forget() {
      if (timer !== null) unschedule(timer);
      timer = null;
      current = null;
    }
    function cancel() {
      forget();
      options.cancel('');
    }
    function valid(candidate, info) {
      if (!candidate || !candidate.data || !candidate.data.path || !(candidate.expires_at > now())) return false;
      var owner = candidate.info;
      return !!(owner && owner.owner === info.owner && owner.generation === info.generation &&
        (owner.quality || '') === (info.quality || '') && (owner.mode || '') === (info.mode || '') &&
        (owner.prefetch_mode || '') === (info.prefetch_mode || '') &&
        (owner.codec_mode || 'default') === (info.codec_mode || 'default'));
    }
    function tick(info, recommendation, episode) {
      // A terminal timeupdate can precede ended/automatic navigation. Keep
      // the already warm target until that handoff; never start work at EOF.
      if (info && info.ended && info.active && info.started &&
          current && valid(current.candidate, info)) return;
      if (!info || !info.active || !info.started || info.paused || info.ended || info.seeking ||
          !(info.duration > 0) || !isFinite(info.duration) || !isFinite(info.position) || info.position < 0 ||
          !isFinite(info.stable_seconds) || info.stable_seconds < 1 || !options.canPrepare()) { cancel(); return; }
      // Recommendation is always first, including near the end of an episode.
      var candidate = valid(recommendation, info) ? recommendation : valid(episode, info) ? episode : null;
      if (!candidate) { cancel(); return; }
      var target = candidate.target;
      var identity = JSON.stringify([info.owner, info.generation, target.series_id, target.vid, target.episode,
        target.position || 0, target.quality || '', target.codec_mode || 'default', target.content_type || '',
        target.mode || '', target.prefetch_mode || '', candidate.data.path, info.speed || 1,
        candidate.info.history || '', candidate.info.list_generation, candidate.info.channel, candidate.info.index]);
      if (current && current.identity === identity) return;
      cancel();
      var ticket = 'mpv-prewarm-' + (++sequence);
      if (options.prepare(ticket, candidate.data.path, Number(target.position) || 0, info.speed || 1) === false) return;
      current = { identity: identity, ticket: ticket, candidate: candidate, speed: info.speed || 1,
        kind: candidate === recommendation ? 'recommendation' : 'episode' };
      // Native readiness has a 90s lease. Retire first so a later tick can
      // refresh long episodes without trusting an expired native candidate.
      timer = schedule(cancel, Math.max(1, Math.min(80000, candidate.expires_at - now())));
    }
    // Native play owns the final exact source/position/mode match. Do not
    // destroy its candidate while JS consumes a cache or pauses the old video.
    function preparedFor(query) {
      if (!current || !query || !options.isPrepared || !valid(current.candidate, query)) return false;
      var candidate = current.candidate, target = candidate.target;
      if (target.series_id !== query.series_id || (target.content_type || '') !== (query.content_type || '') ||
          query.vid && target.vid !== query.vid || !(query.speed === undefined || query.speed === current.speed)) return false;
      if (query.recommendation) {
        if (current.kind !== 'recommendation') return false;
        var context = query.recommendation;
        for (var i = 0, fields = ['history', 'list_generation', 'channel', 'index']; i < fields.length; i++) {
          if (candidate.info[fields[i]] !== context[fields[i]]) return false;
        }
      } else if (current.kind !== 'episode' || target.episode !== query.episode ||
          Number(target.position || 0) !== Number(query.position)) return false;
      return !!options.isPrepared(current.ticket);
    }
    function handoff(query) {
      var ready = preparedFor(query) ? { ticket: current.ticket, target: current.candidate.target, source: current.candidate.data.path } : null;
      forget();
      return ready;
    }
    return { tick: tick, cancel: cancel, handoff: handoff };
  }
  root.HongguoMpvPrewarm = { create: create };
  if (typeof module === 'object' && module.exports) module.exports = root.HongguoMpvPrewarm;
})(typeof window !== 'undefined' ? window : globalThis);
