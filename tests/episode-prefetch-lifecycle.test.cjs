const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const source = fs.readFileSync(require.resolve('../core/cmd/hongguotv/ui/app.js'), 'utf8');
const helperStart = source.indexOf('  function cancelFullEpisodePrefetchForPlayback(');
const helperEnd = source.indexOf('\n  function holdPlaybackAudio(', helperStart);
const helper = source.slice(helperStart, helperEnd).trim();
const stalledStart = source.indexOf("  media.addEventListener('stalled'");
const seekingStart = source.indexOf("  media.addEventListener('seeking'", stalledStart);
const stalledListener = source.slice(stalledStart, seekingStart).trim();

function fixture() {
  const callbacks = {};
  const video = {ended: false};
  const calls = [];
  const context = vm.createContext({
    activePlayback: {started: true, ended: false, completed: false, mode: 'full'},
    document: {getElementById: () => video},
    effectiveEpisodePrefetchMode: () => 'full',
    episodePrefetch: {cancelPending: mode => calls.push(mode)},
    media: {addEventListener: (name, callback) => { callbacks[name] = callback; }},
    scheduleRangeStallFallback() {}
  });
  vm.runInContext(helper + '\n' + stalledListener, context);
  return {callbacks, calls, context, video};
}

test('a stalled current episode cancels only the unfinished full-file predownload', () => {
  const f = fixture();
  f.callbacks.stalled();
  assert.deepEqual(f.calls, ['full']);
});

test('a terminal media pause does not cancel the next episode at the natural end', () => {
  const f = fixture();
  f.video.ended = true;
  f.context.cancelFullEpisodePrefetchForPlayback(f.context.activePlayback);
  assert.deepEqual(f.calls, []);
});

test('Range mode and completed predownloads are not cancelled by a stall or pause', () => {
  const f = fixture();
  f.context.effectiveEpisodePrefetchMode = () => 'range';
  f.callbacks.stalled();
  f.context.effectiveEpisodePrefetchMode = () => 'full';
  f.context.activePlayback.completed = true;
  f.context.cancelFullEpisodePrefetchForPlayback(f.context.activePlayback);
  assert.deepEqual(f.calls, []);
});


test('early full prefetch is enabled only for an automatic MPV session whose native binding is ready', () => {
  const {prefetchThreshold} = require('../core/cmd/hongguotv/ui/episode-prefetch.js');
  const start=source.indexOf('  function maybePrefetchNextEpisode(');
  const end=source.indexOf('  function cancelFullEpisodePrefetchForPlayback(',start);
  for(const [engine,codec,ready,expected] of [['mpv','auto',true,1],['mpv','auto',false,12],['mpv','software',true,12],['webview','default',true,10]]) {
    const requests=[];
    const context=vm.createContext({
      activePlayback:{item:{series_id:'123'},vid:'111',episode:1,generation:3,started:true,stableSince:Date.now()-1500},
      feedGeneration:3,accountEpoch:2,playbackPreferences:{quality:'1080P'},qualityPrevious:null,applicationInBackground:false,
      playbackEngineName:()=>engine,playbackCodecMode:()=>codec,mpvInPlaceReplaceAvailable:()=>ready,
      effectiveEpisodePrefetchMode:()=> 'full',rangePlaybackEnabled:()=>true,isPlaybackPage:()=>true,applicationHidden:()=>false,
      episodePrefetch:{maybe:info=>requests.push(info),peek:()=>null},HongguoEpisodePrefetch:{prefetchThreshold}
    });
    vm.runInContext(source.slice(start,end),context);
    context.maybePrefetchNextEpisode({duration:65,currentTime:1.5,paused:false,ended:false});
    assert.equal(requests.length,1);
    assert.equal(requests[0].prefetch_after_seconds,expected,engine+':'+codec+':'+ready);
  }
});
