const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const source = fs.readFileSync(require.resolve('../core/cmd/hongguotv/ui/native-player.js'), 'utf8');
const appSource = fs.readFileSync(require.resolve('../core/cmd/hongguotv/ui/app.js'), 'utf8');
const mpvBridgeSource = fs.readFileSync(require.resolve('../android/app/src/mpv/java/rocks/aston/hongguotv/MpvPlayerBridge.java'), 'utf8');
const mpvTransitionSource = fs.readFileSync(require.resolve('../android/app/src/mpv/java/rocks/aston/hongguotv/MpvTransitionState.java'), 'utf8');

function FakeClock() {
  this.time = 10000;
  this.sequence = 0;
  this.jobs = [];
}
FakeClock.prototype.now = function () { return this.time; };
FakeClock.prototype.setTimeout = function (callback, delay) {
  const id = ++this.sequence;
  this.jobs.push({id, at: this.time + Math.max(0, Number(delay) || 0), callback});
  return id;
};
FakeClock.prototype.clearTimeout = function (id) {
  this.jobs = this.jobs.filter(job => job.id !== id);
};
FakeClock.prototype.advance = function (duration) {
  const target = this.time + duration;
  let turns = 0, next;
  while ((next = this.jobs.filter(job => job.at <= target).sort((a, b) => a.at - b.at || a.id - b.id)[0])) {
    if (++turns > 1000) throw new Error('fake timer runaway');
    this.jobs = this.jobs.filter(job => job.id !== next.id);
    this.time = next.at;
    next.callback();
  }
  this.time = target;
};

function fixture(engine = 'mpv', options = {}) {
  const listeners = {};
  const frameCallbacks = [];
  const classNames = new Set();
  const rootClassNames = new Set();
  const clock = new FakeClock();
  const values = Object.assign({}, options.storage || {});
  const storage = {
    getItem(key) { return Object.prototype.hasOwnProperty.call(values, key) ? values[key] : null; },
    setItem(key, value) { values[key] = String(value); },
    removeItem(key) { delete values[key]; },
    values
  };
  const domVideo = {
    src: '', currentSrc: '', currentTime: 0, duration: 0, paused: true, ended: false, playbackRate: 1, volume: 1, muted: true,
    readyState: 0, videoWidth: 0, videoHeight: 0, bufferedEnd: 0,
    buffered: { get length() { return domVideo.bufferedEnd > 0 ? 1 : 0; }, start() { return 0; }, end() { return domVideo.bufferedEnd; } },
    classList: {
      toggle(name, on) { if (on) classNames.add(name); else classNames.delete(name); },
      contains(name) { return classNames.has(name); }
    },
    addEventListener(name, listener) { (listeners[name] ||= []).push(listener); },
    getAttribute() { return null; },
    setAttribute() {},
    removeAttribute(name) { if (name === 'src') { this.src = ''; this.currentSrc = ''; } },
    load() { this.readyState = 0; this.currentTime = 0; },
    requestVideoFrameCallback(callback) { frameCallbacks.push(callback); },
    play() { this.paused = false; return Promise.resolve(); },
    pause() { this.paused = true; }
  };
  const document = {
    documentElement: { classList: {
      add(name) { rootClassNames.add(name); },
      remove(name) { rootClassNames.delete(name); },
      contains(name) { return rootClassNames.has(name); }
    } },
    getElementById(id) { return id === 'hero-video' ? domVideo : null; },
    querySelector() { return { getBoundingClientRect() { return { left: 0, top: 0, width: 1280, height: 720 }; } }; }
  };
  const bridge = {
    isAvailable() { return true; },
    engine() { return engine; },
    diagnostics() { return JSON.stringify(this.diagnostic || {}); },
    bounds() {},
    begin() { this.begins++; },
    play(id, payload) { this.plays++; this.lastId = id; this.lastPayload = JSON.parse(payload); },
    plays: 0, resumes: 0, stops: 0, begins: 0, pauses: 0,
    resume() { this.resumes++; },
    pause() { this.pauses++; },
    stop() { this.stops++; },
    lastId: null,
    lastPayload: null,
    volumeCalls: [],
    setVolume(volume, muted) { this.volumeCalls.push({volume, muted}); },
    seekTo() {}
  };
  const window = { HongguoNativePlayer: bridge, addEventListener() {}, location: { origin: options.origin || 'http://127.0.0.1' }, localStorage: storage };
  const context = vm.createContext({
    document,
    window,
    navigator: { userAgent: options.userAgent || 'Mozilla/5.0 Chrome/122.0.6261.94' },
    isFinite,
    setTimeout: clock.setTimeout.bind(clock),
    clearTimeout: clock.clearTimeout.bind(clock),
    Date: { now: clock.now.bind(clock) },
    Promise
  });
  if (options.canPlayType) domVideo.canPlayType = options.canPlayType;
  vm.runInContext(source, context);
  return {
    context, document, domVideo, listeners, bridge, rootClassNames, clock, storage, frameCallbacks,
    emit(name, event = {type: name, target: domVideo}) { (listeners[name] || []).slice().forEach(listener => listener(event)); }
  };
}

function activateNative(f) {
  const proxy = f.document.getElementById('hero-video');
  proxy.src = '/media/test.mp4';
  proxy.play();
  if (!f.context.window.HongguoNativePlaybackAdapter.isNative()) {
    assert.equal(f.context.window.HongguoNativePlaybackAdapter.enableNative(), true);
  }
  return f.bridge.lastId;
}

function installTransitionAudio(f) {
  const part = (start, end) => appSource.slice(appSource.indexOf('  function ' + start + '('),
    appSource.indexOf('  function ' + end + '('));
  vm.runInContext('var playbackAudioHold = null;' + part('holdPlaybackAudio', 'hasLastPlaybackFrame') +
    part('setPlaybackMuted', 'bindPlaybackPresentation'), f.context);
}

function nativeAfterAudioRelease() {
  const f = fixture();
  installTransitionAudio(f);
  const video = f.document.getElementById('hero-video');
  video.volume = .65;
  video.muted = false;
  video.src = '/media/first.mp4';
  f.context.holdPlaybackAudio(1);
  video.play();
  assert.equal(f.context.window.HongguoNativePlaybackAdapter.enableNative(), true);
  f.context.releasePlaybackAudio({generation: 1});
  assert.equal(video.muted, false);
  assert.equal(f.domVideo.muted, true, 'the inactive HTML5 element still holds its old transition mute');
  return {f, video};
}

test('MPV detailed diagnostics are user-triggered and bound to the current native source',()=>{
  const f=fixture('mpv'),adapter=f.context.window.HongguoNativePlaybackAdapter;
  const calls=[];f.bridge.requestDiagnosticSample=id=>calls.push(id);
  assert.equal(adapter.requestDiagnosticSample(),false);
  activateNative(f);
  f.bridge.diagnostic={diagnostic_id:f.bridge.lastPayload.diagnostic_id,engine:'mpv'};
  adapter.nativeDiagnostics();adapter.nativeDiagnostics();
  assert.equal(calls.length,0,'normal snapshot reads never enable trace');
  assert.equal(adapter.requestDiagnosticSample(),true);
  assert.equal(calls[0],f.bridge.lastPayload.diagnostic_id);
  f.document.getElementById('hero-video').src='/media/next.mp4';
  assert.equal(adapter.requestDiagnosticSample(),false,'do not sample the retired native session');
});

test('native playback converts bridge millisecond position and duration to seconds', () => {
  const f = fixture();
  const proxy = f.document.getElementById('hero-video');
  const id = activateNative(f);
  f.context.window.HongguoNativePlayback.progress(id, 5000, 188000);
  assert.equal(proxy.currentTime, 5);
  assert.equal(proxy.duration, 188);
});

test('native playback clamps a position that exceeds the reported duration', () => {
  const f = fixture();
  const proxy = f.document.getElementById('hero-video');
  const id = activateNative(f);
  f.context.window.HongguoNativePlayback.progress(id, 250000, 188000);
  assert.equal(proxy.currentTime, 188);
  assert.equal(proxy.duration, 188);
});

test('MPV edition sends sources only to MPV and resumes without recreating before first frame', async () => {
  const f = fixture('mpv'), video = f.document.getElementById('hero-video');
  video.src = '/media/test.mp4'; video.load(); video.currentTime = 12.5;
  await video.play(); video.pause(); await video.play();
  assert.equal(f.domVideo.src, '');
  assert.equal(f.bridge.plays, 1);
  assert.equal(f.bridge.resumes, 1);
  assert.equal(f.bridge.lastPayload.start_position, 12.5);
  assert.equal(f.bridge.lastPayload.source, 'http://127.0.0.1/media/test.mp4');
});

test('native playback preserves a staged history position across source load', async () => {
  const f = fixture('mpv'), video = f.document.getElementById('hero-video');
  video.src = '/media/history.mp4';
  f.context.window.HongguoNativePlaybackAdapter.setStartPosition(12.5);
  video.load();
  await video.play();
  assert.equal(f.bridge.lastPayload.start_position, 12.5);
});

test('explicit zero position clears a previously staged native resume position', async () => {
  const f = fixture('mpv'), video = f.document.getElementById('hero-video');
  video.src = '/media/history.mp4';
  f.context.window.HongguoNativePlaybackAdapter.setStartPosition(12.5);
  video.load();
  video.src = '/media/selected.mp4';
  f.context.window.HongguoNativePlaybackAdapter.setStartPosition(0);
  video.load();
  await video.play();
  assert.equal(f.bridge.lastPayload.start_position, 0);
});

test('app stages playback position on source changes and leaves native initial seek to the bridge', () => {
  assert.equal((appSource.match(/stageNativePlaybackStartPosition\(/g) || []).length - 1, 3);
  assert.match(appSource, /nativeStartPosition[\s\S]*!nativeStartPosition && position > 0/);
  assert.match(appSource, /function stageNativePlaybackStartPosition\(position\)[\s\S]*adapter\.setStartPosition\(position\)/);
});

test('MPV source replacement ignores old frame, progress and ended callbacks', async () => {
  const f = fixture('mpv'), video = f.document.getElementById('hero-video');
  const playback = f.context.window.HongguoNativePlayback;
  let ends = 0, frames = 0;
  video.addEventListener('ended', () => ends++);
  video.addEventListener('nativeframe', () => frames++);
  video.src = '/media/one.mp4'; await video.play(); const old = f.bridge.lastId;
  video.src = '/media/two.mp4'; await video.play(); const current = f.bridge.lastId;
  playback.event(old, 'frame', {width: 1080, height: 1920});
  playback.progress(old, 100000, 100000); playback.event(old, 'ended');
  assert.equal(ends, 0); assert.equal(frames, 0); assert.equal(video.currentTime, 0);
  playback.event(current, 'frame', {width: 720, height: 1280});
  playback.event(current, 'playing'); playback.progress(current, 5000, 90000);
  assert.equal(frames, 1); assert.equal(video.videoHeight, 1280); assert.equal(video.currentTime, 5);
});

test('MPV source replacement retains the old session until the new play request', async () => {
  const f = fixture('mpv'), video = f.document.getElementById('hero-video');
  const order = [];
  const oldStop = f.bridge.stop;
  const oldBegin = f.bridge.begin;
  const oldPlay = f.bridge.play;
  f.bridge.stop = function () { order.push('stop'); oldStop.call(this); };
  f.bridge.begin = function (id) { order.push('begin'); oldBegin.call(this, id); };
  f.bridge.play = function (id, payload) { order.push('play'); oldPlay.call(this, id, payload); };
  video.src = '/media/one.mp4'; video.load(); await video.play();
  video.src = '/media/two.mp4'; video.load(); await video.play();
  assert.deepEqual(order, ['begin', 'begin', 'play', 'begin', 'begin', 'play']);
  assert.equal(f.bridge.plays, 2);
  assert.equal(f.bridge.stops, 0);
});

test('MPV source replacement keeps the JavaScript path connected to native in-place policy', () => {
  const reset = source.slice(source.indexOf('function resetSource('), source.indexOf('\n  function add('));
  assert.match(reset, /next && bridge\.begin/);
  assert.match(reset, /else if \(bridge\.stop\) bridge\.stop\(\)/);
  assert.match(mpvBridgeSource, /@JavascriptInterface public void begin\(String id\)[\s\S]*if \(destroyed \|\| stopFence\.isActive\(\)\) return;[\s\S]*setPropertyBoolean\("pause", true\)/);
  assert.match(mpvBridgeSource, /old != null && !old\.source\.equals\(source\)[\s\S]*mayReplaceInPlace\(old, nextMode\)/);
});

test('MPV software source replacement is bounded to a healthy shared player and Surface', () => {
  const policy = fs.readFileSync(require.resolve('../android/app/src/mpv/java/rocks/aston/hongguotv/MpvSourceTransitionPolicy.java'), 'utf8');
  assert.match(policy, /currentMode == MpvDecodeMode\.SOFTWARE/);
  assert.match(policy, /nextMode == MpvDecodeMode\.SOFTWARE/);
  assert.match(policy, /currentSessionReady/);
  assert.match(policy, /samePlayerAndSurface/);
  assert.match(policy, /!stopFenceActive/);
  assert.match(policy, /!background/);
  assert.match(mpvBridgeSource, /target\.player\.command\(new String\[\]\{"loadfile", target\.source, "replace"\}\)/);
  assert.match(mpvBridgeSource, /target\.inPlaceReplacement/);
});

test('MPV bridge keeps source replacement serialized and isolates delayed native events', () => {
  const transition = mpvBridgeSource.slice(mpvBridgeSource.indexOf('private void requestStop('), mpvBridgeSource.indexOf('private void retire('));
  const start = mpvBridgeSource.slice(mpvBridgeSource.indexOf('private void start(Session target)'), mpvBridgeSource.indexOf('/** Create/configure the player client'));
  assert.match(transition, /stopFence\.begin\(requestId, expectEndFile\)[\s\S]*player\.commandAsync\(new String\[\]\{"stop"\}, requestId\)/);
  assert.match(mpvBridgeSource, /stopFence\.onCommandReply\(requestId, error\)/);
  assert.match(mpvBridgeSource, /stopFence\.onEndFile\(\)/);
  assert.match(mpvBridgeSource, /stopFence\.onEventsDrained\(\)/);
  assert.match(mpvBridgeSource, /handler\.postDelayed\(stopTimeout, 3000\)/);
  assert.match(start, /setPropertyBoolean\("pause", true\)[\s\S]*command\(new String\[\]\{"loadfile", target\.source, "replace"\}\)/);
  assert.match(mpvBridgeSource, /final Session observed = session/);
  assert.match(mpvBridgeSource, /final long observedGeneration = generation/);
  assert.match(mpvBridgeSource, /observed\.generation != observedGeneration/);
  assert.match(mpvBridgeSource, /session != observed/);
  assert.match(mpvBridgeSource, /observed\.player != active/);
  assert.match(mpvBridgeSource, /if \(!target\.output\.loaded \|\| target\.inPlaceReplacement\) return;/);
});

test('MPV bridge keeps the last rapid source request and carries pause intent across the fence', () => {
  const play = mpvBridgeSource.slice(mpvBridgeSource.indexOf('private void requestPlay('), mpvBridgeSource.indexOf('private void installSession('));
  const finish = mpvBridgeSource.slice(mpvBridgeSource.indexOf('private void finishStopBoundary('), mpvBridgeSource.indexOf('public void onPause()'));
  assert.match(play, /if \(stopFence\.isActive\(\)\)[\s\S]*transition\.queue\(new Session/);
  assert.match(mpvBridgeSource, /if \(stopFence\.isActive\(\)\) \{ transition\.setPlayIntent\(false\); return; \}/);
  assert.match(mpvBridgeSource, /if \(stopFence\.isActive\(\)\) \{ transition\.setPlayIntent\(true\); return; \}/);
  assert.match(finish, /installPendingSessionIfReady\(\);/);
  assert.match(mpvTransitionSource, /T takePendingSessionWhenReady\(boolean ready\)[\s\S]*return ready \? takePendingSession\(\) : null;/);
  assert.match(mpvBridgeSource, /Boolean playIntent = transition\.takePlayIntent\(\);/);
});

test('MPV bridge waits for the stop fence before retiring a player whose Surface was lost', () => {
  const bridge = mpvBridgeSource;
  const surface = bridge.slice(bridge.indexOf('@Override public void surfaceDestroyed'), bridge.indexOf('private void dispose('));
  const stop = bridge.slice(bridge.indexOf('private void requestStop('), bridge.indexOf('private void retire('));
  const finish = bridge.slice(bridge.indexOf('private void finishStopBoundary('), bridge.indexOf('public void onPause()'));
  assert.match(stop, /stopTimeout = \(\) -> \{[\s\S]*stopFence\.onTimeout\(\)[\s\S]*finishStopBoundary\(false\);/);
  assert.match(surface, /surfaceReady = false;\s*surfaceEpoch\+\+;[\s\S]*if \(action == MpvSurfaceLifecyclePolicy\.Action\.DEFER_STOPPING_SESSION\) \{[\s\S]*return;/);
  assert.doesNotMatch(surface, /DEFER_STOPPING_SESSION\) \{\s*finishStopBoundary/);
  assert.doesNotMatch(surface, /retire\(stoppingPlayer\)/);
  assert.match(surface, /MpvSurfaceLifecyclePolicy\.Action\.RECREATE_ACTIVE_SESSION\) guarded\(s/);
  assert.match(surface, /MpvSurfaceLifecyclePolicy\.Action\.RETIRE_ORPHAN/);
  assert.match(stop, /stopSurfaceEpoch = surfaceEpoch;[\s\S]*stopFence\.begin\(/);
  assert.match(finish, /boolean sameSurface = !hadFence \|\| stopSurfaceEpoch == surfaceEpoch;[\s\S]*canReuseStoppedPlayer\([\s\S]*if \(!canReuse\) retire\(stopped\);/);
  assert.match(bridge, /surfaceCreated\(SurfaceHolder surfaceHolder\)[\s\S]*installPendingSessionIfReady\(\)[\s\S]*start\(target\);/);
  assert.match(bridge, /surfaceChanged\(SurfaceHolder surfaceHolder, int format, int w, int h\)[\s\S]*installPendingSessionIfReady\(\)/);
  assert.match(bridge, /private boolean installPendingSessionIfReady\(\)[\s\S]*stopFence\.isActive\(\)[\s\S]*takePendingSessionWhenReady\(surfaceAvailable\(\)\)[\s\S]*installSession\(pending\)/);
  assert.match(bridge, /MpvStartPolicy\.mayStart\(current\(target\), target\.player != null,[\s\S]*getSurface\(\)\.isValid\(\)\)/);
});

test('MPV bridge defers holder resizes during source replacement and avoids redundant Surface layout changes', () => {
  const bounds = mpvBridgeSource.slice(mpvBridgeSource.indexOf('@JavascriptInterface public void bounds('), mpvBridgeSource.indexOf('@Override public void surfaceCreated'));
  const applyBounds = mpvBridgeSource.slice(mpvBridgeSource.indexOf('private boolean applyBounds('), mpvBridgeSource.indexOf('@Override public void surfaceCreated'));
  assert.match(bounds, /left = l; top = t; width = w; height = h;[\s\S]*applyBoundsWhenIdle\(\);/);
  assert.match(mpvBridgeSource, /addOnLayoutChangeListener\([\s\S]*applyBoundsWhenIdle\(\)/);
  assert.match(mpvBridgeSource, /private void applyBoundsWhenIdle\(\) \{\s*if \(!stopFence\.isActive\(\)\) applyBounds\(\);/);
  assert.match(applyBounds, /current\.width == w && current\.height == h[\s\S]*current\.leftMargin == l && current\.topMargin == t[\s\S]*return true;/);
});

test('MPV failure stays native, reports error and ignores late success until explicit retry', async () => {
  const f = fixture('mpv'), video = f.document.getElementById('hero-video');
  const playback = f.context.window.HongguoNativePlayback;
  let errors = 0;
  video.addEventListener('error', () => errors++);
  video.src = '/media/test.mp4'; await video.play(); const old = f.bridge.lastId;
  playback.event(old, 'error', {kind: 'first_frame_timeout'});
  playback.event(old, 'playing'); playback.progress(old, 5000, 90000);
  assert.equal(errors, 1); assert.equal(video.paused, true); assert.equal(video.currentTime, 0);
  assert.equal(f.rootClassNames.has('native-playback'), true); assert.equal(f.domVideo.src, '');
  await video.play(); assert.equal(f.bridge.plays, 2); assert.notEqual(f.bridge.lastId, old);
});

test('optional portrait capture is bound to the active native source and never starts playback', () => {
  const f=fixture('mpv'), adapter=f.context.window.HongguoNativePlaybackAdapter;
  const id=activateNative(f), received=[];
  assert.equal(adapter.domVideo(),f.domVideo);
  assert.equal(adapter.capturePortraitBackdrop(id,'1'),false,'older bridges remain compatible');
  f.bridge.portraitBackdropSupported=()=>true;
  f.bridge.capturePortraitBackdrop=(...args)=>received.push(args);
  f.context.window.HongguoNativePlayback.event(id,'frame',{width:360,height:640});
  f.context.window.HongguoNativePlayback.event(id,'playing');
  const plays=f.bridge.plays;
  assert.equal(adapter.portraitBackdropId(),id);
  assert.equal(adapter.capturePortraitBackdrop(id,'1'),true);
  assert.deepEqual(received,[[id,'1']]);assert.equal(f.bridge.plays,plays);
  assert.equal(adapter.capturePortraitBackdrop('old-source','2'),false);
  f.context.window.HongguoNativePlayback.event(id,'paused');
  assert.equal(adapter.capturePortraitBackdrop(id,'3'),false);
  f.context.window.HongguoNativePlayback.event(id,'playing');
  f.bridge.portraitBackdropSupported=()=>false;
  assert.equal(adapter.capturePortraitBackdrop(id,'4'),false);
  f.bridge.portraitBackdropSupported=()=>true;
  f.document.getElementById('hero-video').src='/media/new.mp4';
  assert.equal(adapter.capturePortraitBackdrop(id,'5'),false);
  assert.equal(received.length,1);
});

test('native preparation uses the exact foreground URL/start/speed payload without changing playback state',()=>{
 const f=fixture('mpv',{origin:'http://127.0.0.1:33041'}),adapter=f.context.window.HongguoNativePlaybackAdapter;
 assert.equal(adapter.canPrewarm(),false,'older bridges do not enable speculative native work');
 assert.equal(adapter.isPrepared('next'),false);
 const calls=[];f.bridge.canPrewarm=()=>true;f.bridge.prepare=(ticket,payload)=>calls.push([ticket,JSON.parse(payload)]);
 f.bridge.cancelPrepare=ticket=>calls.push(['cancel',ticket]);
 f.bridge.isPrepared=ticket=>ticket==='next';
 assert.equal(adapter.isPrepared('next'),true);assert.equal(adapter.isPrepared('stale'),false);
 assert.equal(adapter.canPrewarm(),true);
 assert.equal(adapter.prepare('next','/minireel-proxy/media/abc.mp4',33,1.5),true);
 const prepared=calls[0][1];assert.equal(prepared.source,'http://127.0.0.1:33041/minireel-proxy/media/abc.mp4');
 assert.equal(prepared.start_position,33);assert.equal(prepared.speed,1.5);assert.equal(prepared.paused,true);
 assert.equal(f.bridge.plays,0);assert.equal(f.bridge.begins,0);
 const video=f.document.getElementById('hero-video');video.src='/minireel-proxy/media/abc.mp4';
 adapter.setStartPosition(33);video.playbackRate=1.5;video.play();
 assert.equal(f.bridge.lastPayload.source,prepared.source);assert.equal(f.bridge.lastPayload.start_position,prepared.start_position);
 assert.equal(f.bridge.lastPayload.speed,prepared.speed);assert.equal(f.bridge.lastPayload.paused,false);
 assert.notEqual(f.bridge.lastPayload.diagnostic_id,prepared.diagnostic_id);
 adapter.cancelPrepare('next');assert.deepEqual(calls.at(-1),['cancel','next']);
 adapter.cancelPrepare();assert.deepEqual(calls.at(-1),['cancel','']);
 f.bridge.canPrewarm=()=>false;assert.equal(adapter.prepare('no','/media/no',0,1),false);
 assert.equal(f.bridge.plays,1);
});
