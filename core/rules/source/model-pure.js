'use strict';
var crypto=require('crypto');
function trim(value) { return String(value == null ? '' : value).replace(/^\s+|\s+$/g, ''); }
function number(value) { var n = Number(value); return isFinite(n) ? n : 0; }
function fail(message, status, code, stage) { var error = new Error(message); error.code = code || 'PROVIDER_ERROR'; if (status) error.status = status; if (stage) error.stage = stage; return error; }
// Keep numeric IDs exact without rebuilding every character of the input.
// Strings (including escaped quotes/backslashes) are consumed as one token, so
// digits inside URLs, signatures or nested JSON strings are never rewritten.
function parseExactJSON(text) {
  return JSON.parse(text.replace(/"(?:[^"\\]|\\[\s\S])*"|-?[0-9]+(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?/g, function (token) {
    return /^-?[0-9]{16,}$/.test(token) ? '"' + token + '"' : token;
  }));
}

function bitCount(value) { var count = 0; while (value) { count++; value &= value - 1; } return count; }
function base36(value) {
    if (value >= 48 && value <= 57) return value - 48;
    if (value >= 97 && value <= 122) return value - 97 + 10;
    if (value >= 65 && value <= 90) return value - 65 + 10;
    return -1;
  }
function decodeSpade(value) {
    var raw;
    try { raw = Buffer.from(value, 'base64'); } catch (error) { raw = Buffer.alloc(0); }
    if (!raw.length) { try { raw = Buffer.from(value.replace(/-/g, '+').replace(/_/g, '/'), 'base64'); } catch (ignored) {} }
    if (raw.length < 3 || raw.length > 1024) throw fail('spade_a 无效');
    var tagLength = (raw[0] ^ raw[1] ^ raw[2]) - 48;
    var length = raw.length - tagLength - 1;
    if (tagLength < 1 || length < 33 || length >= raw.length) throw fail('spade_a 结构无效');
    var seed = raw[raw.length - tagLength - 2] ^ raw[raw.length - tagLength - 1];
    var tag = Buffer.alloc(tagLength);
    var i;
    for (i = 0; i < tagLength; i++) tag[i] = raw[raw.length - tagLength + i] ^ seed;
    if (tag.toString() === 'app_v2' || tag.toString() === 'web_v2') throw fail('spade_a 格式不支持');
    var decoded = Buffer.alloc(length);
    var previous = [250, 85];
    for (i = 0; i < length; i++) {
      var current = raw[i + 1];
      decoded[i] = (previous[i % 2] ^ current) - 21 - bitCount(i) & 255;
      previous[i % 2] = current;
    }
    var keyLength = base36(decoded[0]);
    if (keyLength < 0 || keyLength >= 36 || length - keyLength - 1 !== 32) throw fail('spade_a 密钥载荷无效');
    var keyText = decoded.slice(1, 33).toString();
    if (!/^[0-9a-fA-F]{32}$/.test(keyText)) throw fail('CENC 密钥无效');
    return Buffer.from(keyText, 'hex');
  }
function modelString(value) { if (typeof value === 'string') return trim(value); if (value == null) return ''; return String(value); }
function modelRows(value) {
    if (Array.isArray(value)) return value;
    if (!value || typeof value !== 'object') return [];
    return Object.keys(value).map(function (key) { return value[key]; }).filter(function (row) { return row && typeof row === 'object'; });
  }
function asMap(value) { return value && typeof value === 'object' && !Array.isArray(value) ? value : null; }
function businessCode(envelope) {
    var code = envelope && (envelope.code == null ? envelope.Code : envelope.code);
    if (modelString(code)) return modelString(code);
    var data = asMap(envelope && envelope.data);
    return modelString(data && (data.code == null ? data.Code : data.code));
  }
function modelURL(raw, model) {
    if (!modelString(model.key_seed)) {
      if (/^https:\/\//i.test(raw)) return raw;
      try { return Buffer.from(raw, 'base64').toString(); } catch (ignored) { return ''; }
    }
    try {
      var seed = Buffer.from(modelString(model.key_seed), 'base64'), bytes = Buffer.from(raw, 'base64');
      if (!seed.length || bytes.length < 20 || bytes[0] !== 0xa8 || bytes[2] !== 1 || bytes[3] !== 0 || (bytes.length - 4) % 16) return '';
      var hash = crypto.createHash('sha512').update(seed).digest();
      var key = crypto.createHash('sha512').update(Buffer.concat([hash, Buffer.from('4dd4c2e6b83162090e52b3c7a6733ba41cb2462b829ab58a196b39db57177524f49baf7f08e8d68d26a72e37c1a95a2f1f05a51892aef2949732b62a38aadd58', 'hex')])).digest();
      var decipher = crypto.createDecipheriv('aes-128-cbc', key.slice(0, 16), key.slice(16, 32));
      decipher.setAutoPadding(false);
      var plain = Buffer.concat([decipher.update(bytes.slice(4)), decipher.final()]);
      var pad = plain[plain.length - 1];
      if (pad >= 1 && pad <= 16 && pad <= plain.length) {
        for (var i = plain.length - pad; i < plain.length; i++) if (plain[i] !== pad) return '';
        plain = plain.slice(0, plain.length - pad);
      }
      return plain.toString().replace(/\x00+$/, '');
    } catch (ignoredKeySeed) { return ''; }
  }
function isByteVC2(codec) { return /^(bytevc2|bvc2)$/i.test(String(codec || '')); }
function onlyByteVC2(model) {
    var rows = modelRows(model.video_list);
    return rows.length > 0 && rows.every(function (row) { return isByteVC2(row && row.codec_type || row && row.video_meta && row.video_meta.codec_type); });
  }
function sameFallbackVideo(reference, candidate) {
    var a = modelString(reference.video_id), b = modelString(candidate.video_id);
    var x = Number(reference.video_duration), y = Number(candidate.video_duration);
    return !(a && b && a !== b) && !(x > 0 && y > 0 && Math.abs(x - y) > 0.5);
  }
function fallbackCodecURL(raw, codec) {
    var at = raw.indexOf('?'), base = at < 0 ? raw : raw.slice(0, at), query = at < 0 ? '' : raw.slice(at + 1);
    var parts = query ? query.split('&').filter(function (part) {
      var key = part.split('=')[0];
      try { key = decodeURIComponent(key.replace(/\+/g, ' ')); } catch (ignored) {}
      return key !== 'codec_type' && key !== 'force_codec';
    }) : [];
    // Preserve the raw signed query, including encoding and parameter order.
    return base + '?' + parts.concat([codec]).join('&');
  }
function fallbackAPI(value) {
    if (typeof value === 'string') {
      var text = trim(value), parsed;
      try { parsed = parseExactJSON(text); } catch (ignored) { return text; }
      if (Array.isArray(parsed)) return fallbackAPI(parsed[0]);
      if (parsed && typeof parsed === 'object') return fallbackAPI(parsed.fallback_api);
      return text;
    }
    if (Array.isArray(value)) return value.length ? fallbackAPI(value[0]) : '';
    if (value && typeof value === 'object') return fallbackAPI(value.fallback_api);
    return '';
  }
function playbackQuery(device, stamp) {
    return {
      _rticket: String(stamp), ac: 'wifi', aid: '8662', app_name: 'novelread', channel: 'update_64', cdid: device.cdid,
      compliance_status: '0', device_brand: 'Redmi', device_id: device.deviceID, device_platform: 'android',
      device_type: '25053RT47C', dpi: '520', dragon_device_type: 'phone', host_abi: 'arm64-v8a', iid: device.installID,
      is_android_pad_screen: '0', language: 'zh', manifest_version_code: '71332', need_personal_recommend: '1',
      os: 'android', os_api: '36', os_version: '16', player_so_load: '1', pv_player: '71332',
      resolution: '1280*2772', ssmix: 'a', update_version_code: '71332', version_code: '71332', version_name: '7.1.3.32'
    };
  }
function videoTabQuery(device, stamp, vid) {
    var query = playbackQuery(device, stamp);
    Object.assign(query, {
      player_so_load: '1',
      video_id: String(vid),
      video_id_type: '0',
      device_level: '1',
      need_all_video_definition: '1',
      need_mp4_align: '0',
      use_os_player: '0',
      video_platform: '1024',
      source: '0',
      from_video_id: ''
    });
    return query;
  }
function decodeModel(value) {
    if (typeof value === 'string') {
      try { return parseExactJSON(value); } catch (ignored) {}
    }
    return value;
  }
function videoTabEnvelope(vid, root) {
    var data = asMap(root && root.data);
    if (!data) return null;
    var rows = asMap(data.video_model_data) || data;
    var row = asMap(rows[String(vid)]);
    if (!row && data.video_model != null) row = data;
    if (!row) {
      Object.keys(rows).some(function (key) {
        var candidate = asMap(rows[key]);
        if (candidate && candidate.video_model != null) { row = candidate; return true; }
        return false;
      });
    }
    if (!row || row.video_model == null) return null;
    var model = decodeModel(row.video_model);
    return { code: 0, data: (function () { var out = {}; out[String(vid)] = { video_model: model }; return out; }()) };
  }
function videoTabEnvelopeExact(vid, root) {
    var data = asMap(root && root.data);
    if (!data) return null;
    var rows = asMap(data.video_model_data) || data;
    var row = asMap(rows[String(vid)]);
    if (!row || row.video_model == null) return null;
    var model = decodeModel(row.video_model);
    if (!model || typeof model !== 'object' || Array.isArray(model)) return null;
    return { code: 0, data: (function () { var out = {}; out[String(vid)] = { video_model: model }; return out; }()) };
  }
module.exports={trim:trim,number:number,fail:fail,parseExactJSON:parseExactJSON,bitCount:bitCount,base36:base36,decodeSpade:decodeSpade,modelString:modelString,modelRows:modelRows,asMap:asMap,businessCode:businessCode,modelURL:modelURL,isByteVC2:isByteVC2,onlyByteVC2:onlyByteVC2,sameFallbackVideo:sameFallbackVideo,fallbackCodecURL:fallbackCodecURL,fallbackAPI:fallbackAPI,playbackQuery:playbackQuery,videoTabQuery:videoTabQuery,decodeModel:decodeModel,videoTabEnvelope:videoTabEnvelope,videoTabEnvelopeExact:videoTabEnvelopeExact,ua:typeof UA==='undefined'?'':UA};
