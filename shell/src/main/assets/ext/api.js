// The chrome.* functions an extension gets, in its content scripts and in its service worker.
// `wx` = {send(object), config, worker}: Extensions.kt puts it in place before this file.
(function (g, wx) {
  'use strict';
  var v2 = wx.config.manifest.manifest_version === 2;
  var cfg = wx.config, calls = new Map(), next = 1, lastError;
  // Shared by all the apps: what it saves through chrome.storage is one copy in Wrappli, but its own database stays
  // in each app, behind the others' changes (an ad blocker keeps its compiled lists there, read before the storage).
  // So its background starts with each such database empty, and it falls back on the storage.
  if (cfg.shared && (wx.worker || cfg.background) && g.IDBFactory) {
    var idbOpen = IDBFactory.prototype.open, emptied = new Set();
    IDBFactory.prototype.open = function (name) {
      // Asked first, so done first: the engine takes a database's requests in order.
      if (!emptied.has(String(name))) { emptied.add(String(name)); try { this.deleteDatabase(name); } catch (e) { /* a name it refuses anyway */ } }
      return idbOpen.apply(this, arguments);
    };
  }
  var listeners = {};
  function event(name) {
    var l = listeners[name] = listeners[name] || new Set();
    return { addListener: function (f) { l.add(f); }, removeListener: function (f) { l.delete(f); }, hasListener: function (f) { return l.has(f); }, hasListeners: function () { return l.size > 0; } };
  }
  function call(m, a, cb) {
    var p = new Promise(function (ok, no) {
      var rid = next++;
      calls.set(rid, { ok: ok, no: no });
      wx.send({ k: 'call', rid: rid, m: m, a: a });
    });
    if (typeof cb !== 'function') return p;
    p.then(function (v) { cb(v); }, function (e) {
      lastError = { message: String(e && e.message || e) };
      try { cb(); } finally { lastError = undefined; }
    });
  }
  // A value known here already, as a promise or through the callback.
  function now(v, cb) { if (typeof cb === 'function') { Promise.resolve().then(function () { cb(v); }); return; } return Promise.resolve(v); }
  function fn(args) { var f = args[args.length - 1]; return typeof f === 'function' ? f : undefined; }
  function noop() { return now(undefined, fn(arguments)); }
  function fire(name, args) { (listeners[name] || []).forEach(function (f) { try { f.apply(null, args); } catch (e) { console.error(e); } }); }

  // A message for runtime.onMessage: the first answer goes back.
  function deliver(o) {
    return new Promise(function (done) {
      var answered = false, waiting = 0;
      function answer(v) { if (!answered) { answered = true; wx.send({ k: 'reply', rid: o.rid, v: v }); done(); } }
      (listeners['runtime.onMessage'] || []).forEach(function (f) {
        try {
          var r = f(o.data, o.sender, answer);
          if (r === true) waiting++;
          else if (r && typeof r.then === 'function') { waiting++; r.then(answer, function () { answer(); }); }
        } catch (e) { console.error(e); }
      });
      if (!waiting) answer();
      else setTimeout(answer, 240000);
    });
  }
  // From the app (through the page in the middle, for the worker). What it returns keeps the worker awake.
  wx.receive = function (o) {
    if (o.k === 'reply') {
      var c = calls.get(o.rid); calls.delete(o.rid);
      if (c) { if (o.e !== undefined) c.no(new Error(o.e)); else c.ok(o.v); }
    } else if (o.k === 'msg') return deliver(o);
    else if (o.k === 'request') return Promise.resolve(wx.request ? wx.request(o.d) : null).then(function (v) { wx.send({ k: 'reply', rid: o.rid, v: v }); });
    else if (o.k === 'port') {
      if (o.op === 'connect') { if ((listeners['runtime.onConnect'] || new Set()).size) fire('runtime.onConnect', [port(o.pid, o.name, o.sender)]); return; }
      var t = ports.get(o.pid);
      if (t) { if (o.op === 'msg') t.got(o.data); else t.end(o.e); }
      // The engine stopped an idle worker and started it again: it knows nothing of the connection, so the
      // other end hears that it was cut, and connects again as it does in browsers.
      else if (o.op === 'msg') call('port.close', { pid: o.pid });
    }
    else if (o.k === 'press') { if (g.__wxPress) g.__wxPress(o.x, o.y); }
    else if (o.k === 'event') {
      // Large values come as a note of where they are: read only when somebody listens.
      if (!o.large) fire(o.name, o.args || []);
      else if ((listeners[o.name] || new Set()).size) {
        Promise.all(o.large.map(function (b) { return whole(b).then(function (v) { (o.args[0][b.k] = o.args[0][b.k] || {})[b.w] = v; }); }))
          .then(function () { fire(o.name, o.args); }, function () {});
      }
    }
  };

  // A large value of the storage goes to the app, and comes back, in pieces: whole, a few of an ad blocker's
  // lists fill the app's memory. Messages keep their order, so no need to wait for one before the next.
  var PIECE = 262144;
  function pieces(name, id, text) {
    var sent = [], i = 0;
    for (var at = 0; at < text.length;) {
      var end = Math.min(at + PIECE, text.length), c = text.charCodeAt(end - 1);
      // Never between the two halves of one character.
      if (end < text.length && c >= 0xd800 && c < 0xdc00) end--;
      sent.push(call('storage.part', { area: name, id: id, i: i++, text: text.slice(at, end) }));
      at = end;
    }
    return sent;
  }
  async function whole(b) {
    var text = [];
    for (var i = 0; i < b.n; i++) text.push(await call('storage.read', { area: b.area, id: b.id, i: i }));
    return JSON.parse(text.join(''));
  }

  function area(name) {
    var changed = event('storage.' + name);
    return {
      get: function (keys, cb) {
        if (typeof keys === 'function') { cb = keys; keys = null; }
        var defaults = keys && typeof keys === 'object' && !Array.isArray(keys) ? keys : null;
        var want = keys == null ? null : defaults ? Object.keys(defaults) : [].concat(keys);
        var p = call('storage.get', { area: name, keys: want }).then(async function (v) {
          var large = v.__wxLarge || [];
          delete v.__wxLarge;
          for (var i = 0; i < large.length; i++) try { v[large[i].k] = await whole(large[i]); } catch (e) { /* not all of it was saved (a full phone): as if it was not there */ }
          return defaults ? Object.assign({}, defaults, v) : v;
        });
        if (typeof cb !== 'function') return p;
        p.then(function (v) { cb(v); });
      },
      set: function (v, cb) {
        var values = {}, large = [], sent = [];
        Object.keys(v || {}).forEach(function (k) {
          var x = v[k], text = (typeof x === 'string' && x.length > 16384) || (x && typeof x === 'object') ? JSON.stringify(x) : '';
          if (!text || text.length <= 65536) { values[k] = x; return; }
          var id = Array.from(crypto.getRandomValues(new Uint8Array(16)), function (b) { return b.toString(16).padStart(2, '0'); }).join('');
          var p = pieces(name, id, text);
          large.push({ k: k, id: id, n: p.length });
          sent = sent.concat(p);
        });
        var last = call('storage.set', { area: name, values: values, large: large });
        var all = Promise.all(sent.concat(last)).then(function () {});
        if (typeof cb !== 'function') return all;
        all.then(function () { cb(); }, function (e) { lastError = { message: String(e && e.message || e) }; try { cb(); } finally { lastError = undefined; } });
      },
      remove: function (k, cb) { return call('storage.remove', { area: name, keys: [].concat(k) }, cb); },
      clear: function (cb) { return call('storage.clear', { area: name }, cb); },
      getBytesInUse: function (k, cb) { return now(0, typeof k === 'function' ? k : cb); },
      setAccessLevel: noop, onChanged: changed,
      QUOTA_BYTES: 10485760, QUOTA_BYTES_PER_ITEM: 8192, MAX_ITEMS: 512, MAX_WRITE_OPERATIONS_PER_HOUR: 1800, MAX_WRITE_OPERATIONS_PER_MINUTE: 120,
    };
  }
  function message(key, subs) {
    if (key === '@@extension_id') return cfg.id;
    if (key === '@@ui_locale') return cfg.lang.replace('-', '_');
    var m = cfg.messages[String(key).toLowerCase()];
    if (!m) return '';
    var s = subs == null ? [] : [].concat(subs);
    return m.message.replace(/\$(\w+)\$/g, function (all, n) { var p = m.placeholders && m.placeholders[n.toLowerCase()]; return p ? p.content : all; })
      .replace(/\$(\d)/g, function (_, i) { return s[i - 1] == null ? '' : s[i - 1]; }).replace(/\$\$/g, '$');
  }
  // An address pattern (https://*.site.com/*) as a regular expression; null when it is none.
  function pattern(p) {
    if (p === '<all_urls>') return /^(https?|wss?):/;
    var m = /^(\*|[a-z-]+):\/\/([^/]*)(\/.*)$/.exec(p);
    if (!m) return null;
    var esc = function (s) { return s.replace(/[.+?^${}()|[\]\\]/g, '\\$&').replace(/\*/g, '.*'); };
    var host = m[2] === '*' ? '[^/]+' : m[2].indexOf('*.') === 0 ? '([^/]+\\.)?' + esc(m[2].slice(2)) : esc(m[2]);
    return new RegExp('^' + (m[1] === '*' ? '(https?|wss?)' : m[1]) + '://' + host + '(:\\d+)?' + esc(m[3]) + '$');
  }
  function url(p) { return cfg.origin + '/' + String(p || '').replace(/^\//, ''); }
  // A connection (runtime.connect), known by the same id at both ends.
  var ports = new Map();
  function port(pid, name, sender) {
    var m = new Set(), d = new Set(), open = true;
    function on(l) { return { addListener: function (f) { l.add(f); }, removeListener: function (f) { l.delete(f); }, hasListener: function (f) { return l.has(f); }, hasListeners: function () { return l.size > 0; } }; }
    var p = {
      name: name || '', sender: sender, onMessage: on(m), onDisconnect: on(d),
      postMessage: function (v) { if (!open) throw new Error('Attempting to use a disconnected port object'); call('port.post', { pid: pid, data: v }); },
      disconnect: function () { if (!open) return; open = false; ports.delete(pid); call('port.close', { pid: pid }); },
    };
    ports.set(pid, {
      got: function (v) { m.forEach(function (f) { try { f(v, p); } catch (e) { console.error(e); } }); },
      end: function (e) { open = false; ports.delete(pid); lastError = e ? { message: e } : undefined; try { d.forEach(function (f) { f(p); }); } finally { lastError = undefined; } },
    });
    return p;
  }
  function connect(a) {
    var pid = Math.random().toString(36).slice(2) + Date.now().toString(36);
    a.pid = pid;
    var p = port(pid, a.name);
    call('port.open', a);
    return p;
  }

  var chrome = {
    runtime: {
      id: cfg.id, getManifest: function () { return JSON.parse(JSON.stringify(cfg.manifest)); }, getURL: url,
      get lastError() { return lastError; },
      sendMessage: function () {
        var a = [].slice.call(arguments), cb = typeof a[a.length - 1] === 'function' ? a.pop() : undefined;
        // (id, message[, options]) or (message[, options])
        // Another extension: there is none to reach.
        if (a.length > 1 && typeof a[0] === 'string' && /^([a-p]{32}|.+@.+|\{[0-9a-f-]{36}\})$/.test(a[0]) && a[0] !== cfg.id) {
          if (cb) { Promise.resolve().then(function () { lastError = { message: 'Could not establish connection. Receiving end does not exist.' }; try { cb(); } finally { lastError = undefined; } }); return; }
          return Promise.reject(new Error('Could not establish connection. Receiving end does not exist.'));
        }
        var data = a.length > 1 && (typeof a[0] === 'string' && a[0] === cfg.id || a[0] == null) ? a[1] : a[0];
        return call('runtime.sendMessage', { data: data }, cb);
      },
      connect: function (a, b) { var o = typeof a === 'object' && a ? a : b || {}; return connect({ name: o.name || '' }); }, onMessage: event('runtime.onMessage'), onConnect: event('runtime.onConnect'),
      onMessageExternal: event('runtime.onMessageExternal'), onConnectExternal: event('runtime.onConnectExternal'),
      getPlatformInfo: function (cb) { return now({ os: 'android', arch: 'arm64', nacl_arch: 'arm' }, cb); },
      PlatformOs: { ANDROID: 'android', MAC: 'mac', WIN: 'win', LINUX: 'linux' }, OnInstalledReason: { INSTALL: 'install', UPDATE: 'update', CHROME_UPDATE: 'chrome_update' },
    },
    storage: { local: area('local'), sync: area('sync'), session: area('session'), managed: area('managed'), onChanged: event('storage.onChanged') },
    i18n: {
      getMessage: message, getUILanguage: function () { return cfg.lang; },
      getAcceptLanguages: function (cb) { return now([cfg.lang], cb); },
      detectLanguage: function (text, cb) { return call('i18n.detectLanguage', { text: String(text).slice(0, 2000) }, cb); },
    },
    extension: { getURL: url, inIncognitoContext: false, isAllowedFileSchemeAccess: function (cb) { return now(false, cb); }, isAllowedIncognitoAccess: function (cb) { return now(false, cb); } },
  };
  if (wx.worker || wx.page) {
    Object.assign(chrome.runtime, {
      onInstalled: event('runtime.onInstalled'), onStartup: event('runtime.onStartup'), onSuspend: event('runtime.onSuspend'), onUpdateAvailable: event('runtime.onUpdateAvailable'),
      setUninstallURL: noop, openOptionsPage: function (cb) { return call('runtime.openOptions', {}, cb); }, reload: function () { call('runtime.reload', {}); }, requestUpdateCheck: function (cb) { return now({ status: 'no_update' }, cb); },
      getContexts: function (_, cb) { return now([], cb); },
    });
    // The browser's privacy settings: they can be read, and say that no extension may change them here.
    if ([].concat(cfg.manifest.permissions || [], cfg.manifest.optional_permissions || []).indexOf('privacy') >= 0) {
      var setting = function (value) {
        return { get: function (_, cb) { return now({ value: value, levelOfControl: 'not_controllable' }, cb); }, set: noop, clear: noop, onChange: event('privacy.onChange') };
      };
      chrome.privacy = {
        network: { networkPredictionEnabled: setting(true), webRTCIPHandlingPolicy: setting('default') },
        services: {},
        websites: { hyperlinkAuditingEnabled: setting(true), referrersEnabled: setting(true), thirdPartyCookiesAllowed: setting(false), doNotTrackEnabled: setting(false), protectedContentEnabled: setting(true) },
      };
    }
    chrome.tabs = {
      query: function (q, cb) { return call('tabs.query', q || {}, cb); },
      get: function (id, cb) { return call('tabs.get', { id: id }, cb); },
      sendMessage: function (id, data, o, cb) { if (typeof o === 'function') { cb = o; o = null; } return call('tabs.sendMessage', { id: id, data: data, o: o || {} }, cb); },
      create: function (o, cb) { o = o || {}; return call('tabs.create', Object.assign({}, o, { url: o.url ? new URL(o.url, cfg.origin + '/').href : '' }), cb); },
      connect: function (id, o) { o = o || {}; var a = { tab: id, name: o.name || '' }; if (o.frameId != null) a.frameId = o.frameId; return connect(a); },
      getCurrent: function (cb) { return now(undefined, cb); },
      update: function (id, o, cb) { if (typeof id !== 'number') { cb = o; o = id; id = null; } return call('tabs.update', { id: id, o: o || {} }, cb); },
      detectLanguage: function (id, cb) { return call('tabs.detectLanguage', { id: typeof id === 'number' ? id : null }, fn(arguments)); },
      reload: function (id, o, cb) { return call('tabs.reload', { id: typeof id === 'number' ? id : null }, fn(arguments)); },
      remove: noop, TAB_ID_NONE: -1,
      onUpdated: event('tabs.onUpdated'), onRemoved: event('tabs.onRemoved'), onActivated: event('tabs.onActivated'), onCreated: event('tabs.onCreated'), onReplaced: event('tabs.onReplaced'),
    };
    // One window: the app's.
    var win = { id: 1, focused: true, incognito: false, type: 'normal', state: 'normal', alwaysOnTop: false };
    chrome.windows = {
      get: function () { return now(win, fn(arguments)); }, getCurrent: function () { return now(win, fn(arguments)); }, getLastFocused: function () { return now(win, fn(arguments)); },
      getAll: function () { return now([win], fn(arguments)); }, update: function () { return now(win, fn(arguments)); }, remove: noop,
      create: function (o, cb) { return chrome.tabs.create({ url: [].concat(o && o.url || '')[0] }, cb && function () { cb(win); }); },
      onFocusChanged: event('windows.onFocusChanged'), onCreated: event('windows.onCreated'), onRemoved: event('windows.onRemoved'), WINDOW_ID_NONE: -1, WINDOW_ID_CURRENT: -2,
    };
    if (wx.page) g.close = function () { call('window.close', {}); };
    var can = function (n) { return cfg.manifest.permissions && cfg.manifest.permissions.indexOf(n) >= 0; };
    var hosts = (cfg.manifest.host_permissions || []).concat(v2 ? (cfg.manifest.permissions || []).filter(function (p) { return p === '<all_urls>' || p.indexOf('://') > 0; }) : []);
    var action = {
      setIcon: noop, setBadgeText: function (o, cb) { return call('action.setBadge', { text: String(o.text == null ? '' : o.text) }, cb); }, setBadgeBackgroundColor: noop, setBadgeTextColor: noop, setTitle: noop, setPopup: noop, enable: noop, disable: noop,
      getBadgeText: function (_, cb) { return call('action.getBadge', {}, typeof _ === 'function' ? _ : cb); }, getTitle: function (_, cb) { return now('', cb); }, onClicked: event('action.onClicked'),
      show: noop, hide: noop, isShown: function (_, cb) { return now(true, cb); }, isEnabled: function (_, cb) { return now(true, typeof _ === 'function' ? _ : cb); }, getPopup: function (_, cb) { return now('', cb); }, getUserSettings: function (cb) { return now({ isOnToolbar: true }, cb); },
      openPopup: noop, getBadgeBackgroundColor: function (_, cb) { return now([0, 0, 0, 0], cb); },
    };
    // One button, whatever it is called: Manifest V2 has two kinds.
    if (cfg.manifest.action) chrome.action = action;
    if (cfg.manifest.browser_action) chrome.browserAction = action;
    if (cfg.manifest.page_action) chrome.pageAction = action;
    chrome.commands = { getAll: function (cb) { return now([], cb); }, onCommand: event('commands.onCommand') };
    chrome.permissions = {
      contains: function (p, cb) {
        var ok = (p.permissions || []).every(can) && (p.origins || []).every(function (o) { return hosts.indexOf(o) >= 0 || hosts.indexOf('<all_urls>') >= 0; });
        return now(ok, cb);
      },
      getAll: function (cb) { return now({ permissions: cfg.manifest.permissions || [], origins: hosts }, cb); },
      request: function (_, cb) { return now(false, cb); }, remove: function (_, cb) { return now(false, cb); },
      onAdded: event('permissions.onAdded'), onRemoved: event('permissions.onRemoved'),
    };
    if (can('alarms')) chrome.alarms = {
      create: function (n, o, cb) { if (typeof n !== 'string') { cb = o; o = n; n = ''; } return call('alarms.create', { name: n, o: o || {} }, cb); },
      clear: function (n, cb) { if (typeof n === 'function') { cb = n; n = ''; } return call('alarms.clear', { name: n || '' }, cb); },
      clearAll: function (cb) { return call('alarms.clearAll', {}, cb); },
      get: function (n, cb) { return call('alarms.get', { name: typeof n === 'string' ? n : '' }, typeof n === 'function' ? n : cb); },
      getAll: function (cb) { return call('alarms.getAll', {}, cb); },
      onAlarm: event('alarms.onAlarm'),
    };
    if (can('contextMenus') || can('menus')) {
      // The app keeps the items and shows them under the extension's name on a long press. Ids are text
      // there; `key` is the id as the extension gave it.
      var clicked = new Map(), made = 0;
      var itemOf = function (o) {
        var i = {};
        for (var k in o) if (o[k] != null && typeof o[k] !== 'function' && k !== 'id' && k !== 'icons') i[k] = o[k];
        if (o.parentId != null) { i.parentKey = o.parentId; i.parentId = String(o.parentId); }
        return i;
      };
      event('contextMenus.onClicked').addListener(function (info, tab) { var f = clicked.get(String(info.menuItemId)); if (f) f(info, tab); });
      var menus = {
        create: function (o, cb) {
          var key = o.id != null ? o.id : ++made, i = itemOf(o);
          i.key = key; i.id = String(key);
          if (o.onclick) clicked.set(i.id, o.onclick);
          call('menus.create', { o: i }, cb || function () { void chrome.runtime.lastError; });
          return key;
        },
        update: function (id, o, cb) { if (o.onclick) clicked.set(String(id), o.onclick); return call('menus.update', { id: String(id), o: itemOf(o) }, cb); },
        remove: function (id, cb) { clicked.delete(String(id)); return call('menus.remove', { id: String(id) }, cb); },
        removeAll: function (cb) { clicked.clear(); return call('menus.removeAll', {}, cb); },
        refresh: noop, overrideContext: noop, getTargetElement: function () { return null; },
        onClicked: event('contextMenus.onClicked'), onShown: event('menus.onShown'), onHidden: event('menus.onHidden'), ACTION_MENU_TOP_LEVEL_LIMIT: 6,
        ContextType: { ALL: 'all', PAGE: 'page', FRAME: 'frame', SELECTION: 'selection', LINK: 'link', EDITABLE: 'editable', IMAGE: 'image', VIDEO: 'video', AUDIO: 'audio', LAUNCHER: 'launcher', BROWSER_ACTION: 'browser_action', PAGE_ACTION: 'page_action', ACTION: 'action' },
        ItemType: { NORMAL: 'normal', CHECKBOX: 'checkbox', RADIO: 'radio', SEPARATOR: 'separator' },
      };
      chrome.contextMenus = menus;
      if (cfg.firefox) chrome.menus = menus;
    }
    if (can('scripting')) chrome.scripting = {
      executeScript: function (o, cb) {
        var a = { target: o.target || {}, files: o.files, world: o.world };
        if (o.func) a.code = '(' + o.func.toString() + ').apply(null, ' + JSON.stringify(o.args || []) + ')';
        return call('scripting.execute', a, cb);
      },
      insertCSS: function (o, cb) { return call('scripting.css', { target: o.target || {}, css: o.css, files: o.files, on: true }, cb); },
      removeCSS: function (o, cb) { return call('scripting.css', { target: o.target || {}, css: o.css, files: o.files, on: false }, cb); },
      registerContentScripts: function (l, cb) { return call('scripting.register', { scripts: l }, cb); },
      updateContentScripts: function (l, cb) { return call('scripting.register', { scripts: l }, cb); },
      unregisterContentScripts: function (f, cb) { if (typeof f === 'function') { cb = f; f = null; } return call('scripting.unregister', { ids: f && f.ids || null }, cb); },
      getRegisteredContentScripts: function (f, cb) { if (typeof f === 'function') { cb = f; f = null; } return call('scripting.registered', { ids: f && f.ids || null }, cb); }, ExecutionWorld: { MAIN: 'MAIN', ISOLATED: 'ISOLATED' },
    };
    // Rules for requests: taken and not applied yet.
    if (can('declarativeNetRequest') || can('declarativeNetRequestWithHostAccess')) {
      var kept = function (k, d) { return call('storage.get', { area: k === 'session' ? 'dnr-session' : 'dnr', keys: [k] }).then(function (v) { return v[k] || d; }); };
      var keep = function (k, v) { var o = {}; o[k] = v; return call('storage.set', { area: k === 'session' ? 'dnr-session' : 'dnr', values: o }); };
      var rules = function (k) {
        return {
          get: function (f, cb) {
            if (typeof f === 'function') { cb = f; f = null; }
            var p = kept(k, []).then(function (l) { return f && f.ruleIds ? l.filter(function (r) { return f.ruleIds.indexOf(r.id) >= 0; }) : l; });
            return cb ? void p.then(cb) : p;
          },
          update: function (o, cb) {
            var p = kept(k, []).then(function (l) {
              var gone = o.removeRuleIds || [];
              return keep(k, l.filter(function (r) { return gone.indexOf(r.id) < 0; }).concat(o.addRules || []));
            });
            return cb ? void p.then(function () { cb(); }) : p;
          },
        };
      };
      var dyn = rules('dynamic'), ses = rules('session');
      var first = ((cfg.manifest.declarative_net_request || {}).rule_resources || []).filter(function (r) { return r.enabled; }).map(function (r) { return r.id; });
      chrome.declarativeNetRequest = {
        getSessionRules: ses.get, updateSessionRules: ses.update, getDynamicRules: dyn.get, updateDynamicRules: dyn.update,
        getEnabledRulesets: function (cb) { var p = kept('rulesets', first); return cb ? void p.then(cb) : p; },
        updateEnabledRulesets: function (o, cb) {
          var p = kept('rulesets', first).then(function (l) {
            var off = o.disableRulesetIds || [];
            return keep('rulesets', l.filter(function (i) { return off.indexOf(i) < 0; }).concat((o.enableRulesetIds || []).filter(function (i) { return l.indexOf(i) < 0; })));
          });
          return cb ? void p.then(function () { cb(); }) : p;
        },
        isRegexSupported: function (o, cb) {
          var r; try { new RegExp(o.regex); r = { isSupported: true }; } catch (e) { r = { isSupported: false, reason: 'syntaxError' }; }
          return now(r, cb);
        },
        getAvailableStaticRuleCount: function (cb) { return now(300000, cb); }, setExtensionActionOptions: noop,
        MAX_NUMBER_OF_DYNAMIC_RULES: 30000, MAX_NUMBER_OF_SESSION_RULES: 5000, MAX_NUMBER_OF_REGEX_RULES: 1000,
        MAX_NUMBER_OF_ENABLED_STATIC_RULESETS: 50, DYNAMIC_RULESET_ID: '_dynamic', SESSION_RULESET_ID: '_session',
      };
    }
    // Requests: the app asks before each one whether to let it go (Extensions.filter). It sees no headers
    // and no answers, so the listeners for those are taken and never called.
    if (can('webRequest')) {
      var kinds = {};
      ['beacon', 'csp_report', 'font', 'image', 'imageset', 'main_frame', 'media', 'object', 'other', 'ping', 'script', 'stylesheet', 'sub_frame', 'websocket', 'xmlhttprequest'].forEach(function (k) { kinds[k.toUpperCase()] = k; });
      chrome.webRequest = { handlerBehaviorChanged: noop, MAX_HANDLER_BEHAVIOR_CHANGED_CALLS_PER_10_MINUTES: 20, ResourceType: kinds, OnBeforeRequestOptions: { BLOCKING: 'blocking' }, OnBeforeSendHeadersOptions: {}, OnHeadersReceivedOptions: {} };
      var asked = new Map();
      chrome.webRequest.onBeforeRequest = {
        addListener: function (f, filter, extra) {
          var res = (filter && filter.urls || ['<all_urls>']).map(pattern).filter(Boolean);
          asked.set(f, { urls: res, types: filter && filter.types || null, blocking: (extra || []).indexOf('blocking') >= 0 });
          // Its own files are never asked about.
          if (asked.get(f).blocking && res.some(function (r) { return r.test('https://example.com/a'); })) call('webRequest.on', {});
        },
        removeListener: function (f) { asked.delete(f); }, hasListener: function (f) { return asked.has(f); }, hasListeners: function () { return asked.size > 0; },
      };
      wx.request = async function (d) {
        var out = null;
        for (var e of Array.from(asked)) {
          var o = e[1];
          if (o.types && o.types.indexOf(d.type) < 0 || !o.urls.some(function (r) { return r.test(d.url); })) continue;
          var r; try { r = e[0](Object.assign({}, d)); if (o.blocking && r && typeof r.then === 'function') r = await r; } catch (x) { console.error(x); continue; }
          if (!o.blocking || !r) continue;
          if (r.cancel) return { cancel: true };
          if (r.redirectUrl) out = { redirect: String(r.redirectUrl) };
        }
        return out;
      };
      ['onBeforeSendHeaders', 'onSendHeaders', 'onHeadersReceived', 'onAuthRequired', 'onResponseStarted', 'onBeforeRedirect', 'onCompleted', 'onErrorOccurred'].forEach(function (n) { chrome.webRequest[n] = event('webRequest.' + n); });
    }
    if (can('webNavigation')) {
      chrome.webNavigation = { getFrame: function (_, cb) { return now(null, cb); }, getAllFrames: function (_, cb) { return now([], cb); } };
      ['onBeforeNavigate', 'onCommitted', 'onDOMContentLoaded', 'onCompleted', 'onErrorOccurred', 'onCreatedNavigationTarget', 'onReferenceFragmentUpdated', 'onTabReplaced', 'onHistoryStateUpdated'].forEach(function (n) { chrome.webNavigation[n] = event('webNavigation.' + n); });
    }
    if (can('notifications')) chrome.notifications = {
      create: function () { return now('', fn(arguments)); }, update: function () { return now(false, fn(arguments)); }, clear: function () { return now(false, fn(arguments)); }, getAll: function (cb) { return now({}, cb); },
      onClicked: event('notifications.onClicked'), onClosed: event('notifications.onClosed'), onButtonClicked: event('notifications.onButtonClicked'), onShown: event('notifications.onShown'),
    };
    if (v2) {
      // (tabId, {file | code, allFrames, frameId}, callback), the tab left out for the one in front.
      var inTab = function (a, run) {
        a = [].slice.call(a); var cb = typeof a[a.length - 1] === 'function' ? a.pop() : undefined;
        var id = typeof a[0] === 'number' ? a[0] : null, o = (typeof a[0] === 'object' && a[0]) || a[1] || {};
        var p = (id != null ? Promise.resolve(id) : call('tabs.query', {}).then(function (l) { if (!l.length) throw new Error('No tab'); return l[0].id; })).then(function (t) {
          var to = { tabId: t, allFrames: !!o.allFrames }; if (o.frameId != null) { to.frameIds = [o.frameId]; }
          return run(to, o, function (f) { return String(f).replace(cfg.origin, ''); });
        });
        if (!cb) return p;
        p.then(function (v) { cb(v); }, function (e) { lastError = { message: e.message }; try { cb(); } finally { lastError = undefined; } });
      };
      chrome.tabs.executeScript = function () {
        return inTab(arguments, function (to, o, path) {
          return call('scripting.execute', { target: to, files: o.file ? [path(o.file)] : undefined, code: o.code }).then(function (l) { return (l || []).map(function (r) { return r.result; }); });
        });
      };
      chrome.tabs.insertCSS = function () { return inTab(arguments, function (to, o, path) { return call('scripting.css', { target: to, css: o.code, files: o.file ? [path(o.file)] : undefined, on: true }); }); };
      chrome.tabs.removeCSS = function () { return inTab(arguments, function (to, o, path) { return call('scripting.css', { target: to, css: o.code, files: o.file ? [path(o.file)] : undefined, on: false }); }); };
      // Its background page is another page here, out of reach from its windows.
      chrome.extension.getBackgroundPage = function () { return cfg.background ? g : null; };
      chrome.extension.getViews = function () { return [g]; };
      chrome.runtime.getBackgroundPage = function (cb) { return now(chrome.extension.getBackgroundPage(), cb); };
      if (cfg.firefox) chrome.contentScripts = {
        register: function (o) {
          var files = function (l) { return (l || []).filter(function (x) { return x.file; }).map(function (x) { return x.file.replace(cfg.origin, ''); }); };
          var code = (o.js || []).filter(function (x) { return x.code; }).map(function (x) { return x.code; });
          // One for each place, a later one in place of the earlier: such extensions register again at every start.
          var s = JSON.stringify([o.matches, o.excludeMatches, o.allFrames, o.runAt, o.world, !!o.css]), h = 0; for (var i = 0; i < s.length; i++) h = h * 31 + s.charCodeAt(i) | 0;
          var id = 'cs' + h;
          return call('scripting.register', { scripts: [{ id: id, js: files(o.js), code: code, css: files(o.css), matches: o.matches, excludeMatches: o.excludeMatches, allFrames: o.allFrames, runAt: o.runAt, world: o.world }] })
            .then(function () { return { unregister: function () { return call('scripting.unregister', { ids: [id] }); } }; });
        },
      };
    }
    if (cfg.firefox) chrome.runtime.getBrowserInfo = function () { return Promise.resolve({ name: 'Firefox', vendor: 'Mozilla', version: '140.0', buildID: '20250701000000' }); };
    if (can('fontSettings')) chrome.fontSettings = { getFontList: function (cb) { return now([], cb); } };
    // Other sites, as the extension's host permissions let it: the app asks for the address itself.
    var own = g.fetch.bind(g);
    g.fetch = async function (input, init) {
      var r = new Request(input, init);
      if (new URL(r.url).origin === cfg.origin || !/^https?:/.test(r.url)) return own(input, init);
      var headers = {}; r.headers.forEach(function (v, k) { headers[k] = v; });
      var body = null;
      if (r.method !== 'GET' && r.method !== 'HEAD') body = b64(new Uint8Array(await r.arrayBuffer()));
      var a = await call('fetch', { url: r.url, method: r.method, headers: headers, body: body }).catch(function (e) { throw new TypeError('Failed to fetch: ' + e.message); });
      // What was answered is read as it comes, from an address of the extension's own: no limit on its size.
      var none = [101, 204, 205, 304].indexOf(a.status) >= 0;
      var res = new Response(none ? null : (await own(cfg.origin + '/__wx/body/' + a.body)).body, { status: a.status, headers: a.headers });
      Object.defineProperty(res, 'url', { value: a.url });
      return res;
    };
  }
  // A content script often runs a file of its extension in the page's own world, with a <script src>.
  // Browsers let an extension past the site's Content-Security-Policy; here the app runs the file
  // in the page instead, and the element only gets its "load" event.
  if (!wx.worker && !wx.page && g.Node) {
    var taken = function (n) { return n && n.nodeName === 'SCRIPT' && String(n.src).indexOf(cfg.origin + '/') === 0; };
    var run = function (s) {
      var path = new URL(s.src).pathname;
      s.removeAttribute('src'); s.type = 'application/x-done';
      call('inject', { path: path }).then(function () { s.dispatchEvent(new Event('load')); }, function () { s.dispatchEvent(new Event('error')); });
    };
    ['appendChild', 'insertBefore', 'replaceChild'].forEach(function (k) {
      var was = Node.prototype[k];
      Node.prototype[k] = function (n) { if (taken(n)) run(n); return was.apply(this, arguments); };
    });
    [Element, Document, DocumentFragment].forEach(function (C) {
      ['append', 'prepend', 'before', 'after', 'replaceWith'].forEach(function (k) {
        var was = C.prototype[k];
        if (was) C.prototype[k] = function () { [].forEach.call(arguments, function (n) { if (taken(n)) run(n); }); return was.apply(this, arguments); };
      });
    });
  }
  // Firefox gives scripts these to hand objects to the page; here the two worlds share none, and the copy stays in this one.
  if (cfg.firefox && !wx.worker && !wx.page) {
    if (!g.cloneInto) g.cloneInto = function (o) { return o; };
    if (!g.exportFunction) g.exportFunction = function (f, to, o) { if (to && o && o.defineAs) to[o.defineAs] = f; return f; };
  }
  if (!wx.worker && !wx.page && g.Element && Element.prototype.attachShadow) {
    // Chrome's style sheets from insertCSS reach into every shadow root; adopted by the document they
    // do not. uBlock's element picker puts its frame in a closed root of its own and sizes it with such
    // a sheet: without it the frame stayed small and hidden, and taps went to the page. So the roots
    // made in this world are kept, and take the sheets (Extensions "scripting.css") as the document does.
    var roots = g.__wxRoots = g.__wxRoots || [];
    var attach = Element.prototype.attachShadow;
    Element.prototype.attachShadow = function () {
      var r = attach.apply(this, arguments);
      roots.push(new WeakRef(r));
      if (g.__wxCss) try { r.adoptedStyleSheets = r.adoptedStyleSheets.concat(Array.from(g.__wxCss.values())); } catch (e) {}
      return r;
    };
  }
  if (!wx.worker && !wx.page && g.document && !g.__wxRefused) {
    // A frame of this extension refused by the site's Content-Security-Policy: the app lets it in from then on.
    g.__wxRefused = true;
    document.addEventListener('securitypolicyviolation', function (e) {
      if (String(e.blockedURI || '').indexOf(cfg.origin || '\u0000') === 0 && /frame|child|default/.test(e.effectiveDirective || ''))
        call('frames.refused', { page: location.href });
    }, true);
  }
  if (!wx.worker && !wx.page && g.EventTarget && g.document && !g.__wxPress) {
    // On a computer the menu comes with a right click, whose mousedown tells where it was; a long press on a
    // phone makes none (the app takes it for its own menu). uBlock's "Block element" takes the place from that
    // mousedown, and without it looked for the link by its address, found none and closed at once (rotter.net,
    // 2026-12-20). So when an item of the long-press menu is chosen, the app tells where the finger was, and
    // this world's mousedown listeners on the document and the window hear it as a right click. The page's own
    // listeners hear nothing. Once a world: this file runs for each script of an extension.
    var downs = [];
    var addListener = EventTarget.prototype.addEventListener, removeListener = EventTarget.prototype.removeEventListener;
    EventTarget.prototype.addEventListener = function (type, fn) {
      if (type === 'mousedown' && fn && (this === document || this === g)) downs.push([this, fn]);
      return addListener.apply(this, arguments);
    };
    EventTarget.prototype.removeEventListener = function (type, fn) {
      if (type === 'mousedown') downs = downs.filter(function (d) { return d[0] !== this || d[1] !== fn; }, this);
      return removeListener.apply(this, arguments);
    };
    g.__wxPress = function (x, y) {
      var t = document.elementFromPoint(x, y) || document.documentElement;
      var ev = { type: 'mousedown', isTrusted: true, clientX: x, clientY: y, pageX: x + scrollX, pageY: y + scrollY, screenX: x, screenY: y,
        button: 2, buttons: 2, target: t, currentTarget: null, composedPath: function () { var p = [], n = t; while (n) { p.push(n); n = n.parentNode || n.host; } return p.concat(g); },
        preventDefault: function () {}, stopPropagation: function () {}, stopImmediatePropagation: function () {} };
      downs.slice().forEach(function (d) {
        ev.currentTarget = d[0];
        try { typeof d[1] === 'function' ? d[1].call(d[0], ev) : d[1].handleEvent(ev); } catch (e) { console.warn(e); }
      });
    };
  }
  if (!wx.worker && !wx.page && g.Node) {
    // The same exemption for HTML: a site that takes only Trusted Types would refuse every string an
    // extension's script writes. Only in this world: the page's own scripts stay under the site's rule.
    var policy = null;
    try { policy = g.trustedTypes && trustedTypes.createPolicy('wrappli-' + cfg.id, { createHTML: function (s) { return s; } }); } catch (e) { console.warn(e); }
    if (policy) {
      var html = function (v) { return typeof v === 'string' ? policy.createHTML(v) : v == null ? v : v instanceof TrustedHTML ? v : policy.createHTML(String(v)); };
      [[Element, 'innerHTML'], [Element, 'outerHTML'], [ShadowRoot, 'innerHTML'], [HTMLIFrameElement, 'srcdoc']].forEach(function (p) {
        var d = Object.getOwnPropertyDescriptor(p[0].prototype, p[1]);
        if (d && d.set) Object.defineProperty(p[0].prototype, p[1], Object.assign({}, d, { set: function (v) { d.set.call(this, html(v)); } }));
      });
      [[Element, 'insertAdjacentHTML', 1], [DOMParser, 'parseFromString', 0], [Range, 'createContextualFragment', 0], [Document, 'write', 0]].forEach(function (p) {
        var was = p[0].prototype[p[1]];
        p[0].prototype[p[1]] = function () { var a = [].slice.call(arguments); a[p[2]] = html(a[p[2]]); return was.apply(this, a); };
      });
    }
    // A picture of the extension that the site's policy refused: shown from its bytes instead.
    document.addEventListener('error', function (e) {
      var i = e.target;
      if (!i || i.nodeName !== 'IMG' || String(i.src).indexOf(cfg.origin + '/') !== 0) return;
      call('file', { path: new URL(i.src).pathname, seen: true }).then(function (f) { i.src = 'data:' + f.type + ';base64,' + f.body; }, function () {});
    }, true);
    // And its own files by fetch().
    var pageFetch = g.fetch.bind(g);
    g.fetch = function (input, init) {
      var u = typeof input === 'string' ? input : input && (input.url || String(input));
      if (String(u).indexOf(cfg.origin + '/') !== 0) return pageFetch(input, init);
      return call('file', { path: new URL(u).pathname }).then(function (f) {
        return new Response(Uint8Array.from(atob(f.body), function (c) { return c.charCodeAt(0); }), { headers: { 'content-type': f.type } });
      }, function () { throw new TypeError('Failed to fetch'); });
    };
  }
  function b64(u) { var s = ''; for (var i = 0; i < u.length; i += 8192) s += String.fromCharCode.apply(null, u.subarray(i, i + 8192)); return btoa(s); }
  // In a page's own world the engine may have one already that can only be written over.
  function put(name, v) { try { Object.defineProperty(g, name, { value: v, configurable: true, writable: true }); } catch (e) { g[name] = v; } }
  put('chrome', chrome);
  // Firefox's extensions call it browser; Chrome's take its absence to mean Chrome.
  put('browser', cfg.firefox ? chrome : undefined);
})(globalThis, __wxSetup);
