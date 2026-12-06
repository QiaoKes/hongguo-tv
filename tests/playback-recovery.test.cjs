const {test} = require('node:test');
const assert = require('node:assert/strict');
const {create} = require('../core/cmd/hongguotv/ui/playback-recovery.js');
const {preparationFailure} = require('../core/cmd/hongguotv/ui/playback-recovery.js');

test('refreshes a failed non-MPV source once and then stops', () => {
  const recovery = create({maxAttempts: 1});
  assert.equal(recovery.next({native: ''}), 'refresh');
  assert.equal(recovery.attempts(), 1);
  assert.equal(recovery.next({native: ''}), 'stop');
});

test('never automatically rebuilds an MPV session', () => {
  const recovery = create({maxAttempts: 1});
  assert.equal(recovery.next({native: 'mpv'}), 'stop');
  assert.equal(recovery.attempts(), 0);
});

test('allows one explicit MPV refresh after a long paused resume', () => {
  const recovery = create({maxAttempts: 1});
  assert.equal(recovery.next({native: 'mpv', resumeAfterLongPause: true}), 'refresh');
  assert.equal(recovery.attempts(), 1);
  assert.equal(recovery.next({native: 'mpv', resumeAfterLongPause: true}), 'stop');
});

test('reset starts a new bounded recovery window', () => {
  const recovery = create({maxAttempts: 1});
  assert.equal(recovery.next({}), 'refresh');
  recovery.reset();
  assert.equal(recovery.next({}), 'refresh');
});

test('preparation failures retain only safe current-request fields including a zero-byte HTTP 200', () => {
  const error={code:'VIDEO_MODEL_EMPTY',stage:'multi_video_model',message:'https://private.test?token=secret',videoModel:{
    code:'VIDEO_MODEL_OK',http_status:200,response_bytes:0,attempt:3,elapsed_ms:1280,
    video_id:'private-id',cookie:'private-cookie',url:'https://private.test?token=secret'
  }};
  assert.deepEqual(preparationFailure(error),{code:'VIDEO_MODEL_EMPTY',stage:'multi_video_model',http_status:200,response_bytes:0,attempt:3,elapsed_ms:1280});
  assert.equal(preparationFailure({...error,name:'AbortError'}),null);
  assert.equal(preparationFailure({...error,stage:'untrusted-stage'}),null);
  assert.equal(preparationFailure({...error,code:'https://private.test'}),null);
  assert.equal(preparationFailure({...error,code:{toString:()=> 'VIDEO_MODEL_EMPTY'}}),null);
  assert.deepEqual(preparationFailure({...error,videoModel:{http_status:NaN,response_bytes:-1,attempt:'3',elapsed_ms:Infinity}}),{code:'VIDEO_MODEL_EMPTY',stage:'multi_video_model'});
});

test('Go preparation metadata is whitelisted with one preceding Range failure and no invented HTTP', () => {
  const error={code:'MEDIA_DOWNLOAD_TRANSPORT_TIMEOUT',stage:'media_download',status:502,upstreamStatus:0,
    preparation:{http_status:NaN,elapsed_ms:3000,business_code:'101000',cookie:'secret',
      range_failure:{code:'RANGE_INIT_HTTP',stage:'range_init',http_status:403,elapsed_ms:150,
        url:'https://private',range_failure:{code:'PRIVATE',stage:'range_init'}}}};
  assert.deepEqual(preparationFailure(error),{code:error.code,stage:error.stage,elapsed_ms:3000,business_code:'101000',
    range_failure:{code:'RANGE_INIT_HTTP',stage:'range_init',http_status:403,elapsed_ms:150}});
  assert.deepEqual(preparationFailure({...error,preparation:{business_code:'secret',http_status:0,range_failure:{code:'SECRET',stage:'untrusted'}}}),{code:error.code,stage:error.stage});
  for(const stage of ['device_register','multi_video_model','fallback_api','source_select','range_init','media_download','media_decrypt','cache_write','playback_prepare'])
    assert.equal(preparationFailure({code:'PREPARE_FAILED',stage}).stage,stage);
});

const {retryablePreparation}=require('../core/cmd/hongguotv/ui/playback-recovery.js');
const transientPreparation=(extra={})=>({code:'VIDEO_SOURCE_TIMEOUT',stage:'source_select',status:502,
  preparation:{network_reason:'timeout'},...extra});
test('MPV preparation has one shared refresh budget without enabling ordinary playback restart',()=>{
  const recovery=create({maxAttempts:1});
  assert.equal(recovery.next({native:'mpv'}),'stop');
  assert.equal(recovery.nextPreparation(transientPreparation()),'refresh');
  assert.equal(recovery.nextPreparation(transientPreparation()),'stop');
  assert.equal(recovery.next({native:'mpv',resumeAfterLongPause:true}),'stop');
  assert.equal(recovery.attempts(),1);
  recovery.reset();assert.equal(recovery.next({native:'mpv',resumeAfterLongPause:true}),'refresh');
  assert.equal(recovery.nextPreparation(transientPreparation()),'stop');
});
test('preparation retry uses structured source timeout, transport, empty-body and transient HTTP evidence',()=>{
  for(const [code,stage,details] of [
    ['VIDEO_SOURCE_TIMEOUT','source_select',{network_reason:'timeout'}],
    ['VIDEO_MODEL_TRANSPORT_TIMEOUT','multi_video_model',{network_reason:'timeout'}],
    ['VIDEO_TAB_TRANSPORT','video_tab',{network_reason:'dns'}],
    ['VIDEO_MODEL_READ','multi_video_model',{network_reason:'reset',http_status:200}],
    ['DEVICE_REGISTER_FAILED','device_register',{network_reason:'refused'}],
    ['FALLBACK_API_FAILED_TIMEOUT','fallback_api',{network_reason:'timeout'}],
    ['MEDIA_DOWNLOAD_FAILED','media_download',{network_reason:'unreachable'}],
    ['RANGE_INIT_TRANSPORT_TIMEOUT','range_init',{network_reason:'timeout'}],
    ['VIDEO_MODEL_EMPTY','multi_video_model',{http_status:200,response_bytes:0}],
    ['VIDEO_TAB_EMPTY','video_tab',{http_status:204,response_bytes:0}],
    ...[408,425,500,502,503,504].map(http_status=>['VIDEO_MODEL_HTTP','multi_video_model',{http_status}])
  ]) assert.equal(retryablePreparation({code,stage,status:502,preparation:details}),true,code+JSON.stringify(details));
});
test('structured permanent, unknown, cancelled and exhausted failures do not spend a preparation retry',()=>{
  const errors=[
    {name:'AbortError'}, {recoveryComplete:true}, {stage:'playback_prepare'},
    {code:'VIDEO_SOURCE_TIMEOUT',preparation:{}},
    ...['VIDEO_MODEL_NO_QUALITY','VIDEO_MODEL_BUSINESS','VIDEO_MODEL_JSON','VIDEO_MODEL_MISSING','VIDEO_MODEL_LIST_EMPTY','PLAYBACK_PREPARE_FAILED','INVALID_INPUT'].map(code=>({code})),
    ...[400,401,403,404,429].map(http_status=>({code:'VIDEO_MODEL_HTTP',stage:'multi_video_model',preparation:{http_status}})),
    {code:'MEDIA_DECRYPT_FAILED',stage:'media_decrypt',preparation:{network_reason:'timeout'}},
    {code:'CACHE_WRITE_FAILED',stage:'cache_write',preparation:{network_reason:'timeout'}},
    {code:'VIDEO_MODEL_TRANSPORT',stage:'multi_video_model',preparation:{network_reason:'tls'}},
    {code:'VIDEO_MODEL_TRANSPORT',stage:'multi_video_model',preparation:{network_reason:'cancelled'}},
    {code:'VIDEO_MODEL_EMPTY',stage:'multi_video_model',preparation:{business_code:'101000',http_status:200}},
    {code:'VIDEO_MODEL_HTTP',stage:'multi_video_model',upstreamStatus:403,preparation:null},
    {code:'VIDEO_MODEL_READ',stage:'multi_video_model',preparation:{},message:'network timeout; please retry'},
    {code:'UNKNOWN',stage:'source_select',preparation:{network_reason:'timeout'}}
  ];
  for(const patch of errors){
    const error=transientPreparation(patch),recovery=create({maxAttempts:1});
    assert.equal(retryablePreparation(error),false,JSON.stringify(patch));
    assert.equal(recovery.nextPreparation(error),'stop');assert.equal(recovery.attempts(),0);
  }
});
