const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const HongguoEpisodePrefetch = require('../core/cmd/hongguotv/ui/episode-prefetch.js');
const HongguoRecommendationPrefetch = require('../core/cmd/hongguotv/ui/recommendation-prefetch.js');
const HongguoMpvPrewarm = require('../core/cmd/hongguotv/ui/mpv-prewarm.js');
const source=fs.readFileSync(require.resolve('../core/cmd/hongguotv/ui/app.js'),'utf8');
const slice=(a,b)=>source.slice(source.indexOf('  function '+a+'('),source.indexOf('  function '+b+'('));
const tick=()=>new Promise(resolve=>setImmediate(resolve));
function deferred(){let resolve;const promise=new Promise(r=>resolve=r);return {promise,resolve};}
function fixture({entry=null,item={},detail={},android=true,engine='mpv',mode='full',page='recommend',detailGate=null,prewarm=false}={}){
  const calls=[],lookups=[],nativeCalls=[];
  const current={series_id:'100',episode_count:3,vid_list:['101','102','103']};
  const next={series_id:'200',episode_count:3,vid_list:['201','202','203'],...item};
  const entries=entry?[{drama:next,...entry}]:[];
  const c=vm.createContext({Promise,AbortController,URLSearchParams,Date,Math,Number,Object,console,setTimeout,clearTimeout,
    HongguoEpisodePrefetch,HongguoRecommendationPrefetch,HongguoMpvPrewarm,window:{HongguoNativePlaybackAdapter:{
      canPrewarm:()=>prewarm,prepare:(...args)=>{nativeCalls.push(['prepare',...args]);return true;},
      cancelPrepare:ticket=>nativeCalls.push(['cancel',ticket])}},androidShell:android,
    feedItems:[current,next],feedIndex:0,feedGeneration:3,accountEpoch:2,feedPager:{generation:7},
    libraryLoaded:true,libraryData:{entries},applicationInBackground:false,qualityPrevious:null,engagement:null,
    playbackPreferences:{quality:'1080P',prefetch_mode:mode},activePlayback:{item:current,episode:1,vid:'101',generation:3,owner:2,started:true,stableSince:Date.now()-2000},
    playbackEngineName:()=>engine,playbackCodecMode:()=> 'auto',mpvInPlaceReplaceAvailable:()=>true,rangePlaybackEnabled:()=>true,
    pageMode:()=>page,recommendationChannel:()=> '16',applicationHidden:()=>false,isPlaybackPage:()=>true,
    effectiveEpisodePrefetchMode:()=>mode,
    getDetail:async(i,s)=>{lookups.push({series:i.series_id,signal:s});if(detailGate&&i.series_id==='200')await detailGate.promise;return i.series_id==='200'?{...next,...detail}:current;},
    fetchData:async(url,options)=>{calls.push({url,signal:options.signal});const params=new URL(url,'http://local').searchParams;return {path:'/media/'+params.get('vid'),mode:params.get('mode')||'full'};}
  });
  vm.runInContext(slice('playbackContentType','recommendationPrefetchContext').split('  // webOS can leave')[0],c);
  vm.runInContext(slice('libraryEntry','libraryTime')+slice('resumeEpisode','clockText')+slice('firstVid','getDetail')+slice('progressFingerprint','lastAutoRecommendationSeries'),c);
  vm.runInContext(slice('recommendationPrefetchContext','holdPlaybackAudio'),c);
  vm.runInContext(source.slice(source.indexOf('  var episodePrefetch ='),source.indexOf('  var applicationInBackground =')),c);
  return {c,calls,lookups,nativeCalls,current,next,entries,video:{duration:120,currentTime:2,paused:false,ended:false}};
}
test('actual app schedules next recommendation before next episode using the selected full/Range strategy',async()=>{
  for(const mode of ['full','range']){
    const f=fixture({mode});f.c.maybePrefetchNextEpisode(f.video);await tick();
    const params=f.calls.map(call=>new URL(call.url,'http://local').searchParams);
    assert.deepEqual(params.map(p=>p.get('vid')),['201','102']);
    for(const p of params){assert.equal(p.get('prefetch'),'1');assert.equal(p.get('codec_mode'),'auto');assert.equal(p.get('mode'),mode==='full'?null:'range');}
    assert.equal(f.c.recommendationPrefetch.readyForNavigation(f.c.recommendationPrefetchContext(1,3)),true);
  }
});
test('only Android MPV recommendation playback enables the recommendation slot',async()=>{
  for(const options of [{android:false},{engine:'webview'},{page:'player'}]){
    const f=fixture(options);f.c.activePlayback.stableSince=Date.now()-20000;f.c.maybePrefetchNextEpisode(f.video);await tick();
    assert.deepEqual(f.calls.map(call=>new URL(call.url,'http://local').searchParams.get('vid')),['102']);
    assert.equal(f.c.recommendationPrefetchContext(1,3),null);
  }
});
test('prefetched episode and position exactly follow actual history resume including absent episode counts',async()=>{
  const cases=[
    [{},3,undefined,'201',1,0],
    [{last_played_at:1,episode:2,position:33,completed:false},3,undefined,'202',2,33],
    [{last_played_at:1,episode:2,position:120,completed:true},3,undefined,'203',3,0],
    [{last_played_at:1,episode:3,position:120,completed:true},3,undefined,'201',1,0],
    [{last_played_at:1,episode:3,position:120,completed:true},0,0,'201',1,0],
    [{last_played_at:1,episode:2,position:18,completed:false},0,3,'202',2,18]
  ];
  for(const [entry,count,detailCount,vid,episode,position] of cases){
    const f=fixture({entry,item:{episode_count:count},detail:{episode_count:detailCount}});
    const info=f.c.recommendationPrefetchContext(1,3);
    const target=await f.c.lookupRecommendationPrefetch(info,new AbortController().signal);
    assert.equal(target.vid,vid);assert.equal(target.episode,episode);assert.equal(target.position,position);
    assert.deepEqual(f.entries[0],{drama:f.next,...entry},'prefetch must never rewrite the real history');
  }
});
test('creator-album recommendation looks up authoritative upload VIDs with playback type 1001',async()=>{
  const f=fixture({item:{content_type:'1003',vid:'999',vid_list:[]},detail:{vid:'201',vid_list:['201','202']}});
  f.c.maybePrefetchNextEpisode(f.video);await tick();
  const params=new URL(f.calls[0].url,'http://local').searchParams;
  assert.equal(params.get('vid'),'201');assert.equal(params.get('content_type'),'1001');
  assert.equal(f.next.content_type,'1003');
});
test('an updated history fingerprint invalidates prepared media while actual resume follows the new history',async()=>{
  const f=fixture({entry:{last_played_at:1,episode:1,position:10}});
  f.c.maybePrefetchNextEpisode(f.video);await tick();const old=f.c.recommendationPrefetchContext(1,3);
  f.entries[0].episode=2;f.entries[0].position=25;f.entries[0].last_played_at=2;
  const current=f.c.recommendationPrefetchContext(1,3);
  assert.equal(f.c.recommendationPrefetch.consume({...current,vid:'202',episode:2,position:25}),null);
  assert.notEqual(old.history,current.history);
  assert.equal((await f.c.lookupRecommendationPrefetch(current,new AbortController().signal)).episode,2);
});
test('account, list, navigation generation and late history changes reject an unfinished detail lookup',async()=>{
  for(const mutate of [f=>f.c.accountEpoch++,f=>f.c.feedGeneration++,f=>f.c.feedPager.generation++,f=>f.c.feedItems[1]={series_id:'300'},f=>f.entries[0].position++]){
    const gate=deferred(),f=fixture({detailGate:gate,entry:{last_played_at:1,episode:2,position:10}});
    const pending=f.c.lookupRecommendationPrefetch(f.c.recommendationPrefetchContext(1,3),new AbortController().signal);
    mutate(f);gate.resolve();assert.equal(await pending,null);
  }
});
test('actual pause helper cancels queued episode before recommendation but preserves natural-end ownership',()=>{
  const f=fixture();const calls=[];
  f.c.document={getElementById:()=>f.video};f.c.episodePrefetch={cancelPending:()=>calls.push('episode')};f.c.recommendationPrefetch={cancelPending:()=>calls.push('recommendation')};
  f.c.cancelFullEpisodePrefetchForPlayback(f.c.activePlayback);assert.deepEqual(calls,['episode','recommendation']);
  calls.length=0;f.video.ended=true;f.c.cancelFullEpisodePrefetchForPlayback(f.c.activePlayback);assert.deepEqual(calls,[]);
  f.video.ended=false;f.c.cancelFullEpisodePrefetchForPlayback(null);assert.deepEqual(calls,[],'switch-time pause does not cancel its target');
});

test('a target with pending progress is not speculatively resolved from its older saved history',async()=>{
  const f=fixture();f.c.pendingHistoryOperation=()=>Promise.resolve();
  f.c.maybePrefetchNextEpisode(f.video);await tick();
  assert.equal(f.lookups.some(call=>call.series==='200'),false);
  assert.deepEqual(f.calls.map(call=>new URL(call.url,'http://local').searchParams.get('vid')),['102']);
  const context=f.c.recommendationPrefetchContext(1,3);
  assert.equal(await f.c.lookupRecommendationPrefetch(context,new AbortController().signal),null);
});

test('actual app warms only the ready next recommendation, preserving history start and selected speed',async t=>{
 const f=fixture({prewarm:true,entry:{last_played_at:1,episode:2,position:33,completed:false}});
 t.after(()=>f.c.mpvPrewarm.cancel());f.c.playbackPreferences.speed=1.5;
 f.c.maybePrefetchNextEpisode(f.video);assert.equal(f.nativeCalls.some(c=>c[0]==='prepare'),false);
 await tick();f.c.maybePrefetchNextEpisode(f.video);
 const prepared=f.nativeCalls.filter(c=>c[0]==='prepare');
 assert.equal(prepared.length,1);assert.deepEqual(prepared[0].slice(2),['/media/202',33,1.5]);
 f.c.maybePrefetchNextEpisode({...f.video,currentTime:119});
 assert.equal(f.nativeCalls.filter(c=>c[0]==='prepare').length,1,'near EOF does not steal recommendation priority');
 f.entries[0].position=44;f.entries[0].last_played_at=2;
 f.c.maybePrefetchNextEpisode(f.video);
 assert.equal(f.nativeCalls.filter(c=>c[0]==='prepare').at(-1)[2],'/media/102','stale history cannot retain its warmed recommendation');
});
test('actual app warms next episode on detail page and capability gate keeps old native bridges unchanged',async t=>{
 for(const options of [{prewarm:true,page:'player'},{prewarm:false},{prewarm:true,android:false}]){
  const f=fixture(options);t.after(()=>f.c.mpvPrewarm.cancel());
  f.c.maybePrefetchNextEpisode(f.video);await tick();f.c.maybePrefetchNextEpisode(f.video);
  const prepared=f.nativeCalls.filter(c=>c[0]==='prepare');
  assert.deepEqual(prepared.map(c=>c[2]),options.page==='player'?['/media/102']:[]);
 }
});
test('actual navigation cleanup preserves native candidate while consuming; pause and error cleanup still cancel',async t=>{
 const f=fixture({prewarm:true});t.after(()=>f.c.mpvPrewarm.cancel());
 f.c.maybePrefetchNextEpisode(f.video);await tick();f.c.maybePrefetchNextEpisode(f.video);
 const context=f.c.recommendationPrefetchContext(1,3);
 const target=await f.c.lookupRecommendationPrefetch(context,new AbortController().signal);
 const noop=()=>{};
 Object.assign(f.c,{resetNextSeasonHint:noop,portraitBackdrop:null,clearPrefetchedEpisodeHint:noop,clearRangeTransitionHint:noop,
  clearRangeStallTimer:noop,clearEpisodeCover:noop,playbackInfoRequest:null,playbackPrefetchHandoff:null,interruptPlaybackPresentation:noop});
 vm.runInContext(slice('clearMpvPrewarm','playbackEngineName'),f.c);
 const count=f.nativeCalls.length;
 f.c.cancelPlaybackPreparation(true);
 assert.ok(f.c.recommendationPrefetch.consume(target));
 f.c.cancelPlaybackPreparation(true);
 assert.equal(f.nativeCalls.length,count,'cache consumption and rapid repeated navigation leave adoption to native play');
 f.c.cancelPlaybackPreparation();assert.equal(f.nativeCalls.at(-1)[0],'cancel');
 f.c.document={getElementById:()=>f.video};f.c.cancelFullEpisodePrefetchForPlayback(f.c.activePlayback);
 assert.equal(f.nativeCalls.at(-1)[0],'cancel');
 assert.match(source,/media\.addEventListener\('error', function \(\) \{\s*if \(typeof clearMpvPrewarm/);
 assert.match(source,/prefetchedEpisodeHint\.started_at : switchStartedAt;\s*cancelPlaybackPreparation\(true\)/);
});
