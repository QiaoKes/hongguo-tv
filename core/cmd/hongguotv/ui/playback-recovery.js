(function (root) {
  'use strict';

  function safePreparation(code, stage, details) {
    if (['video_tab', 'video_model', 'multi_video_model', 'multi_video_model_transport', 'device_register', 'fallback_api',
        'source_select', 'range_init', 'media_download', 'media_decrypt', 'cache_write', 'playback_prepare'].indexOf(stage) < 0 ||
        typeof code !== 'string' || !/^[A-Z][A-Z0-9_]{0,63}$/.test(code)) return null;
    var result = { code: code, stage: stage };
    details = details || {};
    ['http_status', 'response_bytes', 'attempt', 'elapsed_ms'].forEach(function (key) {
      if (typeof details[key] === 'number' && isFinite(details[key]) && details[key] >= 0 &&
          (key !== 'http_status' || details[key] >= 100 && details[key] <= 599)) result[key] = Math.floor(details[key]);
    });
    if (['dns', 'tls', 'timeout', 'refused', 'reset', 'unreachable', 'cancelled'].indexOf(details.network_reason) >= 0) result.network_reason = details.network_reason;
    if (typeof details.business_code === 'string' && /^[0-9]{1,16}$/.test(details.business_code)) result.business_code = details.business_code;
    return result;
  }

  function preparationFailure(error) {
    if (!error || error.name === 'AbortError') return null;
    var details = error.preparation || error.videoModel || {};
    var result = safePreparation(error.code, error.stage, details);
    if (result && details.range_failure) {
      // Only one preceding Range attempt, never an unbounded error chain.
      var range = details.range_failure;
      var previous = safePreparation(range.code, range.stage, range);
      if (previous) result.range_failure = previous;
    }
    return result;
  }

  function retryablePreparation(error) {
    if (!error || error.name === 'AbortError' || error.recoveryComplete) return false;
    var failure = preparationFailure(error);
    if (!failure || failure.business_code || failure.network_reason === 'cancelled' ||
        ['video_tab', 'video_model', 'multi_video_model', 'multi_video_model_transport', 'device_register',
          'fallback_api', 'source_select', 'range_init', 'media_download'].indexOf(failure.stage) < 0) return false;
    // The local service may wrap an upstream 403 as 502. Prefer the actual
    // upstream status, and never reinterpret business/key/decrypt errors as
    // transient just because their public HTTP response is a gateway error.
    var status = failure.http_status || Number(error.upstreamStatus) || Number(error.status) || 0;
    if (status >= 400 && status < 500 && status !== 408 && status !== 425) return false;
    if (failure.code === 'VIDEO_SOURCE_TIMEOUT') return failure.stage === 'source_select' && failure.network_reason === 'timeout';
    var source = /^(VIDEO_TAB|VIDEO_MODEL|DEVICE_REGISTER|FALLBACK_API|RANGE_INIT|MEDIA_DOWNLOAD)_(TRANSPORT(?:_TIMEOUT)?|READ(?:_TIMEOUT)?|HTTP|EMPTY|FAILED(?:_TIMEOUT)?)$/.exec(failure.code);
    if (!source) return false;
    var kind = source[2];
    if (kind === 'HTTP') return [408, 425, 500, 502, 503, 504].indexOf(status) >= 0;
    if (kind === 'EMPTY') return !status || status >= 200 && status < 300 || [408, 425, 500, 502, 503, 504].indexOf(status) >= 0;
    return ['timeout', 'dns', 'refused', 'reset', 'unreachable'].indexOf(failure.network_reason) >= 0;
  }

  // Keep automatic recovery deliberately small. A player error must not turn
  // into an unbounded source/player restart loop on a TV.
  function create(options) {
    options = options || {};
    var maximum = Math.max(0, Number(options.maxAttempts) || 1);
    var attempts = 0;
    var refreshed = false;
    function claim() {
      if (!refreshed && attempts < maximum) {
        attempts++;
        refreshed = true;
        return 'refresh';
      }
      return 'stop';
    }
    return {
      reset: function () { attempts = 0; refreshed = false; },
      next: function (context) {
        context = context || {};
        // MPV normally owns its own bounded media fallback. A source that
        // expires while the user has left playback paused is different: the
        // next explicit resume needs one fresh URL, otherwise a stale native
        // error is shown as a permanent playback failure. Keep this opt-in so
        // ordinary MPV errors still cannot restart a session loop.
        if (context.native === 'mpv' && context.resumeAfterLongPause !== true) return 'stop';
        return claim();
      },
      nextPreparation: function (error) { return retryablePreparation(error) ? claim() : 'stop'; },
      attempts: function () { return attempts; }
    };
  }

  root.HongguoPlaybackRecovery = { create: create, preparationFailure: preparationFailure, retryablePreparation: retryablePreparation };
  if (typeof module === 'object' && module.exports) module.exports = root.HongguoPlaybackRecovery;
})(typeof window !== 'undefined' ? window : globalThis);
