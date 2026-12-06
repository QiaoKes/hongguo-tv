const {test} = require('node:test');
const assert = require('node:assert/strict');
const {create} = require('../core/cmd/hongguotv/ui/recommendation-prefetch.js');
const tick = () => new Promise(resolve => setImmediate(resolve));
function deferred() { let resolve; const promise=new Promise(r=>resolve=r); return {promise,resolve}; }
const info = (extra={}) => ({owner:2,generation:3,list_generation:4,channel:'16',index:1,series_id:'100',
  history:'saved-progress',quality:'1080P',mode:'range',prefetch_mode:'full',codec_mode:'auto',content_type:'',
  active:true,started:true,paused:false,ended:false,duration:120,position:10,stable_seconds:1,...extra});
const target = (extra={}) => ({...info(),vid:'123',episode:3,position:7,...extra});
function fixture(options={}) {
  let at=1000, timerID=0; const timers=new Map(), calls=[], signals=[];
  const p=create({now:()=>at,setTimeout(fn,ms){timers.set(++timerID,{fn,at:at+ms});return timerID;},clearTimeout(id){timers.delete(id)},
    lookup:async()=>target(),prepare:async(t,s)=>{calls.push(t.vid);signals.push(s);return {path:'/media/'+t.vid};},...options});
  return {p,calls,signals,timers,advance(ms){at+=ms;for(const [id,timer] of [...timers])if(timer.at<=at){timers.delete(id);timer.fn();}}};
}
test('recommendation owns the lane before the next episode and both really prepare media',async()=>{
  const gate=deferred(),calls=[];
  const f=fixture({lookup:async()=>{calls.push('detail');await gate.promise;return target();},prepare:async()=>{calls.push('recommendation');return {path:'/recommendation'};}});
  f.p.maybe(info());const low=f.p.prepareEpisode(target({series_id:'200',vid:'456'}),null,async()=>{calls.push('episode');return {path:'/episode'};});
  await tick();assert.deepEqual(calls,['detail']);
  gate.resolve();await tick();assert.deepEqual(calls,['detail','recommendation','episode']);
  assert.equal((await low).path,'/episode');assert.ok(f.p.readyForNavigation(info()));
  assert.equal((await f.p.consume(target()).promise).path,'/recommendation');
});
test('ineligible playback never starts a speculative task',async()=>{
  let lookups=0;const f=fixture({lookup:async()=>{lookups++;return target();}});
  for(const patch of [{active:false},{started:false},{paused:true},{ended:true},{stable_seconds:.99},{stable_seconds:NaN},{duration:Infinity},{position:NaN}])f.p.maybe(info(patch));
  await tick();assert.equal(lookups,0);f.p.maybe(info());f.p.maybe(info({position:12}));await tick();assert.equal(lookups,1);
});
test('unavailable details and failed media release the episode queue',async()=>{
  for(const stage of ['missing','lookup','prepare']){
    const calls=[],f=fixture({lookup:async()=>{if(stage==='lookup')throw Error('lookup');return stage==='missing'?null:target();},
      prepare:async()=>{throw Error('prepare');}});
    f.p.maybe(info());const low=f.p.prepareEpisode(target(),null,async()=>{calls.push('episode');return {path:'/episode'};});
    assert.equal((await low).path,'/episode');await tick();assert.deepEqual(calls,['episode']);assert.equal(f.p.readyForNavigation(info()),false);
  }
});
test('eight-second total budget includes detail lookup and waits for the actual aborted request to settle',async()=>{
  const gate=deferred(),calls=[];let lookupSignal;
  const f=fixture({lookup:async(_,s)=>{lookupSignal=s;await gate.promise;return target();}});
  f.p.maybe(info());const low=f.p.prepareEpisode(target(),null,async()=>{calls.push('episode');return {path:'/episode'};});
  await tick();f.advance(8000);await tick();assert.equal(lookupSignal.aborted,true);assert.deepEqual(calls,[]);
  gate.resolve();assert.equal((await low).path,'/episode');assert.deepEqual(f.calls,[],'an ignored abort cannot later prepare recommendation media');
  assert.equal(f.p.readyForNavigation(info()),false);
});
test('ready recommendation is never invalidated by its former budget timer',async()=>{
  const f=fixture();f.p.maybe(info());await tick();assert.equal(f.timers.size,0);f.advance(8001);
  assert.equal(f.p.readyForNavigation(info()),true);assert.equal((await f.p.consume(target()).promise).path,'/media/123');
});
test('pause aborts pending recommendation without accidentally starting its queued episode',async()=>{
  const gate=deferred(),calls=[],outer=new AbortController();let signal;
  const f=fixture({prepare:async(_,s)=>{signal=s;await gate.promise;return {path:'/ignored'};}});
  f.p.maybe(info());const low=f.p.prepareEpisode(target(),outer.signal,async()=>{calls.push('episode');return {path:'/episode'};});
  await tick();outer.abort();f.p.cancelPending();assert.equal(signal.aborted,true);
  gate.resolve();await low;await tick();assert.deepEqual(calls,[]);assert.equal(f.p.readyForNavigation(info()),false);
});
test('pause retains a completed recommendation',async()=>{
  const f=fixture();f.p.maybe(info());await tick();f.p.cancelPending();assert.equal(f.p.readyForNavigation(info()),true);
});
test('a newly discovered recommendation preempts low priority only after the old request settles',async()=>{
  const gate=deferred(),calls=[];let firstSignal;
  const f=fixture({prepare:async()=>{calls.push('recommendation');return {path:'/recommendation'};}});
  let attempts=0;
  const low=f.p.prepareEpisode(target({vid:'456'}),null,async(_,s)=>{calls.push('episode');if(++attempts===1){firstSignal=s;await gate.promise;}return {path:'/episode'};});
  await tick();f.p.maybe(info());await tick();assert.equal(firstSignal.aborted,true);assert.deepEqual(calls,['episode']);
  gate.resolve();await low;await tick();assert.deepEqual(calls,['episode','recommendation','episode']);
});
test('same media in both slots downloads once and cancellation of the other slot cannot abort a consumed result',async()=>{
  const f=fixture();f.p.maybe(info());await tick();const handoff=f.p.consume(target());
  let episodeDownloads=0;const outer=new AbortController();
  const low=f.p.prepareEpisode(target(),outer.signal,async()=>{episodeDownloads++;return {path:'/duplicate'};});
  assert.equal((await low).path,'/media/123');outer.abort();f.p.cancel();
  assert.equal((await handoff.promise).path,'/media/123');assert.equal(f.signals[0].aborted,false);assert.equal(episodeDownloads,0);
});
test('two slots do not share media across owner, quality, codec, type or strategy',async()=>{
  for(const patch of [{owner:7},{quality:'720P'},{codec_mode:'h264'},{content_type:'1001'},{prefetch_mode:'range'},{series_id:'200'},{vid:'456'}]){
    const f=fixture();f.p.maybe(info());await tick();let downloads=0;
    await f.p.prepareEpisode(target(patch),null,async()=>{downloads++;return {path:'/different'};});
    assert.equal(downloads,1,JSON.stringify(patch));
  }
});
test('history, playback/list generations, channel, index, owner and source parameters isolate consumption',async()=>{
  for(const patch of [{history:'changed'},{generation:5},{list_generation:5},{channel:'45'},{index:2},{owner:3},{series_id:'999'},
    {quality:'720P'},{mode:''},{prefetch_mode:'range'},{codec_mode:'h264'},{content_type:'1001'},{episode:4},{position:8},{vid:'456'}]){
    const f=fixture();f.p.maybe(info());await tick();assert.equal(f.p.consume(target(patch)),null,JSON.stringify(patch));
  }
});
test('replaced context rejects a late result and only the new recommendation is consumable',async()=>{
  const gate=deferred();let count=0;
  const f=fixture({lookup:async i=>{if(++count===1)await gate.promise;return target(i);}});
  f.p.maybe(info());await tick();f.p.maybe(info({generation:4,series_id:'200'}));gate.resolve();await tick();
  assert.equal(f.p.readyForNavigation(info()),false);assert.equal(f.p.readyForNavigation(info({generation:4,series_id:'200'})),true);
  assert.equal(f.calls.length,1);
});
test('recommendation cache has bounded full and Range TTL and never expands to an entire list',async()=>{
  for(const [mode,ttl] of [['full',110*60*1000],['range',120000]]){
    let lookups=0;const f=fixture({lookup:async i=>{lookups++;return target(i);}});
    f.p.maybe(info({prefetch_mode:mode}));await tick();f.advance(ttl-1);assert.equal(f.p.readyForNavigation(info({prefetch_mode:mode})),true);
    f.advance(1);assert.equal(f.p.readyForNavigation(info({prefetch_mode:mode})),false);
    f.p.maybe(info({prefetch_mode:mode}));await tick();assert.equal(lookups,2);
  }
});
