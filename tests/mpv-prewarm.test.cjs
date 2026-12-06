const {test}=require('node:test');
const assert=require('node:assert/strict');
const Warm=require('../core/cmd/hongguotv/ui/mpv-prewarm.js');
const Episode=require('../core/cmd/hongguotv/ui/episode-prefetch.js');
const Recommendation=require('../core/cmd/hongguotv/ui/recommendation-prefetch.js');
const tick=()=>new Promise(resolve=>setImmediate(resolve));
function fixture(){
  let time=1000,allowed=true,ready=true;const calls=[],timers=new Map();let id=0;
  const pool=Warm.create({now:()=>time,canPrepare:()=>allowed,isPrepared:()=>ready,
    prepare:(...args)=>{calls.push(['prepare',...args]);return true;},cancel:ticket=>calls.push(['cancel',ticket]),
    setTimeout:(fn,delay)=>{timers.set(++id,{fn,at:time+delay});return id;},clearTimeout:id=>timers.delete(id)});
  const info={owner:2,generation:3,active:true,started:true,paused:false,ended:false,seeking:false,duration:120,position:2,
    stable_seconds:2,quality:'1080P',mode:'range',prefetch_mode:'full',codec_mode:'auto',speed:1};
  const readyCandidate=(vid='201')=>({info:{...info,history:'old',list_generation:7,channel:'16',index:1},
    target:{...info,series_id:'200',vid,episode:1,position:0,content_type:'1001'},data:{path:'/media/'+vid},expires_at:6000});
  return {pool,info,ready:readyCandidate,calls,timers,setReady:value=>ready=value,disable:()=>allowed=false,advance(ms){time+=ms;for(const [id,t]of [...timers])if(t.at<=time){timers.delete(id);t.fn();}}};
}
test('one decoder prefers recommendation, preempts warmed episode and deduplicates identical ticks',()=>{
 const f=fixture(),episode=f.ready('102'),recommendation=f.ready();
 f.pool.tick(f.info,null,episode);f.pool.tick(f.info,null,episode);
 assert.deepEqual(f.calls.filter(c=>c[0]==='prepare').map(c=>c[2]),['/media/102']);
 f.pool.tick(f.info,recommendation,episode);f.pool.tick({...f.info,position:119},recommendation,episode);
 assert.deepEqual(f.calls.filter(c=>c[0]==='prepare').map(c=>c[2]),['/media/102','/media/201']);
 assert.equal(f.timers.size,1);
});
test('pause, buffering, hidden/background context, source mode, generation and hardware capability invalidate warming',()=>{
 for(const change of [i=>i.paused=true,i=>i.active=false,i=>i.started=false,i=>i.stable_seconds=0,i=>i.seeking=true,
    i=>i.owner++,i=>i.generation++,i=>i.quality='720P',i=>i.codec_mode='software',i=>i.prefetch_mode='range',i=>i.mode='']){
  const f=fixture(),ready=f.ready();f.pool.tick(f.info,ready,null);change(f.info);f.pool.tick(f.info,ready,null);
  assert.equal(f.calls.at(-1)[0],'cancel');assert.equal(f.timers.size,0);
 }
 const f=fixture();f.pool.tick(f.info,f.ready(),null);f.disable();f.pool.tick(f.info,f.ready(),null);assert.equal(f.calls.at(-1)[0],'cancel');
});
test('long episodes retire at 80 seconds and refresh before native readiness expires at 90 seconds',()=>{
 const f=fixture(),ready={...f.ready(),expires_at:1000000};
 f.pool.tick(f.info,ready,null);const first=f.calls.find(c=>c[0]==='prepare')[1];
 f.advance(79999);f.pool.tick({...f.info,position:82},ready,null);
 assert.equal(f.calls.filter(c=>c[0]==='prepare').length,1);
 f.advance(1);assert.equal(f.calls.at(-1)[0],'cancel');assert.equal(f.timers.size,0);
 f.pool.tick({...f.info,duration:600,position:83},ready,null);
 const refreshed=f.calls.filter(c=>c[0]==='prepare');
 assert.equal(refreshed.length,2);assert.notEqual(refreshed[1][1],first);assert.equal(f.timers.size,1);
});
test('terminal timeupdate retains an existing target for ended handoff but cannot start another or cross identity changes',()=>{
 const f=fixture(),ready=f.ready();f.pool.tick(f.info,null,ready);const count=f.calls.length;
 f.pool.tick({...f.info,ended:true,paused:true,stable_seconds:0},null,ready);
 assert.equal(f.calls.length,count,'terminal pause/timeupdate must not cancel the warm successor');
 f.pool.tick({...f.info,ended:true,generation:4},null,ready);assert.equal(f.calls.at(-1)[0],'cancel');
 const empty=fixture();empty.pool.tick({...empty.info,ended:true},empty.ready(),null);
 assert.equal(empty.calls.some(c=>c[0]==='prepare'),false);
});
test('warm decoder expires without another playback tick; handoff protects it through consume and old-source pause',()=>{
 const f=fixture();f.pool.tick(f.info,f.ready(),null);f.advance(5000);assert.equal(f.calls.at(-1)[0],'cancel');
 f.pool.tick(f.info,{...f.ready(),expires_at:12000},null);const before=f.calls.length;
 f.pool.handoff();f.advance(10000);assert.equal(f.calls.length,before,'native play owns exact matching after handoff');
 f.pool.handoff();assert.equal(f.calls.length,before,'fast repeated navigation does not destroy pending adoption');
 f.pool.cancel();assert.equal(f.calls.at(-1)[0],'cancel','explicit exit/error can cancel a handed-off target');
});
test('history, target, list, channel, speed and position changes replace rather than silently reuse a decoder',()=>{
 for(const change of [r=>r.info.history='new',r=>r.info.list_generation++,r=>r.info.channel='17',r=>r.info.index++,
   r=>r.target.position=24,r=>r.target.vid='202',r=>r.target.content_type='1002',r=>r.data.path='/media/refreshed']){
  const f=fixture(),ready=f.ready();f.pool.tick(f.info,ready,null);change(ready);f.pool.tick(f.info,ready,null);
  assert.equal(f.calls.filter(c=>c[0]==='prepare').length,2);
 }
 const f=fixture(),ready=f.ready();f.pool.tick(f.info,ready,null);f.pool.tick({...f.info,speed:1.5},ready,null);
 assert.equal(f.calls.at(-1).at(-1),1.5);
});
test('episode ready data is not exposed before completion, after replacement, consumption, or Range TTL',async()=>{
 let now=1000,resolve;const info={owner:2,generation:3,series_id:'100',vid:'101',episode:1,quality:'1080P',mode:'range',
   prefetch_mode:'range',codec_mode:'auto',content_type:'1001',active:true,started:true,paused:false,ended:false,duration:120,position:2,stable_seconds:20};
 const target={...info,vid:'102',episode:2};
 const slot=Episode.create({now:()=>now,lookup:async()=>target,prepare:()=>new Promise(r=>resolve=r)});
 slot.maybe(info);await tick();assert.equal(slot.ready(info),null);resolve({path:'/media/102'});await tick();
 assert.equal(slot.ready(info).data.path,'/media/102');
 for(const key of ['owner','generation','vid','episode','quality','mode','prefetch_mode','codec_mode','content_type'])
  assert.equal(slot.ready({...info,[key]:key==='prefetch_mode'?'full':'different'}),null,key);
 now+=120000;assert.equal(slot.ready(info),null);
 now-=120000;assert.ok(slot.consume(target));assert.equal(slot.ready(info),null);
 let late;const stale=Episode.create({now:()=>now,lookup:async()=>target,prepare:()=>new Promise(r=>late=r)});
 stale.maybe(info);await tick();stale.cancel();late({path:'/stale'});await tick();assert.equal(stale.ready(info),null);
});
test('recommendation ready accessor enforces history/list/channel/TTL and stops exposing consumed or cancelled media',async()=>{
 let now=1000;const info={owner:2,generation:3,list_generation:7,channel:'16',index:1,series_id:'200',history:'h',quality:'1080P',mode:'range',
 prefetch_mode:'range',codec_mode:'auto',content_type:'1001',active:true,started:true,paused:false,ended:false,duration:120,position:2,stable_seconds:2};
 const target={...info,vid:'201',episode:2,position:25};
 const slot=Recommendation.create({now:()=>now,lookup:async()=>target,prepare:async()=>({path:'/media/201'})});
 slot.maybe(info);assert.equal(slot.ready(info),null);await tick();assert.equal(slot.ready(info).target.position,25);
 for(const key of ['owner','generation','list_generation','channel','index','series_id','history','quality','mode','prefetch_mode','codec_mode','content_type'])
  assert.equal(slot.ready({...info,[key]:key==='prefetch_mode'?'full':'different'}),null,key);
 now+=120000;assert.equal(slot.ready(info),null);now-=120000;assert.ok(slot.consume(target));assert.equal(slot.ready(info),null);
 slot.maybe(info);await tick();slot.cancel();assert.equal(slot.ready(info),null);
});

test('cover-free handoff requires true native readiness and precise current navigation identity',()=>{
 function query(f,r){return {...f.info,series_id:r.target.series_id,content_type:r.target.content_type,
   recommendation:{history:r.info.history,list_generation:r.info.list_generation,channel:r.info.channel,index:r.info.index}};}
 const matched=fixture(),r=matched.ready();matched.pool.tick(matched.info,r,null);
 const hit=matched.pool.handoff(query(matched,r));assert.equal(hit.source,r.data.path);assert.equal(hit.target.vid,'201');
 const pending=fixture(),p=pending.ready();pending.pool.tick(pending.info,p,null);pending.setReady(false);
 assert.equal(pending.pool.handoff(query(pending,p)),null,'requested preparation is not actual readiness');
 for(const change of [q=>q.owner++,q=>q.generation++,q=>q.series_id='another',q=>q.vid='wrong',q=>q.quality='720P',q=>q.speed=1.5,
  q=>q.codec_mode='software',q=>q.content_type='1002',q=>q.prefetch_mode='range',q=>q.mode='',q=>q.recommendation.history='new',
  q=>q.recommendation.list_generation++,q=>q.recommendation.channel='17',q=>q.recommendation.index++]){
  const f=fixture(),r=f.ready();f.pool.tick(f.info,r,null);const nav=query(f,r);change(nav);assert.equal(f.pool.handoff(nav),null);
 }
 const f=fixture(),episode=f.ready('102');episode.target.episode=2;f.pool.tick(f.info,null,episode);
 assert.ok(f.pool.handoff({...f.info,series_id:'200',content_type:'1001',episode:2,position:0}));
 const stale=fixture(),e=stale.ready('102');e.target.episode=2;stale.pool.tick(stale.info,null,e);
 assert.equal(stale.pool.handoff({...stale.info,series_id:'200',content_type:'1001',episode:2,position:5}),null);
});
