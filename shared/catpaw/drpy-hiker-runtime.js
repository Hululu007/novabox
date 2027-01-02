// Copyright (C) 2026 Pilipala. SPDX-License-Identifier: GPL-3.0-only
'use strict';
/*
 * HikerView (海阔) native rule host for the DRPY runtime.
 *
 * A Hiker source is a JSON rule whose `find_rule` / `searchFind` /
 * `detail_find_rule` entries hold `js:` snippets that run inside the Hiker
 * host, where sibling modules are pulled in through `$.require(path)`. None of
 * that host API exists in the DRPY core, so this file provides it and maps the
 * flat `col_type` item list of the Hiker layout protocol onto the DRPY
 * home / category / detail / play contract.
 *
 * Only the video shaped part of the layout protocol is mapped: movie rows
 * become list entries, the leading run of filter buttons becomes categories,
 * and the text rows of a detail page become a play list. Decoration rows
 * (blank blocks, tags, banners) are dropped.
 *
 * The module runs inside the DRPY worker's VM context, which has no Node
 * globals, so byte strings, base64 and UTF-8 are implemented here and the
 * host bridges (`req`, `local`, `nodeCipher`, `rsaPublicEncrypt`,
 * `nodeDigest`) are reused for networking, storage and cryptography.
 */
(function () {
  if (globalThis.__hiker) return;

  var globalEval = globalThis.eval;
  var LAZY_MARK = 'hiker://lazy?s=';
  var MAX_PAGES = 64;
  var MAX_ITEMS = 4000;

  // ------------------------------------------------------------ primitives

  function isObject(value) {
    return value !== null && typeof value === 'object' && !Array.isArray(value);
  }

  function str(value) {
    return value === undefined || value === null ? '' : String(value);
  }

  function stripTags(value) {
    return str(value)
      .replace(/<[^>]*>/g, '')
      .replace(/&nbsp;/g, ' ')
      .replace(/&amp;/g, '&')
      .replace(/&quot;/g, '"')
      .replace(/&#39;/g, "'")
      .replace(/&lt;/g, '<')
      .replace(/&gt;/g, '>')
      .replace(/\s+/g, ' ')
      .trim();
  }

  function cleanPicture(value) {
    var picture = str(value);
    var at = picture.indexOf('@');
    if (at >= 0) picture = picture.slice(0, at);
    return picture;
  }

  function bytesOf(value) {
    var source = str(value);
    var out = [];
    for (var i = 0; i < source.length; i++) {
      var code = source.charCodeAt(i);
      if (code < 0x80) {
        out.push(code);
      } else if (code < 0x800) {
        out.push(0xc0 | (code >> 6), 0x80 | (code & 63));
      } else if (code >= 0xd800 && code <= 0xdbff && i + 1 < source.length) {
        var low = source.charCodeAt(i + 1);
        if (low >= 0xdc00 && low <= 0xdfff) {
          i++;
          var point = 0x10000 + ((code - 0xd800) << 10) + (low - 0xdc00);
          out.push(
            0xf0 | (point >> 18),
            0x80 | ((point >> 12) & 63),
            0x80 | ((point >> 6) & 63),
            0x80 | (point & 63)
          );
        } else {
          out.push(0xef, 0xbf, 0xbd);
        }
      } else {
        out.push(0xe0 | (code >> 12), 0x80 | ((code >> 6) & 63), 0x80 | (code & 63));
      }
    }
    return out;
  }

  function stringOf(bytes) {
    var source = toByteArray(bytes);
    var out = '';
    var index = 0;
    while (index < source.length) {
      var byte = source[index++] & 255;
      var code;
      if (byte < 0x80) {
        code = byte;
      } else if (byte >= 0xc0 && byte < 0xe0) {
        code = ((byte & 31) << 6) | (source[index++] & 63);
      } else if (byte >= 0xe0 && byte < 0xf0) {
        code = ((byte & 15) << 12) | ((source[index++] & 63) << 6) | (source[index++] & 63);
      } else if (byte >= 0xf0) {
        code =
          ((byte & 7) << 18) |
          ((source[index++] & 63) << 12) |
          ((source[index++] & 63) << 6) |
          (source[index++] & 63);
      } else {
        code = 0xfffd;
      }
      if (code >= 0x10000) {
        code -= 0x10000;
        out += String.fromCharCode(0xd800 + (code >> 10), 0xdc00 + (code & 1023));
      } else {
        out += String.fromCharCode(code);
      }
    }
    return out;
  }

  // A Java byte is signed, so a rule that stores 0xFF through
  // Integer.byteValue() hands back -1. Raw octets must stay unsigned on the
  // wire, otherwise the next bit shift sign-extends them into garbage.
  function toByteArray(value) {
    if (value === undefined || value === null) return [];
    if (value instanceof Array) {
      var out = new Array(value.length);
      for (var i = 0; i < value.length; i++) out[i] = value[i] & 255;
      return out;
    }
    if (typeof value === 'number') return [value & 255];
    if (typeof value === 'string') return bytesOf(value);
    if (typeof value._bytes !== 'undefined') return toByteArray(value._bytes);
    if (typeof value.length === 'number') {
      var list = [];
      for (var j = 0; j < value.length; j++) list.push(value[j] & 255);
      return list;
    }
    return bytesOf(str(value));
  }

  var B64 =
    'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';

  function base64Encode(bytes) {
    var source = toByteArray(bytes);
    var out = '';
    var index = 0;
    for (; index + 2 < source.length; index += 3) {
      var packed = (source[index] << 16) | (source[index + 1] << 8) | source[index + 2];
      out +=
        B64[(packed >> 18) & 63] +
        B64[(packed >> 12) & 63] +
        B64[(packed >> 6) & 63] +
        B64[packed & 63];
    }
    var rest = source.length - index;
    if (rest === 1) {
      var single = source[index] << 16;
      out += B64[(single >> 18) & 63] + B64[(single >> 12) & 63] + '==';
    } else if (rest === 2) {
      var pair = (source[index] << 16) | (source[index + 1] << 8);
      out += B64[(pair >> 18) & 63] + B64[(pair >> 12) & 63] + B64[(pair >> 6) & 63] + '=';
    }
    return out;
  }

  function base64Decode(value) {
    var source = str(value).replace(/[^A-Za-z0-9+/=]/g, '');
    var out = [];
    var index = 0;
    while (index < source.length) {
      var first = B64.indexOf(source[index++]);
      var second = B64.indexOf(source[index++]);
      var third = index < source.length ? B64.indexOf(source[index++]) : -1;
      var fourth = index < source.length ? B64.indexOf(source[index++]) : -1;
      if (first < 0 || second < 0) break;
      out.push(((first << 2) | (second >> 4)) & 255);
      if (third >= 0) out.push(((second << 4) | (third >> 2)) & 255);
      if (fourth >= 0) out.push(((third << 6) | fourth) & 255);
    }
    return out;
  }

  function base64Url(value) {
    return base64Encode(bytesOf(str(value)))
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/, '');
  }

  function base64UrlDecode(value) {
    var text = str(value).replace(/-/g, '+').replace(/_/g, '/');
    while (text.length % 4) text += '=';
    return base64Decode(text);
  }

  // Opaque handles keep the Hiker navigation URLs out of the DRPY id fields:
  // TVBox splits play lists on '#' and '$', and Hiker URLs carry both.
  function encodeHandle(value) {
    return 'hk' + base64Url(str(value));
  }

  function decodeHandle(value) {
    var text = str(value);
    if (text.slice(0, 2) !== 'hk') return '';
    return stringOf(base64UrlDecode(text.slice(2)));
  }

  function sleepMs(value) {
    var wait = Math.max(0, Math.min(2000, Number(value) || 0));
    if (!wait) return;
    try {
      var buffer = new Int32Array(new SharedArrayBuffer(4));
      Atomics.wait(buffer, 0, 0, wait);
    } catch (ignored) {
      /* A runtime without blocking waits still answers the request. */
    }
  }

  // ------------------------------------------------------------ Java bridge

  function javaApi() {
    function JString(value, charset) {
      if (!(this instanceof JString)) return new JString(value, charset);
      this._text = charset ? stringOf(toByteArray(value)) : str(value);
    }
    JString.prototype.getBytes = function () {
      return bytesOf(this._text);
    };
    JString.prototype.toString = function () {
      return this._text;
    };

    function JInteger(value) {
      if (!(this instanceof JInteger)) return new JInteger(value);
      this._value = Number(value) | 0;
    }
    JInteger.prototype.byteValue = function () {
      var value = this._value & 255;
      return value >= 128 ? value - 256 : value;
    };
    JInteger.prototype.intValue = function () {
      return this._value;
    };
    JInteger.prototype.toString = function () {
      return String(this._value);
    };

    function JByteArray(length) {
      var out = new Array(Math.max(0, Number(length) || 0));
      for (var i = 0; i < out.length; i++) out[i] = 0;
      return out;
    }

    function JCipher(algorithm) {
      if (!(this instanceof JCipher)) return new JCipher(algorithm);
      this._algorithm = str(algorithm).toUpperCase();
      this._mode = 1;
      this._key = null;
      this._iv = null;
    }
    JCipher.ENCRYPT_MODE = 1;
    JCipher.DECRYPT_MODE = 2;
    JCipher.getInstance = function (algorithm) {
      return new JCipher(algorithm);
    };
    JCipher.prototype.init = function (mode, key, iv) {
      this._mode = Number(mode) || 1;
      this._key = key && key._bytes ? key._bytes : toByteArray(key);
      this._iv = iv ? (iv._bytes ? iv._bytes : toByteArray(iv)) : null;
      return this;
    };
    JCipher.prototype.doFinal = function (data) {
      var input = data === undefined || data === null ? [] : toByteArray(data);
      if (this._algorithm.indexOf('AES/') === 0) {
        var bits = this._key.length * 8;
        if (bits !== 128 && bits !== 256) throw new Error('drpy_crypto_invalid');
        var cbc = this._algorithm.indexOf('/CBC/') >= 0;
        var algorithm = 'aes-' + bits + (cbc ? '-cbc' : '-ecb');
        var operation = this._mode === JCipher.DECRYPT_MODE ? 'decrypt' : 'encrypt';
        var result = globalThis.nodeCipher(
          operation,
          algorithm,
          base64Encode(this._key),
          this._iv ? base64Encode(this._iv) : '',
          base64Encode(input),
          ''
        );
        if (!result || typeof result.data !== 'string') throw new Error('drpy_crypto_invalid');
        return base64Decode(result.data);
      }
      if (this._algorithm.indexOf('RSA/') === 0) {
        if (this._mode === JCipher.DECRYPT_MODE) throw new Error('drpy_crypto_invalid');
        var encrypted = globalThis.rsaPublicEncrypt(pemFromDer(this._key), base64Encode(input));
        return base64Decode(str(encrypted));
      }
      throw new Error('drpy_crypto_invalid');
    };

    function pemFromDer(bytes) {
      var body = base64Encode(bytes);
      var lines = [];
      for (var i = 0; i < body.length; i += 64) lines.push(body.substr(i, 64));
      return (
        '-----BEGIN PUBLIC KEY-----\n' + lines.join('\n') + '\n-----END PUBLIC KEY-----\n'
      );
    }

    function JMessageDigest(algorithm) {
      if (!(this instanceof JMessageDigest)) return new JMessageDigest(algorithm);
      this._algorithm = str(algorithm).toLowerCase();
      this._chunks = [];
    }
    JMessageDigest.prototype.update = function (data) {
      this._chunks.push(toByteArray(data));
      return this;
    };
    JMessageDigest.prototype.digest = function () {
      var all = [];
      for (var i = 0; i < this._chunks.length; i++) all = all.concat(this._chunks[i]);
      var digest = globalThis.nodeDigest(this._algorithm, base64Encode(all));
      if (!digest || typeof digest.length !== 'number') throw new Error('drpy_crypto_invalid');
      return digest;
    };

    function newUuid() {
      var bytes = new Uint8Array(16);
      globalThis.crypto.getRandomValues(bytes);
      bytes[6] = (bytes[6] & 15) | 64;
      bytes[8] = (bytes[8] & 63) | 128;
      var hex = '';
      for (var i = 0; i < bytes.length; i++) {
        hex += ('0' + (bytes[i] & 255).toString(16)).slice(-2);
      }
      return (
        hex.slice(0, 8) +
        '-' +
        hex.slice(8, 12) +
        '-' +
        hex.slice(12, 16) +
        '-' +
        hex.slice(16, 20) +
        '-' +
        hex.slice(20)
      );
    }

    function JUUID(value) {
      if (!(this instanceof JUUID)) return new JUUID(value);
      this._value = str(value);
    }
    JUUID.prototype.toString = function () {
      return this._value;
    };

    function JByteArrayOutputStream() {
      if (!(this instanceof JByteArrayOutputStream)) return new JByteArrayOutputStream();
      this._chunks = [];
    }
    JByteArrayOutputStream.prototype.write = function (data, offset, length) {
      var bytes = toByteArray(data);
      if (offset === undefined) {
        this._chunks.push(bytes);
        return;
      }
      var end = length === undefined ? bytes.length : offset + length;
      this._chunks.push(bytes.slice(offset, end));
    };
    JByteArrayOutputStream.prototype.toByteArray = function () {
      var out = [];
      for (var i = 0; i < this._chunks.length; i++) out = out.concat(this._chunks[i]);
      return out;
    };
    JByteArrayOutputStream.prototype.toString = function () {
      return stringOf(this.toByteArray());
    };

    function JInputStream(bytes) {
      this._bytes = toByteArray(bytes);
      this._position = 0;
    }
    JInputStream.prototype.read = function (target) {
      var count = Math.min(target.length, this._bytes.length - this._position);
      if (count <= 0) return -1;
      for (var i = 0; i < count; i++) target[i] = this._bytes[this._position + i];
      this._position += count;
      return count;
    };
    JInputStream.prototype.available = function () {
      return this._bytes.length - this._position;
    };
    JInputStream.prototype.close = function () {};

    function JOutputStream(connection) {
      this._connection = connection;
    }
    JOutputStream.prototype.write = function (data) {
      this._connection._write(toByteArray(data));
    };
    JOutputStream.prototype.flush = function () {};
    JOutputStream.prototype.close = function () {
      this._connection._closed = true;
    };

    function JURLConnection(url) {
      this._url = str(url);
      this._method = 'GET';
      this._headers = {};
      this._chunks = [];
      this._closed = false;
      this._done = false;
      this._code = 0;
      this._bytes = [];
    }
    JURLConnection.prototype.setRequestMethod = function (method) {
      this._method = str(method).toUpperCase();
    };
    JURLConnection.prototype.setDoOutput = function (value) {
      this._output = !!value;
    };
    JURLConnection.prototype.setRequestProperty = function (key, value) {
      this._headers[str(key)] = str(value);
    };
    JURLConnection.prototype.setConnectTimeout = function () {};
    JURLConnection.prototype.setReadTimeout = function () {};
    JURLConnection.prototype.setUseCaches = function () {};
    JURLConnection.prototype.setFixedLengthStreamingMode = function () {};
    JURLConnection.prototype.getOutputStream = function () {
      return new JOutputStream(this);
    };
    JURLConnection.prototype._write = function (bytes) {
      this._chunks.push(bytes);
    };
    JURLConnection.prototype._perform = function () {
      if (this._done) return;
      this._done = true;
      var options = { method: this._method, headers: this._headers, buffer: 2 };
      if (this._chunks.length) {
        var body = [];
        for (var i = 0; i < this._chunks.length; i++) body = body.concat(this._chunks[i]);
        options.bodyBase64 = base64Encode(body);
      }
      var response = globalThis.req(this._url, options);
      this._code = Number(response && response.code) || 0;
      this._bytes = base64Decode(response && response.content);
    };
    JURLConnection.prototype.getResponseCode = function () {
      this._perform();
      return this._code;
    };
    JURLConnection.prototype.getInputStream = function () {
      this._perform();
      return new JInputStream(this._bytes);
    };
    JURLConnection.prototype.getErrorStream = function () {
      this._perform();
      return this._code >= 400 ? new JInputStream(this._bytes) : null;
    };

    function JURL(url) {
      if (!(this instanceof JURL)) return new JURL(url);
      this._url = str(url);
    }
    JURL.prototype.openConnection = function () {
      return new JURLConnection(this._url);
    };
    JURL.prototype.toString = function () {
      return this._url;
    };

    var java = {
      lang: {
        String: JString,
        Integer: JInteger,
        Byte: { TYPE: { __javaByteType: true } },
        Thread: {
          sleep: function (value) {
            sleepMs(value);
          },
        },
        reflect: {
          Array: {
            newInstance: function (type, length) {
              return JByteArray(length);
            },
          },
        },
      },
      util: {
        Base64: {
          getEncoder: function () {
            return {
              encodeToString: function (bytes) {
                return base64Encode(bytes);
              },
            };
          },
          getDecoder: function () {
            return {
              decode: function (text) {
                return base64Decode(text);
              },
            };
          },
        },
        UUID: {
          randomUUID: function () {
            return new JUUID(newUuid());
          },
        },
      },
      security: {
        KeyFactory: {
          getInstance: function () {
            return {
              generatePublic: function (spec) {
                return { _bytes: toByteArray(spec) };
              },
            };
          },
        },
        spec: {
          X509EncodedKeySpec: function (bytes) {
            return { _bytes: toByteArray(bytes) };
          },
        },
        MessageDigest: {
          getInstance: function (algorithm) {
            return new JMessageDigest(algorithm);
          },
        },
      },
      io: { ByteArrayOutputStream: JByteArrayOutputStream },
      net: { URL: JURL },
    };

    var javax = {
      crypto: {
        Cipher: JCipher,
        spec: {
          SecretKeySpec: function (bytes) {
            return { _bytes: toByteArray(bytes) };
          },
          IvParameterSpec: function (bytes) {
            return { _bytes: toByteArray(bytes) };
          },
        },
      },
    };

    var android = {
      util: {
        Base64: {
          encodeToString: function (bytes) {
            return base64Encode(bytes);
          },
          decode: function (text) {
            return base64Decode(text);
          },
        },
      },
    };

    return { java: java, javax: javax, android: android };
  }

  // -------------------------------------------------------------- installer

  function install(rule) {
    var spec;
    try {
      spec = JSON.parse(str(rule && rule._hikerJson));
    } catch (error) {
      throw new Error('drpy_hiker_rule_invalid');
    }
    if (!isObject(spec)) throw new Error('drpy_hiker_rule_invalid');

    var pages = {};
    var pageList = spec.pages;
    if (typeof pageList === 'string') {
      // A Hiker rule ships its page list as a JSON document inside a string.
      try {
        pageList = JSON.parse(pageList);
      } catch (error) {
        pageList = [];
      }
    }
    if (!Array.isArray(pageList)) pageList = [];
    for (var index = 0; index < pageList.length && index < MAX_PAGES; index++) {
      var page = pageList[index];
      if (!isObject(page)) continue;
      var path = str(page.path);
      if (!path) continue;
      pages[path] = str(page.rule);
    }

    var pageCache = {};
    var session = {};
    var state = { result: null, pre: null, error: '' };
    var detailCache = {};
    var userAgent = '';

    var api = {
      exports: undefined,
      require: null,
    };

    // The DRPY core owns the shared storage namespace. Reuse its accessors so a
    // Hiker page and the core read and write the same persistent keys.
    var coreGetItem = typeof globalThis.getItem === 'function' ? globalThis.getItem : null;
    var coreSetItem = typeof globalThis.setItem === 'function' ? globalThis.setItem : null;

    function defaultUserAgent() {
      if (userAgent) return userAgent;
      var mode = str(spec.ua).toLowerCase();
      if (mode === 'pc' || mode === 'web' || mode === 'desktop') {
        return 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36';
      }
      return 'Mozilla/5.0 (Linux; Android 12; SM-S908E) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36';
    }

    function httpRequest(url, options) {
      var settings = options || {};
      var headers = {};
      if (settings.headers && isObject(settings.headers)) {
        for (var key in settings.headers) {
          if (!Object.prototype.hasOwnProperty.call(settings.headers, key)) continue;
          headers[key] = str(settings.headers[key]);
        }
      }
      var hasAgent = false;
      for (var name in headers) {
        if (Object.prototype.hasOwnProperty.call(headers, name) && name.toLowerCase() === 'user-agent') {
          hasAgent = true;
        }
      }
      if (!hasAgent) headers['User-Agent'] = defaultUserAgent();
      var request = { method: str(settings.method || 'GET').toUpperCase(), headers: headers };
      if (settings.timeout) request.timeout = Number(settings.timeout);
      if (settings.bodyBase64) {
        request.bodyBase64 = str(settings.bodyBase64);
        request.buffer = 2;
      } else if (settings.body !== undefined && settings.body !== null) {
        request.body = str(settings.body);
      }
      if (settings.buffer) request.buffer = Number(settings.buffer);
      return globalThis.req(str(url), request);
    }

    function httpText(url, options) {
      var response = httpRequest(url, options);
      if (!response || response.code < 200 || response.code >= 400) {
        throw new Error('drpy_hiker_http_failed');
      }
      return str(response.content);
    }

    function hostGetItem(key, fallback) {
      try {
        if (coreGetItem) return coreGetItem(key, fallback);
        var value = globalThis.local.get('RKEY', str(key));
        return value === null || value === undefined ? fallback : value;
      } catch (error) {
        return fallback;
      }
    }

    function hostSetItem(key, value) {
      try {
        if (coreSetItem) {
          coreSetItem(key, value === undefined ? '' : value);
          return;
        }
        globalThis.local.set('RKEY', str(key), value === undefined ? '' : value);
      } catch (error) {
        /* A read-only storage must not break the page. */
      }
    }

    function hostGetMyVar(key, fallback) {
      var name = str(key);
      var hit = Object.prototype.hasOwnProperty.call(session, name);
      return hit ? session[name] : fallback;
    }

    function hostPutMyVar(key, value) {
      session[str(key)] = value;
    }

    function hostGetParam(name) {
      var url = str(globalThis.MY_URL);
      var at = url.indexOf('?');
      if (at < 0) return '';
      var query = url.slice(at + 1);
      var hash = query.indexOf('#');
      if (hash >= 0) query = query.slice(0, hash);
      var parts = query.split('&');
      for (var i = 0; i < parts.length; i++) {
        var pair = parts[i].split('=');
        var key = '';
        var value = '';
        try {
          key = decodeURIComponent(pair[0]);
          value = decodeURIComponent(str(pair[1]).replace(/\+/g, ' '));
        } catch (error) {
          key = str(pair[0]);
          value = str(pair[1]);
        }
        if (key === str(name)) return value;
      }
      return '';
    }

    function jq(selector) {
      var selection = str(selector);
      return {
        lazyRule: function (fn) {
          var args = [];
          for (var i = 1; i < arguments.length; i++) args.push(arguments[i]);
          return lazyMarker(fn, args);
        },
        text: function () {
          return '';
        },
        html: function () {
          return '';
        },
        attr: function () {
          return '';
        },
        length: selection ? 1 : 0,
      };
    }

    function lazyMarker(fn, args) {
      if (typeof fn !== 'function') return 'hiker://empty';
      var payload;
      try {
        payload = JSON.stringify([String(fn), args || []]);
      } catch (error) {
        return 'hiker://empty';
      }
      return LAZY_MARK + base64Url(payload);
    }

    function activate(url) {
      var value = str(url);
      if (value.indexOf(LAZY_MARK) === 0) {
        var payload;
        try {
          payload = JSON.parse(stringOf(base64UrlDecode(value.slice(LAZY_MARK.length))));
        } catch (error) {
          return '';
        }
        if (!Array.isArray(payload) || payload.length !== 2) return '';
        var source = str(payload[0]);
        var args = Array.isArray(payload[1]) ? payload[1] : [];
        if (!source) return '';
        var fn;
        try {
          fn = globalEval('(' + source + ')');
        } catch (error) {
          return '';
        }
        if (typeof fn !== 'function') return '';
        var result;
        try {
          result = withHost(function () {
            return fn.apply(null, args);
          });
        } catch (error) {
          return '';
        }
        return result === undefined || result === null ? '' : str(result);
      }
      var at = value.indexOf('@lazyRule=.js:');
      if (at >= 0) {
        var code = value.slice(at + '@lazyRule=.js:'.length);
        var output;
        try {
          output = withHost(function () {
            return globalEval(code);
          });
        } catch (error) {
          return '';
        }
        return output === undefined || output === null ? '' : str(output);
      }
      return value;
    }

    function resolvePagePath(name) {
      var key = str(name);
      if (Object.prototype.hasOwnProperty.call(pages, key)) return key;
      var match = /^hiker:\/\/page\/(.+)$/.exec(key);
      if (match && Object.prototype.hasOwnProperty.call(pages, match[1])) return match[1];
      var tail = key.split('/').pop();
      if (Object.prototype.hasOwnProperty.call(pages, tail)) return tail;
      return '';
    }

    function requirePage(name) {
      var path = resolvePagePath(name);
      if (!path) throw new Error('drpy_hiker_page_missing');
      if (Object.prototype.hasOwnProperty.call(pageCache, path)) return pageCache[path];
      var source = str(pages[path]);
      if (/^\s*js:/i.test(source)) source = source.replace(/^\s*js:/i, '');
      var exported;
      withHost(function () {
        globalEval(source);
        exported = dollar.exports;
      });
      if (!isObject(exported)) exported = {};
      pageCache[path] = exported;
      return exported;
    }

    var dollar = function (selector) {
      return jq(selector);
    };
    dollar.require = requirePage;
    dollar.exports = undefined;
    api.require = requirePage;

    var bridge = javaApi();

    var HOST_NAMES = [
      '$',
      'getItem',
      'setItem',
      'getMyVar',
      'putMyVar',
      'storage0',
      'fetch',
      'request',
      'setResult',
      'setPreResult',
      'setError',
      'getParam',
      'toast',
      'input',
      'show',
      'hide',
      'sleep',
      'refreshPage',
      'updateItem',
      'addItemAfter',
      'deleteItemByCls',
      'findItem',
      'registerTask',
      'MY_URL',
      'MY_HOME',
      'MY_PAGE',
      'MY_KEYWORD',
      'MY_TYPE',
      'MY_RULE',
      'java',
      'javax',
      'android',
      'Packages',
    ];

    function hostValues() {
      return {
        $: dollar,
        getItem: hostGetItem,
        setItem: hostSetItem,
        getMyVar: hostGetMyVar,
        putMyVar: hostPutMyVar,
        storage0: {
          getItem: hostGetItem,
          setItem: hostSetItem,
          getMyVar: hostGetMyVar,
          putMyVar: hostPutMyVar,
          removeItem: function (key) {
            try {
              globalThis.local.delete('RKEY', str(key));
            } catch (error) {
              /* ignore */
            }
          },
        },
        fetch: function (url, options) {
          try {
            return httpText(url, options);
          } catch (error) {
            return '';
          }
        },
        request: function (url, options) {
          try {
            return httpText(url, options);
          } catch (error) {
            return '';
          }
        },
        setResult: function (value) {
          state.result = value;
        },
        setPreResult: function (value) {
          state.pre = value;
        },
        setError: function (message) {
          state.error = str(message);
        },
        getParam: hostGetParam,
        toast: function () {},
        input: function () {
          return '';
        },
        show: function () {},
        hide: function () {},
        sleep: sleepMs,
        refreshPage: function () {},
        updateItem: function () {},
        addItemAfter: function () {},
        deleteItemByCls: function () {},
        findItem: function () {
          return { title: '', desc: '' };
        },
        registerTask: function () {},
        MY_URL: '',
        MY_HOME: str(spec.homeUrl || spec.url || ''),
        MY_PAGE: 1,
        MY_KEYWORD: '',
        MY_TYPE: str(spec.type || ''),
        MY_RULE: spec,
        java: bridge.java,
        javax: bridge.javax,
        android: bridge.android,
        Packages: {
          java: bridge.java,
          javax: bridge.javax,
          android: bridge.android,
        },
      };
    }

    var values = hostValues();

    function withHost(action) {
      var saved = [];
      for (var i = 0; i < HOST_NAMES.length; i++) {
        var name = HOST_NAMES[i];
        var existed = name in globalThis;
        saved.push({ name: name, existed: existed, value: existed ? globalThis[name] : undefined });
        globalThis[name] = values[name];
      }
      try {
        return action();
      } finally {
        for (var j = saved.length - 1; j >= 0; j--) {
          var entry = saved[j];
          if (entry.existed) globalThis[entry.name] = entry.value;
          else delete globalThis[entry.name];
        }
      }
    }

    function applyGlobals(context) {
      var scope = context || {};
      globalThis.MY_URL = str(scope.url);
      globalThis.MY_HOME = str(scope.home || spec.homeUrl || spec.url || '');
      globalThis.MY_PAGE = scope.page || 1;
      globalThis.MY_KEYWORD = str(scope.keyword);
      globalThis.MY_TYPE = str(scope.type || spec.type || '');
      globalThis.MY_RULE = spec;
    }

    function runSnippet(code, context) {
      var source = str(code);
      if (!source) return null;
      if (/^\s*js:/i.test(source)) source = source.replace(/^\s*js:/i, '');
      state.result = null;
      state.pre = null;
      state.error = '';
      withHost(function () {
        applyGlobals(context);
        try {
          globalEval(source);
        } catch (error) {
          state.error = str((error && error.message) || error);
        }
      });
      return state.result;
    }

    function itemsOf(result) {
      var list = [];
      if (Array.isArray(result)) list = result;
      else if (isObject(result)) list = [result];
      if (list.length > MAX_ITEMS) list = list.slice(0, MAX_ITEMS);
      return list;
    }

    function isVideoItem(item) {
      if (!isObject(item)) return false;
      var type = str(item.col_type);
      if (type.indexOf('movie_') === 0) return true;
      if (type === 'video_1' || type === 'pic_1_card') return true;
      if (!type && (item.pic_url || item.img)) return true;
      return false;
    }

    function isCategoryItem(item) {
      if (!isObject(item)) return false;
      var type = str(item.col_type);
      if (type !== 'scroll_button' && type !== 'flex_button') return false;
      return !!str(item.url);
    }

    function toVod(item) {
      var url = str(item.url);
      return {
        vod_id: encodeHandle(url || str(item.title)),
        vod_name: stripTags(item.title),
        vod_pic: cleanPicture(item.pic_url || item.img),
        vod_remarks: stripTags(item.desc),
      };
    }

    function toCategory(item) {
      return {
        type_id: encodeHandle(str(item.url)),
        type_name: stripTags(item.title),
      };
    }

    function collectList(items) {
      var list = [];
      var classes = [];
      var seenContent = false;
      for (var i = 0; i < items.length; i++) {
        var item = items[i];
        if (!isObject(item)) continue;
        var type = str(item.col_type);
        if (isCategoryItem(item)) {
          // A Hiker page opens with a banner row and then the navigation
          // buttons, so the categories are the buttons that precede the first
          // content row.
          if (!seenContent) classes.push(toCategory(item));
          continue;
        }
        if (type.indexOf('movie_') === 0 || type === 'video_1') seenContent = true;
        if (isVideoItem(item)) list.push(toVod(item));
      }
      return { classes: classes, list: list };
    }

    function findRule(context) {
      var items = itemsOf(runSnippet(spec.find_rule, context));
      return collectList(items);
    }

    function detailItems(url) {
      var key = str(url);
      if (Object.prototype.hasOwnProperty.call(detailCache, key)) return detailCache[key];
      var source = str(spec.detail_find_rule);
      var rule = ruleFromUrl(key);
      if (rule) source = rule;
      var items = itemsOf(runSnippet(source, { url: key, page: 1 }));
      detailCache[key] = items;
      return items;
    }

    function ruleFromUrl(url) {
      var value = str(url);
      var at = value.indexOf('@rule=js:');
      if (at < 0) return '';
      return value.slice(at + '@rule=js:'.length);
    }

    globalThis.__drpy = globalThis.__drpy || {};

    globalThis.__drpy.home = function () {
      var collected = findRule({ url: str(spec.homeUrl || spec.url || ''), page: 1 });
      var classes = collected.classes;
      if (!classes.length) {
        classes = [{ type_id: encodeHandle(''), type_name: '推荐' }];
      }
      return { class: classes, filters: {}, list: collected.list };
    };

    globalThis.__drpy.homeVod = function () {
      var collected = findRule({ url: str(spec.homeUrl || spec.url || ''), page: 1 });
      return { list: collected.list };
    };

    globalThis.__drpy.category = function (id, page) {
      var target = decodeHandle(id);
      var number = Number(page) || 1;
      if (target) activate(target);
      var collected = findRule({ url: target || str(spec.homeUrl || spec.url || ''), page: number });
      var list = collected.list;
      return {
        page: number,
        pagecount: number,
        limit: list.length,
        total: list.length,
        list: list,
      };
    };

    globalThis.__drpy.detail = function (id) {
      var url = decodeHandle(id);
      var items = detailItems(url);
      var poster = null;
      var intro = '';
      var episodes = [];
      for (var i = 0; i < items.length; i++) {
        var item = items[i];
        if (!isObject(item)) continue;
        var type = str(item.col_type);
        if (!poster && type.indexOf('movie_') === 0) {
          poster = item;
          continue;
        }
        if (type.indexOf('text') === 0) {
          if (type === 'text_1' || type === 'rich_text' || type === 'text_center_1') {
            if (!intro) intro = stripTags(item.desc || item.title);
            if (type === 'text_center_1' && str(item.url).indexOf('toast://') === 0) continue;
          }
          if (str(item.url)) episodes.push(item);
          continue;
        }
        if (!intro && item.desc) intro = stripTags(item.desc);
      }
      var plays = [];
      for (var index = 0; index < episodes.length; index++) {
        var episode = episodes[index];
        var name = stripTags(episode.title) || '第' + (index + 1) + '集';
        plays.push(name + '$' + encodeHandle(str(episode.url)));
      }
      var vod = {
        vod_id: str(id),
        vod_name: poster ? stripTags(poster.title) : '',
        vod_pic: poster ? cleanPicture(poster.pic_url || poster.img) : '',
        vod_content: intro,
        vod_play_from: '海阔',
        vod_play_url: plays.join('#'),
      };
      return { list: [vod] };
    };

    globalThis.__drpy.search = function (word, quick, page) {
      var number = Number(page) || 1;
      var source = str(spec.searchFind) || str(spec.find_rule);
      var items = itemsOf(
        runSnippet(source, {
          url: str(spec.search_url || spec.homeUrl || spec.url || ''),
          page: number,
          keyword: str(word),
        })
      );
      var list = [];
      for (var i = 0; i < items.length; i++) {
        if (isVideoItem(items[i])) list.push(toVod(items[i]));
      }
      return {
        page: number,
        pagecount: number,
        limit: list.length,
        total: list.length,
        list: list,
      };
    };

    globalThis.__drpy.play = function (flag, id) {
      var target = decodeHandle(id);
      var url = activate(target);
      if (!url || url === 'hiker://empty') throw new Error('drpy_hiker_play_unresolved');
      if (url.indexOf('toast://') === 0) throw new Error('drpy_hiker_play_unresolved');
      if (!/^https?:\/\//i.test(url)) throw new Error('drpy_hiker_play_unresolved');
      return { parse: 0, url: url, header: {} };
    };
  }

  globalThis.__hiker = { version: 1, install: install };
})();
