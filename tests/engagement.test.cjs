const {test}=require('node:test');
const assert=require('node:assert/strict');
const api=require('../core/cmd/hongguotv/ui/engagement.js');
function fixture(options={}){
 const calls=[],paints=[],timers=new Map();let stamp=100000,timerID=0;
 const state=api.create({canRetry:options.canRetry,now:()=>stamp,setTimeout:(fn,ms)=>{timers.set(++timerID,{fn,ms});return timerID;},clearTimeout:id=>timers.delete(id),render:(target,data)=>paints.push({target,data:data&&{...data}}),request:target=>{
  let resolve,reject;const promise=new Promise((yes,no)=>{resolve=yes;reject=no});
  const call={target,resolve,reject,aborted:false};calls.push(call);return {promise,abort(){call.aborted=true}};
 }});
 return {state,calls,paints,timers,advance(ms){stamp+=ms;},retry(){assert.equal(timers.size,1);const [id,timer]=timers.entries().next().value;timers.delete(id);timer.fn();return timer.ms;}};
}
const a={series_id:'7654321098765432100',vid:'1111111111111111111'};
const b={series_id:a.series_id,vid:'2222222222222222222'};
const settle=()=>new Promise(resolve=>setImmediate(resolve));
test('counts format zero, missing values, Chinese units and integer limits',()=>{
 assert.equal(api.countText(0),'0');assert.equal(api.countText(529),'529');assert.equal(api.countText(13000),'1.3万');assert.equal(api.countText(388000),'38.8万');assert.equal(api.countText(100000000),'1亿');
 for(const value of [null,undefined,-1,NaN,'529',1.3,9007199254740992])assert.equal(api.countText(value),'—');
});
test('a late previous episode cannot overwrite current counts',async()=>{
 const f=fixture();f.state.select(a);f.state.select(b);assert.equal(f.calls[0].aborted,true);
 f.calls[1].resolve({...b,likes:5,comments:0,favorites:10,metadata:{content_type:'1',tags:['悬疑']},rank_badge:'收藏月榜 No.2'});await settle();
 f.calls[0].resolve({...a,likes:13000,comments:529,favorites:388000,metadata:{content_type:'1004',tags:['玄幻']},rank_badge:'男频榜 No.1'});await settle();
 assert.equal(f.paints.at(-1).data.likes,5);assert.equal(f.paints.at(-1).data.comments,0);
 assert.deepEqual(f.paints.at(-1).data.metadata,{content_type:'1',tags:['悬疑']});
 assert.equal(f.paints.at(-1).data.rank_badge,'收藏月榜 No.2');
 f.state.select(b);assert.equal(f.paints.at(-1).data.rank_badge,'收藏月榜 No.2');assert.equal(f.calls.length,2);
});
test('clearing and changing account discard in-flight responses and cached counts',async()=>{
 const f=fixture();f.state.select(a);f.calls[0].resolve({...a,likes:4,comments:0,favorites:10});await settle();
 f.state.select(b);f.state.select(a);assert.equal(f.calls.length,2);
 f.state.resetAccount();f.calls[1].resolve({...b,likes:99,comments:1,favorites:10});await settle();
 assert.equal(f.paints.at(-1).target,null);f.state.select(a);assert.equal(f.calls.length,3);
});
test('failure and mismatched identity do not invent statistics',async()=>{
 const f=fixture();f.state.select(a);f.calls[0].resolve({...b,likes:100,comments:5,favorites:10});await settle();assert.equal(f.paints.at(-1).data,null);
 f.state.select(b);f.calls[1].reject(Error('offline'));await settle();assert.equal(f.paints.at(-1).data,null);
});
test('episode cover travels with exact-VID statistics and repeated selection renders cached cover',async()=>{
 const f=fixture();f.state.select(a);f.calls[0].resolve({...a,likes:1,favorites:2,comments:3,episode_cover:'https://img.example/episode-1.jpg'});await settle();
 assert.equal(f.paints.at(-1).data.episode_cover,'https://img.example/episode-1.jpg');
 f.state.select(a);assert.equal(f.paints.at(-1).data.episode_cover,'https://img.example/episode-1.jpg');assert.equal(f.calls.length,1);
 f.state.select(b);assert.equal(f.paints.at(-1).data,null);
});
test('confirmed changes adjust the exact episode once and preserve series favorite totals',async()=>{
 const f=fixture();f.state.select(a);f.calls[0].resolve({...a,likes:4,comments:0,favorites:10});await settle();
 f.state.adjust('like',1,b);assert.equal(f.paints.at(-1).data.likes,4);
 f.state.adjust('like',1,a);assert.equal(f.paints.at(-1).data.likes,5);
 f.state.adjust('favorite',1,a);assert.equal(f.paints.at(-1).data.favorites,11);
 f.state.commentTotal(a,529);assert.equal(f.paints.at(-1).data.comments,529);
 f.state.select(b);f.calls[1].resolve({...b,likes:1,comments:0,favorites:11});await settle();
 f.state.adjust('favorite',-1,b);f.state.select(a);assert.equal(f.paints.at(-1).data.favorites,10);assert.equal(f.paints.at(-1).data.likes,5);
});

test('a transient failure retries without changing episode and stops after two retries',async()=>{
 const f=fixture();f.state.select(a);f.calls[0].reject(Error('offline'));await settle();
 assert.equal(f.retry(),1000);assert.equal(f.calls.length,2);
 f.calls[1].reject(Object.assign(Error('upstream'),{status:502}));await settle();
 assert.equal(f.retry(),3000);assert.equal(f.calls.length,3);
 f.calls[2].reject(Error('offline'));await settle();assert.equal(f.timers.size,0);
 f.state.select(a);assert.equal(f.calls.length,4);
 f.calls[3].resolve({...a,likes:0,favorites:2,comments:3});await settle();
 assert.equal(f.paints.at(-1).data.likes,0);assert.equal(f.timers.size,0);
});
test('same-episode selection coalesces pending reads but refreshes expired counts',async()=>{
 const f=fixture();f.state.select(a);f.state.select(a);assert.equal(f.calls.length,1);
 f.calls[0].resolve({...a,likes:4,favorites:2,comments:3});await settle();
 f.state.select(a);assert.equal(f.calls.length,1);
 f.advance(45001);f.state.select(a);assert.equal(f.calls.length,2);
 assert.equal(f.paints.at(-1).data.likes,4);
 f.calls[1].resolve({...a,likes:5,favorites:2,comments:3});await settle();
 assert.equal(f.paints.at(-1).data.likes,5);
});
test('partial counts retry, preserve real zeros, and reject invalid comment totals',async()=>{
 const f=fixture();f.state.select(a);
 f.calls[0].resolve({...a,likes:0,favorites:2,comments:null});await settle();f.retry();
 f.calls[1].resolve({...a,likes:null,favorites:2,comments:3});await settle();
 assert.deepEqual([f.paints.at(-1).data.likes,f.paints.at(-1).data.comments],[0,3]);
 assert.equal(f.timers.size,0);
 for(const total of [null,-1,NaN,1.5,9007199254740992])f.state.commentTotal(a,total);
 assert.equal(f.paints.at(-1).data.comments,3);
});
test('navigation and account changes cancel delayed retries; permanent errors are not retried',async()=>{
 const f=fixture();f.state.select(a);f.calls[0].reject(Error('offline'));await settle();
 f.state.select(b);assert.equal(f.timers.size,0);
 f.calls[1].reject(Error('offline'));await settle();f.state.resetAccount();assert.equal(f.timers.size,0);
 f.state.select(a);f.calls[2].reject(Object.assign(Error('login'),{status:401}));await settle();
 assert.equal(f.timers.size,0);
});
test('background prevents a delayed retry and foreground selection can recover',async()=>{
 let visible=false;const f=fixture({canRetry:()=>visible});f.state.select(a);
 f.calls[0].reject(Error('offline'));await settle();f.retry();assert.equal(f.calls.length,1);
 visible=true;f.state.select(a);assert.equal(f.calls.length,2);
 f.calls[1].resolve({...a,likes:1,favorites:2,comments:3});await settle();assert.equal(f.timers.size,0);
});
test('a successful comment read can supply a count while statistics are unavailable',async()=>{
 const f=fixture();f.state.select(a);f.state.commentTotal(b,99);assert.equal(f.paints.at(-1).data,null);
 f.state.commentTotal(a,0);assert.equal(f.paints.at(-1).data.comments,0);
 f.calls[0].resolve({...a,likes:1,favorites:2,comments:null});await settle();
 assert.equal(f.paints.at(-1).data.comments,0);assert.equal(f.timers.size,0);
});
