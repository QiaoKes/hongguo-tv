(function () {
  'use strict';
  function t(key, fallback, params) {
    var i18n = window.HongguoI18n;
    return i18n && i18n.t ? i18n.t(key, params, fallback) : fallback;
  }

  // Android has one playback engine. Other platforms keep their own adapters.
  var domVideo = document.getElementById('hero-video');
  var bridge = window.HongguoNativePlayer;
  var nativeEnabled = false,
    nativeRequested = false;
  try {
    nativeEnabled = !!(
      bridge &&
      bridge.isAvailable &&
      bridge.isAvailable() &&
      bridge.engine() === 'mpv'
    );
  } catch (ignored) {}
  if (!domVideo || !nativeEnabled) {
    window.HongguoNativePlaybackAdapter = {
      enabled: false,
      video: function () {
        return domVideo;
      },
    };
    return;
  }
  document.documentElement.classList.add('native-playback');

  var listeners = {};
  var sequence = 0;
  var loadId = 'hongguo-' + ++sequence;
  // Diagnostic identity is independent of callback IDs, which restart when
  // the page reloads. Never match a persisted snapshot from an earlier page.
  var diagnosticPage =
    Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 12);
  var nativeDiagnosticId = '';
  var state = {
    source: '',
    currentTime: 0,
    startPosition: 0,
    duration: NaN,
    paused: true,
    ended: false,
    seeking: false,
    readyState: 0,
    videoWidth: 0,
    videoHeight: 0,
    seekPending: false,
    playbackRate: 1,
    volume: 1,
    muted: true,
    started: false,
  };
  function isNative() {
    return true;
  }
  function notifyPlaybackActive(active) {
    try {
      if (
        window.HongguoTVInput &&
        typeof window.HongguoTVInput.setPlaybackActive === 'function'
      ) {
        window.HongguoTVInput.setPlaybackActive(active);
      }
    } catch (ignored) {}
  }
  function dispatch(name, detail) {
    var list = (listeners[name] || []).slice();
    list.forEach(function (listener) {
      try {
        listener.call(proxy, detail || { type: name, target: proxy });
      } catch (ignored) {}
    });
  }
  function setClass(name, value) {
    domVideo.classList.toggle(name, !!value);
  }
  function syncBounds() {
    try {
      var node = document.querySelector('.hero-media') || domVideo;
      var rect = node.getBoundingClientRect();
      var width =
        window.innerWidth || document.documentElement.clientWidth || 1;
      var height =
        window.innerHeight || document.documentElement.clientHeight || 1;
      if (rect.width > 1 && rect.height > 1 && bridge.bounds) {
        bridge.bounds(
          rect.left / width,
          rect.top / height,
          rect.width / width,
          rect.height / height
        );
      }
    } catch (ignored) {}
  }
  function localSource(path) {
    if (!path) return '';
    if (/^https?:\/\//i.test(path)) return path;
    return (window.location.origin || '') + path;
  }
  function playPayload(source, position, speed, paused, diagnosticId) {
    return JSON.stringify({
      source: localSource(source),
      start_position: position || 0,
      paused: !!paused,
      speed: speed || 1,
      diagnostic_id: diagnosticId,
    });
  }
  function invokePlay() {
    if (!state.source) return;
    syncBounds();
    nativeDiagnosticId = diagnosticPage + '-' + loadId;
    var payload = playPayload(state.source, state.currentTime, state.playbackRate, false, nativeDiagnosticId);
    try {
      nativeRequested = true;
      bridge.play(loadId, payload);
    } catch (error) {
      nativeRequested = false;
      dispatch('error', error);
    }
  }
  function resetSource(next) {
    notifyPlaybackActive(false);
    nativeRequested = false;
    nativeDiagnosticId = '';
    loadId = 'hongguo-' + ++sequence;
    try {
      if (next && bridge.begin) bridge.begin(loadId);
      else if (bridge.stop) bridge.stop();
    } catch (ignoredStop) {}
    state.source = next;
    state.currentTime = 0;
    state.startPosition = 0;
    state.duration = NaN;
    state.paused = true;
    state.ended = false;
    state.seeking = false;
    state.readyState = 0;
    state.videoWidth = 0;
    state.videoHeight = 0;
    state.seekPending = false;
    state.started = false;
    proxy.error = null;
    proxy.networkState = next ? 2 : 0;
    dispatch('emptied');
  }

  function add(name, listener) {
    if (!listeners[name]) listeners[name] = [];
    listeners[name].push(listener);
  }
  function remove(name, listener) {
    var list = listeners[name] || [],
      index = list.indexOf(listener);
    if (index >= 0) list.splice(index, 1);
  }

  var proxy = {
    setSourceCodec: function () {},
    getAttribute: function (name) {
      return name === 'src'
        ? state.source || null
        : domVideo.getAttribute(name);
    },
    setAttribute: function (name, value) {
      if (name === 'src') proxy.src = value;
      else domVideo.setAttribute(name, value);
    },
    removeAttribute: function (name) {
      if (name === 'src') proxy.src = '';
      else domVideo.removeAttribute(name);
    },
    addEventListener: add,
    removeEventListener: remove,
    dispatchEvent: function (event) {
      if (event && event.type) dispatch(event.type, event);
      return true;
    },
    load: function () {
      loadId = 'hongguo-' + ++sequence;
      nativeRequested = false;
      nativeDiagnosticId = '';
      proxy.error = null;
      state.currentTime = state.startPosition;
      state.duration = NaN;
      state.paused = true;
      state.ended = false;
      state.seeking = false;
      state.readyState = 0;
      state.videoWidth = 0;
      state.videoHeight = 0;
      state.seekPending = false;
      state.started = false;
      try {
        bridge.begin(loadId);
      } catch (ignored) {}
      dispatch('emptied');
    },
    play: function () {
      if (!state.source)
        return Promise.reject(
          new Error(t('content.noMediaUrl', '没有播放地址'))
        );
      state.paused = false;
      state.ended = false;
      if (nativeRequested && bridge.resume) {
        try {
          bridge.resume();
        } catch (ignored) {}
      } else invokePlay();
      return Promise.resolve();
    },
    pause: function () {
      state.paused = true;
      notifyPlaybackActive(false);
      if (bridge.pause)
        try {
          bridge.pause();
        } catch (ignored) {}
      dispatch('pause');
    },
    classList: domVideo.classList,
    style: domVideo.style,
    error: null,
    networkState: 0,
    buffered: {
      length: 0,
      start: function () {
        return 0;
      },
      end: function () {
        return 0;
      },
    },
  };
  Object.defineProperties(proxy, {
    src: {
      get: function () {
        return state.source;
      },
      set: function (value) {
        var next = value == null ? '' : String(value);
        if (next !== state.source) {
          resetSource(next);
          return;
        }
        state.source = next;
        proxy.networkState = state.source ? 2 : 0;
        if (!state.source) setClass('has-source', false);
      },
    },
    currentTime: {
      get: function () {
        return state.currentTime;
      },
      set: function (value) {
        var next = Number(value);
        if (!isFinite(next)) return;
        state.seeking = true;
        state.seekPending = true;
        state.currentTime = Math.max(0, next);
        dispatch('seeking');
        if (bridge.seekTo)
          try {
            bridge.seekTo(state.currentTime);
          } catch (ignored) {}
      },
    },
    duration: {
      get: function () {
        return state.duration;
      },
    },
    paused: {
      get: function () {
        return state.paused;
      },
    },
    ended: {
      get: function () {
        return state.ended;
      },
    },
    seeking: {
      get: function () {
        return state.seeking;
      },
    },
    readyState: {
      get: function () {
        return state.readyState;
      },
    },
    videoWidth: {
      get: function () {
        return state.videoWidth;
      },
    },
    videoHeight: {
      get: function () {
        return state.videoHeight;
      },
    },
    playbackRate: {
      get: function () {
        return state.playbackRate;
      },
      set: function (value) {
        var next = Number(value);
        if (!isFinite(next) || next <= 0) return;
        state.playbackRate = next;
        if (bridge.setSpeed)
          try {
            bridge.setSpeed(next);
          } catch (ignored) {}
      },
    },
    defaultPlaybackRate: {
      get: function () {
        return state.playbackRate;
      },
      set: function (value) {
        proxy.playbackRate = value;
      },
    },
    volume: {
      get: function () {
        return state.volume;
      },
      set: function (value) {
        var next = Math.max(0, Math.min(1, Number(value)));
        if (!isFinite(next)) return;
        state.volume = next;
        state.muted = next === 0;
        if (bridge.setVolume)
          try {
            bridge.setVolume(next, state.muted);
          } catch (ignored) {}
        dispatch('volumechange');
      },
    },
    muted: {
      get: function () {
        return state.muted;
      },
      set: function (value) {
        state.muted = !!value;
        if (bridge.setVolume)
          try {
            bridge.setVolume(state.volume, state.muted);
          } catch (ignored) {}
        dispatch('volumechange');
      },
    },
  });

  window.HongguoNativePlayback = {
    event: function (id, name, detail) {
      if (!isNative() || id !== loadId) return;
      detail = detail || {};
      if (name === 'buffering' || name === 'waiting') {
        state.readyState = 1;
        state.seeking = false;
        dispatch('waiting', detail);
        return;
      }
      if (name === 'outputstate') {
        dispatch('nativeoutputstate', {
          type: 'nativeoutputstate',
          coreIdle: detail.core_idle,
        });
        return;
      }
      if (name === 'frame') {
        state.readyState = 3;
        state.videoWidth = Number(detail.width) || 0;
        state.videoHeight = Number(detail.height) || 0;
        dispatch('nativeframe', {
          type: 'nativeframe',
          nativeFrame: true,
          width: state.videoWidth,
          height: state.videoHeight,
          coreIdle: detail.core_idle,
        });
        dispatch('loadedmetadata');
        dispatch('loadeddata');
        dispatch('canplay');
        return;
      }
      if (name === 'playing') {
        state.started = true;
        state.paused = false;
        state.ended = false;
        state.seeking = false;
        state.readyState = Math.max(3, state.readyState);
        notifyPlaybackActive(true);
        dispatch('playing', detail);
        return;
      }
      if (name === 'paused') {
        state.paused = true;
        notifyPlaybackActive(false);
        dispatch('pause', detail);
        return;
      }
      if (name === 'ended') {
        state.ended = true;
        state.paused = true;
        state.seeking = false;
        notifyPlaybackActive(false);
        dispatch('ended', detail);
        return;
      }
      if (name === 'error') {
        notifyPlaybackActive(false);
        {
          state.paused = true;
          state.started = false;
          state.readyState = 0;
          nativeRequested = false;
          loadId = 'hongguo-' + ++sequence;
          proxy.error = {
            code: 3,
            message: detail.kind || t('content.mpvFailed', 'MPV 播放失败'),
          };
          dispatch('error', { type: 'error', target: proxy, detail: detail });
        }
      }
    },
    progress: function (id, position, duration) {
      if (!isNative() || id !== loadId) return;
      // The MPV bridge reports both values in milliseconds. Keep the adapter's
      // HTMLMediaElement-compatible state in seconds; leaving position in ms
      // makes the timeline clamp to 100% almost immediately on native playback.
      var positionMs = Number(position);
      var durationMs = Number(duration);
      state.currentTime =
        isFinite(positionMs) && positionMs >= 0 ? positionMs / 1000 : 0;
      state.duration =
        isFinite(durationMs) && durationMs > 0 ? durationMs / 1000 : NaN;
      if (isFinite(state.duration) && state.currentTime > state.duration)
        state.currentTime = state.duration;
      if (state.seekPending) {
        state.seekPending = false;
        state.seeking = false;
        dispatch('seeked');
      } else state.seeking = false;
      dispatch('timeupdate');
    },
  };
  window.HongguoNativePlaybackAdapter = {
    enabled: true,
    engine: 'mpv',
    video: function () {
      return proxy;
    },
    domVideo: function () {
      return domVideo;
    },
    isNative: isNative,
    canPrewarm: function () {
      try { return !!(bridge.canPrewarm && bridge.prepare && bridge.cancelPrepare && bridge.canPrewarm()); }
      catch (ignoredPrewarm) { return false; }
    },
    isPrepared: function (ticket) {
      try { return !!(ticket && bridge.isPrepared && bridge.isPrepared(ticket)); }
      catch (ignoredPrewarm) { return false; }
    },
    prepare: function (ticket, source, position, speed) {
      if (!window.HongguoNativePlaybackAdapter.canPrewarm()) return false;
      try {
        var start = Number(position);
        start = isFinite(start) && start > 0 ? Math.min(start, 86400) : 0;
        bridge.prepare(ticket, playPayload(source, start, speed, true, diagnosticPage + '-' + ticket));
        return true;
      } catch (ignoredPrewarm) { return false; }
    },
    cancelPrepare: function (ticket) {
      try { if (bridge.cancelPrepare) bridge.cancelPrepare(ticket || ''); } catch (ignoredPrewarm) {}
    },
    capturePortraitBackdrop: function (id, ticket) {
      if (
        !isNative() ||
        id !== loadId ||
        !state.started ||
        state.paused ||
        !bridge.capturePortraitBackdrop
      )
        return false;
      try {
        if (
          !bridge.portraitBackdropSupported ||
          !bridge.portraitBackdropSupported()
        )
          return false;
        bridge.capturePortraitBackdrop(id, ticket);
        return true;
      } catch (ignoredBackdrop) {
        return false;
      }
    },
    portraitBackdropId: function () {
      return isNative() ? loadId : '';
    },
    requestDiagnosticSample: function () {
      if (
        !isNative() ||
        !state.source ||
        !nativeDiagnosticId ||
        !bridge.requestDiagnosticSample
      )
        return false;
      try {
        bridge.requestDiagnosticSample(nativeDiagnosticId);
        return true;
      } catch (ignoredSample) {
        return false;
      }
    },
    nativeDiagnostics: function () {
      if (!isNative() || !state.source || !nativeDiagnosticId) return {};
      try {
        var value = JSON.parse(bridge.diagnostics());
        return value && value.diagnostic_id === nativeDiagnosticId ? value : {};
      } catch (ignoredDiagnostic) {
        return {};
      }
    },
    diagnostics: function () {
      return null;
    },
    setStartPosition: function (seconds) {
      var value = Number(seconds);
      state.startPosition =
        isFinite(value) && value > 0 ? Math.min(value, 86400) : 0;
      if (isNative()) state.currentTime = state.startPosition;
    },
    syncBounds: syncBounds,
    enableNative: function () {
      return true;
    },
  };
  // app.js intentionally keeps its established DOM lookup contract. Redirect
  // only this media element so existing focus, history and test seams remain
  // unchanged while the native adapter supplies the media-like surface.
  var originalGetElementById = document.getElementById.bind(document);
  document.getElementById = function (id) {
    return id === 'hero-video' ? proxy : originalGetElementById(id);
  };
  window.addEventListener('resize', syncBounds);
  window.addEventListener('orientationchange', syncBounds);
})();
