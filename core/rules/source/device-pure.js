'use strict';
var crypto=require('crypto'),zlib=require('zlib'),UA='com.phoenix.read/73532 (Linux; U; Android 16; zh_CN; 25053RT47C; Build/BP2A.250605.031.A3; Cronet/TTNetVersion:04657795 2026-01-23 QuicVersion:c67e9834 2025-09-08)';
function trim(v) { return String(v == null ? '' : v).replace(/^\s+|\s+$/g, ''); }
function str(v) { return v == null ? '' : String(v); }
function validID(v) { return /^[0-9]{1,32}$/.test(trim(v)); }
function fail(message, status, code) { var e = new Error(message); e.status = status || 502; e.code = code || 'ACCOUNT_ERROR'; return e; }
// Keep numeric IDs exact without rebuilding every character of the input.
// Strings (including escaped quotes/backslashes) are consumed as one token, so
// digits inside URLs, signatures or nested JSON strings are never rewritten.
function parseExactJSON(text) {
  return JSON.parse(text.replace(/"(?:[^"\\]|\\[\s\S])*"|-?[0-9]+(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?/g, function (token) {
    return /^-?[0-9]{16,}$/.test(token) ? '"' + token + '"' : token;
  }));
}

function uuid() { var b = crypto.randomBytes(16); b[6] = (b[6] & 15) | 64; b[8] = (b[8] & 63) | 128; return b.toString('hex').replace(/^(.{8})(.{4})(.{4})(.{4})(.{12}).*$/, '$1-$2-$3-$4-$5'); }
function device() { return { cdid: uuid(), clientudid: uuid(), openudid: crypto.randomBytes(8).toString('hex'), created: Date.now() }; }
function appQuery(s) {
    var q = { ac: 'wifi', aid: '8662', app_name: 'novelread', channel: 'update_64', device_brand: 'Redmi', device_id: s.device_id, device_platform: 'android', device_type: '25053RT47C', dpi: '520', iid: s.install_id, language: 'zh', manifest_version_code: '73532', os: 'android', os_api: '36', os_version: '16', resolution: '1280*2772', ssmix: 'a', update_version_code: '73532', version_code: '73532', version_name: '7.3.5.32' };
    if (s.device) { q.cdid = s.device.cdid; q.openudid = s.device.openudid; }
    return q;
  }
function sortedQuery(values) { return Object.keys(values).sort().map(function (key) { return encodeURIComponent(key) + '=' + encodeURIComponent(String(values[key])); }).join('&'); }
function le32(n) { var b = Buffer.alloc(4); b.writeUInt32LE(n >>> 0, 0); return b; }
function protocolDevicePayload(d, stamp) {
    var h = { aid: 8662, access: 'wifi', app_version: '7.3.5.32', app_version_minor: '', channel: 'update_64', device_brand: 'Redmi', device_manufacturer: 'Redmi', device_model: '25053RT47C', device_category: 'phone', device_platform: 'android', os: 'Android', os_api: 36, os_version: '16', density_dpi: 520, display_density: 'xxxhdpi', resolution: '2772x1280', language: 'zh', timezone: 8, tz_name: 'Asia/Shanghai', tz_offset: 28800, region: 'CN', package: 'com.phoenix.read', version_code: 73532, manifest_version_code: 73532, update_version_code: 73532, apk_first_install_time: d.created, cdid: d.cdid, clientudid: d.clientudid, openudid: d.openudid, cpu_abi: 'arm64-v8a', display_name: '红果短剧', sdk_version: '3.7.2', sdk_target_version: 29, sdk_flavor: 'china', guest_mode: 0, is_system_app: 0, not_request_sender: 0, oaid_may_support: true, ipv6_list: [], sim_serial_number: [], custom: { is_android_fold: 0, filter_warn: 0, web_ua: '', is_android_pad: 0, client_ipv4: '' } };
    return Buffer.from(JSON.stringify({ magic_tag: 'ss_app_log', header: h, _gen_time: stamp }));
  }
function deviceKey(seed) { var h = crypto.createHash('sha512').update(seed).digest(); return crypto.createHash('sha512').update(Buffer.concat([h, Buffer.from('4dd4c2e6b83162090e52b3c7a6733ba41cb2462b829ab58a196b39db57177524f49baf7f08e8d68d26a72e37c1a95a2f1f05a51892aef2949732b62a38aadd58', 'hex')])).digest(); }
function ttEncrypt(plain, seed) {
    var zipped = zlib.gzipSync(plain, { level: 9 }); Buffer.from([0x1f, 0x8b, 8, 0, 0, 0, 0, 0, 0, 0]).copy(zipped, 0);
    var hash = crypto.createHash('sha512').update(zipped).digest(); var p = Buffer.concat([hash, zipped]); var pad = 16 - (p.length % 16); p = Buffer.concat([p, Buffer.alloc(pad, pad)]); var key = deviceKey(seed); var cipher = crypto.createCipheriv('aes-128-cbc', key.slice(0, 16), key.slice(16, 32)); cipher.setAutoPadding(false); return Buffer.concat([Buffer.from([0x74, 0x63, 5, 0x10, 0, 0]), seed, cipher.update(p), cipher.final()]);
  }
function ttDecrypt(input) {
    if (input.length < 118 || input[0] !== 0x74 || input[1] !== 0x63 || (input.length - 38) % 16) throw fail('设备注册响应无效', 502, 'ACCOUNT_DEVICE');
    var seed = input.slice(6, 38), key = deviceKey(seed), decipher = crypto.createDecipheriv('aes-128-cbc', key.slice(0, 16), key.slice(16, 32)); decipher.setAutoPadding(false); var p = Buffer.concat([decipher.update(input.slice(38)), decipher.final()]); var pad = p[p.length - 1]; if (pad < 1 || pad > 16) throw fail('设备注册响应无效', 502, 'ACCOUNT_DEVICE'); p = p.slice(0, p.length - pad); if (p.length < 64) throw fail('设备注册响应无效', 502, 'ACCOUNT_DEVICE'); var hash = crypto.createHash('sha512').update(p.slice(64)).digest(); if (!hash.equals(p.slice(0, 64))) throw fail('设备注册响应校验失败', 502, 'ACCOUNT_DEVICE'); return zlib.gunzipSync(p.slice(64));
  }
module.exports={trim:trim,str:str,validID:validID,fail:fail,parseExactJSON:parseExactJSON,uuid:uuid,device:device,appQuery:appQuery,sortedQuery:sortedQuery,le32:le32,protocolDevicePayload:protocolDevicePayload,deviceKey:deviceKey,ttEncrypt:ttEncrypt,ttDecrypt:ttDecrypt,ua:typeof UA==='undefined'?'':UA};
