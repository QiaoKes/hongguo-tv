(function (root) {
  'use strict';
  // One recommendation and one next episode share a single preparation lane.
  // Neither slot attaches media to a second player.
  function create(options) {
    var slot = null, active = null, high = null, low = null, cached = null;
    var now = options.now || Date.now;
    var schedule = options.setTimeout || setTimeout, unschedule = options.clearTimeout || clearTimeout;
    var budget = options.budgetMs || 8000;
    function strategy(target) { return target.prefetch_mode === 'full' ? 'full' : 'range'; }
    function lifetime(target) { return strategy(target) === 'full' ? 110 * 60 * 1000 : 120000; }
    function sameMedia(a, b) {
      return !!(a && b && a.owner === b.owner && a.series_id === b.series_id && a.vid === b.vid &&
        (a.quality || '') === (b.quality || '') && (a.mode || '') === (b.mode || '') &&
        (a.codec_mode || 'default') === (b.codec_mode || 'default') &&
        (a.content_type || '') === (b.content_type || '') && strategy(a) === strategy(b));
    }
    function sameContext(a, b) {
      return !!(a && b && a.owner === b.owner && a.generation === b.generation &&
        a.list_generation === b.list_generation && a.channel === b.channel && a.index === b.index &&
        a.series_id === b.series_id && a.history === b.history &&
        (a.quality || '') === (b.quality || '') && (a.mode || '') === (b.mode || '') &&
        (a.codec_mode || 'default') === (b.codec_mode || 'default') &&
        (a.content_type || '') === (b.content_type || '') && strategy(a) === strategy(b));
    }
    function reused(target) {
      return cached && sameMedia(cached.target, target) && now() - cached.at < lifetime(target) ? cached.data : null;
    }
    function prepare(target, signal, work) {
      var data = reused(target);
      if (data) return Promise.resolve(data);
      return Promise.resolve().then(function () {
        if (signal.aborted) return null;
        return work(target, signal);
      }).then(function (result) {
        if (signal.aborted) return null;
        if (result && result.path) cached = { target: target, data: result, at: now() };
        return result;
      });
    }
    function finish(job, result) {
      if (job.timer) unschedule(job.timer);
      job.timer = null;
      if (active === job) active = null;
      if (job.preempted && !job.cancelled) {
        job.preempted = false;
        low = job;
      } else {
        if (job.signal && job.abortListener) job.signal.removeEventListener('abort', job.abortListener);
        job.resolve(job.cancelled ? null : result);
      }
      pump();
    }
    function cancelJob(job) {
      if (!job || job.cancelled) return;
      job.cancelled = true;
      if (job.controller) job.controller.abort();
      if (high === job) high = null;
      if (low === job) low = null;
      // An aborted fetch still owns the lane until its actual promise settles.
      if (active !== job) finish(job, null);
    }
    function pump() {
      if (active) return;
      var job = high || low;
      if (!job) return;
      if (high === job) high = null;
      if (low === job) low = null;
      if (job.cancelled || job.signal && job.signal.aborted) { finish(job, null); return; }
      active = job;
      job.controller = new AbortController();
      job.timer = schedule(function () { cancelJob(job); }, job.kind === 'recommendation' ? budget : 30000);
      Promise.resolve().then(function () {
        return job.cancelled ? null : job.work(job.controller.signal);
      }).then(function (result) { finish(job, result); }, function () { finish(job, null); });
    }
    function enqueue(kind, work, signal) {
      var job = { kind: kind, work: work, signal: signal, cancelled: false };
      job.promise = new Promise(function (resolve) { job.resolve = resolve; });
      if (signal) {
        job.abortListener = function () { cancelJob(job); };
        signal.addEventListener('abort', job.abortListener, { once: true });
      }
      if (kind === 'recommendation') {
        if (high) cancelJob(high);
        high = job;
        if (active && active.kind === 'episode' && !active.cancelled) {
          active.preempted = true;
          active.controller.abort();
        }
      } else {
        if (low) cancelJob(low);
        low = job;
      }
      pump();
      return job;
    }
    function invalidate(candidate) {
      if (!candidate) return;
      candidate.cancelled = true;
      cancelJob(candidate.job);
    }
    function cancel(pendingOnly) {
      if (!slot || pendingOnly && slot.state === 'ready') return;
      var previous = slot;
      slot = null;
      invalidate(previous);
      if (!pendingOnly) cached = null;
    }
    function maybe(info) {
      if (!info.active || !info.started || info.paused || info.ended || !(info.duration > 0) ||
          !isFinite(info.duration) || !isFinite(info.position) || info.position < 0 ||
          !isFinite(info.stable_seconds) || info.stable_seconds < 1) return;
      if (slot && sameContext(slot.info, info) &&
          !(slot.state === 'ready' && now() - slot.timing.ready_at >= lifetime(info))) return;
      cancel();
      var candidate = { info: info, state: 'pending', target: null, timing: { started_at: now(), ready_at: 0 } };
      slot = candidate;
      candidate.job = enqueue('recommendation', function (signal) {
        candidate.timing.started_at = now();
        return Promise.resolve(options.lookup(info, signal)).then(function (target) {
          if (signal.aborted || candidate.cancelled || slot !== candidate || !target ||
              !/^[0-9]{1,32}$/.test(String(target.vid || '')) || !sameContext(info, target)) return null;
          candidate.target = target;
          return prepare(target, signal, options.prepare);
        });
      });
      candidate.promise = candidate.job.promise.then(function (data) {
        if (candidate.cancelled || slot !== candidate && !candidate.claimed) return null;
        candidate.state = data && data.path ? 'ready' : 'unavailable';
        if (candidate.state === 'ready') { candidate.timing.ready_at = now(); candidate.data = data; }
        return data;
      });
    }
    function matches(context) {
      return !!(slot && !slot.cancelled && sameContext(slot.info, context) &&
        !(slot.state === 'ready' && now() - slot.timing.ready_at >= lifetime(slot.info)));
    }
    function readyForNavigation(context) { return matches(context) && slot.state === 'ready'; }
    function ready(context) {
      if (!readyForNavigation(context) || !slot.target || !slot.data) return null;
      return { info: slot.info, target: slot.target, data: slot.data, expires_at: slot.timing.ready_at + lifetime(slot.info) };
    }
    function keepForNavigation(context) { if (!matches(context)) cancel(); }
    function consume(target) {
      if (!matches(target) || !slot.target || !sameMedia(slot.target, target) ||
          slot.target.episode !== target.episode || Number(slot.target.position) !== Number(target.position)) {
        cancel(); return null;
      }
      var previous = slot;
      slot = null;
      previous.claimed = true;
      return { promise: previous.promise, timing: previous.timing, prefetchMode: strategy(previous.info),
        cancel: function () { invalidate(previous); } };
    }
    function prepareEpisode(target, signal, work) {
      return enqueue('episode', function (internalSignal) { return prepare(target, internalSignal, work); }, signal).promise;
    }
    return { maybe: maybe, keepForNavigation: keepForNavigation, readyForNavigation: readyForNavigation,
      consume: consume, ready: ready, cancel: function () { cancel(); }, cancelPending: function () { cancel(true); }, prepareEpisode: prepareEpisode };
  }
  root.HongguoRecommendationPrefetch = { create: create };
  if (typeof module === 'object' && module.exports) module.exports = root.HongguoRecommendationPrefetch;
})(typeof window !== 'undefined' ? window : globalThis);
