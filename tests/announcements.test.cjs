const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { normalize, normalizeItem } = require('../core/cmd/hongguotv/ui/announcements.js');
const { create } = require('../core/cmd/hongguotv/ui/announcements.js');

function readStorage(initial = {}) {
  const values = new Map(Object.entries(initial));
  return { getItem: key => values.get(key) || null, setItem: (key, value) => values.set(key, value) };
}
const noticePayload = { data: { items: [{ id: 'notice-a', title: 'Notice', enabled: true }] } };

test('Android acknowledgement survives restart at a different WebView origin and new notices remain unread', async () => {
  const saved = new Set();
  const bridge = { isAnnouncementRead: id => saved.has(id), acknowledgeAnnouncement: id => saved.add(id) };
  const first = create({ window: { HongguoTVPreferences: bridge, localStorage: readStorage() }, request: async () => noticePayload });
  await first.refresh();
  assert.equal(first.unread(), true);
  first.handle('acknowledge', 'notice-a');
  assert.equal(first.unread(), false);
  let payload = noticePayload;
  const restarted = create({ window: { HongguoTVPreferences: bridge, localStorage: readStorage() }, request: async () => payload });
  await restarted.refresh();
  assert.equal(restarted.unread(), false);
  payload = { data: { items: [...noticePayload.data.items, { id: 'notice-b', title: 'New notice', enabled: true }] } };
  await restarted.refresh();
  assert.equal(restarted.unread(), true);
});

test('existing origin acknowledgement migrates to native preferences', async () => {
  const saved = new Set();
  const controller = create({ storage: readStorage({ 'hongguo-tv-announcement-read:notice-a': '1' }),
    bridge: { isAnnouncementRead: id => saved.has(id), acknowledgeAnnouncement: id => saved.add(id) }, request: async () => noticePayload });
  await controller.refresh();
  assert.equal(controller.unread(), false);
  assert.equal(saved.has('notice-a'), true);
});

test('browser acknowledgement persists without native bridge', async () => {
  const storage = readStorage();
  const first = create({ storage, request: async () => noticePayload });
  await first.refresh(); first.acknowledge('notice-a');
  const restarted = create({ storage, request: async () => noticePayload });
  await restarted.refresh(); assert.equal(restarted.unread(), false);
});

test('failed native acknowledgement is not falsely marked read in the current origin', async () => {
  const storage = readStorage();
  const controller = create({ storage, bridge: { isAnnouncementRead: () => false,
    acknowledgeAnnouncement() { throw new Error('disk full'); } }, request: async () => noticePayload });
  await controller.refresh(); controller.acknowledge('notice-a');
  assert.equal(controller.unread(), true);
  assert.equal(storage.getItem('hongguo-tv-announcement-read:notice-a'), null);
});

test('remote announcements require enabled=true and ignore expired entries', () => {
  const now = Date.parse('2026-11-24T12:00:00Z');
  const payload = { data: { items: [
    { id: 'missing', title: 'missing' },
    { id: 'disabled', enabled: false, title: 'disabled' },
    { id: 'expired', enabled: true, title: 'expired', expires_at: '2026-11-24T11:00:00Z' },
    { id: 'live', enabled: true, title: 'live', summary: 'summary', action: { type: 'unknown' } }
  ] } };
  const items = normalize(payload, now);
  assert.deepEqual(items.map(item => item.id), ['live']);
  assert.equal(items[0].action, null);
  assert.equal(items[0].dismissible, true);
});

test('announcement action and body are reduced to safe UI fields', () => {
  const item = normalizeItem({
    id: 'playback', enabled: true, title: '  播放服务  ', body: '  稍后重试  ',
    action: { type: 'check_update', label: '  更新  ' }, dismissible: false
  }, Date.now());
  assert.deepEqual(item, {
    id: 'playback', kind: '', level: '', status: '', title: '播放服务', summary: '', body: '稍后重试',
    dismissible: false, action: { type: 'check_update', label: '更新' }
  });
});

test('settings places announcements before the first settings choice', () => {
  const html = fs.readFileSync(path.join(__dirname, '..', 'core/cmd/hongguotv/ui/index.html'), 'utf8');
  assert.ok(html.indexOf('id="system-announcements-card"') < html.indexOf('id="sidebar-display-settings"'));
});

test('playback repair action retains only its safe target revision',()=>{
 const item=normalizeItem({id:'repair',enabled:true,title:'repair',action:{type:'repair_playback',min_revision:7,url:'https://evil.example',enable:true}},Date.now());
 assert.deepEqual(item.action,{type:'repair_playback',label:'',min_revision:7});
 assert.equal(normalizeItem({id:'bad',enabled:true,title:'repair',action:{type:'repair_playback',min_revision:Infinity}},Date.now()).action.min_revision,undefined);
});
test('playback repair card is directly after announcements and before ordinary settings',()=>{
 const html=fs.readFileSync(path.join(__dirname,'..','core/cmd/hongguotv/ui/index.html'),'utf8');
 assert.ok(html.indexOf('id="system-announcements-card"')<html.indexOf('id="playback-repair-settings"'));
 assert.ok(html.indexOf('id="playback-repair-settings"')<html.indexOf('id="sidebar-display-settings"'));
});

test('announcement readiness uses the actual active rule and never infers repair from a notice',()=>{
 const {repairState}=require('../core/cmd/hongguotv/ui/announcements.js');
 const action={type:'repair_playback',min_revision:7},state={supported:true,enabled:true,source:'repair',revision:6};
 assert.equal(repairState(action,state),'announcementPending');
 assert.equal(repairState(action,{...state,revision:7}),'announcementReady');
 assert.equal(repairState(action,{...state,enabled:false}),'announcementOff');
 assert.equal(repairState(action,{...state,checking:true}),'checking');
 assert.equal(repairState(action,{...state,source:'native',revision:9}),'announcementPending');
 assert.equal(repairState({type:'repair_playback'},{...state,revision:9}),'announcementPending');
});
