const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const {uiText, apiError, localizedError} = require('./helpers/app-text.cjs');
const source = fs.readFileSync(require.resolve('../core/cmd/hongguotv/ui/app.js'), 'utf8');
const fn = name => source.match(new RegExp('  function ' + name + '\\([^]*?\\n  \\}'))[0];

function fixture(owner = '') {
  const requests = [], notices = [];
  const video = {currentTime: 12.5, duration: 180.25};
  const c = {Promise, uiText, apiError, localizedError, accountEpoch: 1,
    libraryReady: Promise.resolve(), libraryQueue: Promise.resolve(), libraryData: {owner_id: owner, entries: []},
    detailModalOpen: false, activePlayback: null, document: {getElementById: () => video},
    updateSavedButtons() {}, updateDetailProgress() {}, isLibraryPage: () => false,
    showNotice: text => notices.push(text),
    fetch: async (url, options) => {
      const request = JSON.parse(options.body);
      requests.push({url, body: options.body, request});
      return {ok: true, status: 200, json: async () => ({ok: true, data: {owner_id: owner, entries: []}})};
    }};
  vm.createContext(c);
  vm.runInContext(fn('basicDrama') + '\n' + fn('changeLibrary') + '\n' + fn('pendingHistoryOperation') + '\n' + fn('saveProgress') + '\n' + fn('restoreWatchingReturn'), c);
  return {c, requests, notices};
}

test('single-drama progress fits the real HTTP limit before server-side summary trimming', async () => {
  for (const owner of ['', '1234567890123456789']) {
    const {c, requests, notices} = fixture(owner);
    const drama = {series_id: '7690163276214176792', title: '详情播放', cover: 'https://cover.example/1.jpg',
      intro: '剧情🎬'.repeat(12000), tags: Array.from({length: 60}, (_, i) => '标签' + i),
      episode_count: 144, vid_list: Array(144).fill('7654933376318589977'),
      episodes: Array.from({length: 144}, (_, i) => ({index: i + 1, video_id: '7654933376318589977'}))};
    const before = JSON.stringify(drama);
    const uncapped = {action: 'progress', drama: {series_id: drama.series_id, title: drama.title, intro: drama.intro}};
    assert.ok(Buffer.byteLength(JSON.stringify(uncapped)) > 32768, 'fixture must reproduce the old rejected body size');
    c.activePlayback = {item: drama, started: true, lastWrite: 0, episode: 3, vid: '7654933376318589977'};
    assert.equal(await c.saveProgress(true, false), true);
    const {body, request} = requests[0];
    assert.ok(Buffer.byteLength(body) < 32768);
    assert.equal(request.owner_id, owner);
    assert.equal(request.drama.series_id, drama.series_id);
    assert.equal(request.video_id, '7654933376318589977');
    assert.equal(request.episode, 3);
    assert.equal(request.position, 12.5);
    assert.equal(request.duration, 180.25);
    assert.equal(Array.from(request.drama.intro).length, 1000);
    assert.equal(request.drama.intro, Array.from(drama.intro).slice(0, 1000).join(''));
    assert.equal(request.drama.tags.length, 8);
    assert.equal(request.drama.vid_list, undefined);
    assert.equal(request.drama.episodes, undefined);
    assert.equal(JSON.stringify(drama), before, 'do not change player details or episode selection');
    assert.equal(notices.length, 0);
  }
});

test('normal record metadata and schema types remain unchanged', () => {
  const {c} = fixture();
  const drama = {series_id: '7690163276214176792', title: '正常记录', cover: '', cover_fallback: '', intro: '简介🎬', score: '9.5',
    episode_count: 144, tags: ['剧情'], season_index: 2, is_multi_season: true, content_type: 'video',
    video_category_type: '1', following_update: true, followed: true, follow_count: 12345,
    show_update_frequency: '每日', latest_watched_episode: 3, has_watched_latest_episode: false, series_status: '0'};
  const result = c.basicDrama(drama);
  assert.deepEqual(JSON.parse(JSON.stringify(result)), drama);
  assert.notEqual(result.tags, drama.tags, 'record snapshot must not alias the detail tag array');
});

test('radar numeric scores survive detail merging and save as string ratings for every record action', async () => {
  for (const owner of ['', '1234567890123456789']) {
    const {c, requests, notices} = fixture(owner);
    vm.runInContext(fn('radarOfficialModel'), c);
    const growth = {id: '7690163276214176792', title: '真人剧集', type: 'real', score: 9.5};
    const detail = {series_id: growth.id, title: growth.title, episode_count: 13}; // score is omitted by Go when empty
    const official = c.radarOfficialModel({id: growth.id, title: growth.title}, 0, 'real', {[growth.id]: growth});
    const sources = [official, {...growth, series_id: growth.id}]; // official and growth radar launch paths
    for (const source of sources) {
      const playing = {...source, ...detail};
      const before = JSON.stringify(playing);
      c.activePlayback = {item: playing, started: true, lastWrite: 0, episode: 3, vid: '7654933376318589977'};
      assert.equal(await c.saveProgress(true, false), true);
      for (const action of ['favorite', 'like']) {
        assert.equal(await c.changeLibrary({action, drama: c.basicDrama(playing), value: true, episode: 3, video_id: c.activePlayback.vid}), true);
      }
      assert.equal(JSON.stringify(playing), before, 'record conversion must not mutate player or radar data');
    }
    assert.equal(requests.length, 6);
    for (const {request} of requests) {
      assert.equal(request.drama.score, '9.5');
      assert.equal(request.owner_id, owner);
      assert.equal(request.episode, 3);
      assert.equal(request.video_id, '7654933376318589977');
    }
    assert.equal(notices.length, 0);
    assert.equal(c.basicDrama({...official, score: '9.8'}).score, '9.8', 'detail string rating still wins');
  }
});

test('missing or malformed optional ratings cannot invalidate a progress record', async () => {
  for (const score of [undefined, null, true, false, {}, {value: 9.5}, [], ['9.5'], NaN, Infinity, -Infinity, 0]) {
    const {c, requests} = fixture();
    const item = {series_id: '7690163276214176792', title: '记录测试', score};
    c.activePlayback = {item, started: true, lastWrite: 0, episode: 1, vid: '7654933376318589977'};
    assert.equal(await c.saveProgress(true, false), true);
    assert.equal(requests[0].request.drama.score, score === 0 ? '0' : undefined);
    assert.equal(item.score, score, 'leave source metadata untouched');
  }
});

test('server validation failures stay visible and later progress writes can recover', async () => {
  const {c, notices} = fixture();
  c.activePlayback = {item: {series_id: '123', title: 'fixture'}, started: true, lastWrite: 0, episode: 1, vid: '456'};
  let calls = 0;
  c.fetch = async () => {
    const failed = ++calls === 1;
    return {ok: !failed, status: failed ? 400 : 200, json: async () => failed ?
      {ok: false, error: '记录字段格式无效：drama.tags', code: 'LIBRARY_FIELD_TYPE', field: 'drama.tags'} :
      {ok: true, data: {owner_id: '', entries: []}}};
  };
  assert.equal(await c.saveProgress(true, false), false);
  assert.match(notices[0], /本机记录未保存.*drama.tags/);
  assert.equal(await c.saveProgress(true, false), true);
  assert.equal(calls, 2, 'one failed write must not poison the record queue');
});

const deferredProgress = () => {let resolve;const promise=new Promise(r=>resolve=r);return {promise,resolve};};
const progressTick=()=>new Promise(r=>setImmediate(r));
test('pending progress tracks each target latest operation without waiting for later unrelated writes',async()=>{
  const {c}=fixture('owner'),first=deferredProgress(),last=deferredProgress(),other=deferredProgress();let n=0;
  c.fetch=async()=>{await [first,last,other][n++].promise;return {ok:true,json:async()=>({ok:true,data:{owner_id:'owner',entries:[]}})};};
  const a=c.changeLibrary({action:'progress',drama:{series_id:'A'}});
  const a2=c.changeLibrary({action:'progress',drama:{series_id:'A'}}),target=c.pendingHistoryOperation('A');
  const b=c.changeLibrary({action:'progress',drama:{series_id:'B'}});
  assert.equal(target===c.pendingHistoryOperation('A'),true);assert.notEqual(target,c.libraryQueue);
  assert.equal(c.pendingHistoryOperation('C'),null);first.resolve();await a;assert.equal(c.pendingHistoryOperation('A'),target);
  last.resolve();await a2;assert.equal(c.pendingHistoryOperation('A'),null);assert.ok(c.pendingHistoryOperation('B'));
  other.resolve();await b;assert.equal(c.pendingHistoryOperation('B'),null);
});
test('old account completion cannot release a new account pending progress record',async()=>{
  const {c}=fixture('old'),old=deferredProgress(),fresh=deferredProgress();
  c.fetch=async(_,options)=>{const owner=JSON.parse(options.body).owner_id;await (owner==='old'?old:fresh).promise;
    return {ok:true,json:async()=>({ok:true,data:{owner_id:owner,entries:[]}})};};
  const a=c.changeLibrary({action:'progress',drama:{series_id:'A'}});await progressTick();
  c.accountEpoch=2;c.libraryData={owner_id:'new',entries:[]};assert.equal(c.pendingHistoryOperation('A'),null);
  const b=c.changeLibrary({action:'progress',drama:{series_id:'A'}}),pending=c.pendingHistoryOperation('A');
  old.resolve();await a;assert.equal(c.libraryData.owner_id,'new');assert.equal(c.pendingHistoryOperation('A'),pending);
  fresh.resolve();await b;assert.equal(c.pendingHistoryOperation('A'),null);assert.equal(Object.keys(c.changeLibrary.pendingProgress).length,0);
});
test('history removal and clear retain conservative target waits, and failure releases the record',async()=>{
  for(const change of [{action:'remove',kind:'history',series_id:'A'},{action:'clear',kind:'history'},{action:'progress',drama:{series_id:'A'}}]){
    const {c}=fixture(),gate=deferredProgress();c.fetch=async()=>{await gate.promise;throw Error('disk failed');};
    const operation=c.changeLibrary(change);assert.ok(c.pendingHistoryOperation('A'));
    assert.equal(!!c.pendingHistoryOperation('B'),change.action==='clear');
    gate.resolve();assert.equal(await operation,false);assert.equal(c.pendingHistoryOperation('A'),null);
  }
});
