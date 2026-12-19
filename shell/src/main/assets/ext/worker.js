// Before the extension's own service worker code: messages from the app, through the page in the middle.
self.__wxSetup = (function () {
  var wx = { worker: true, config: __wxConfig, receive: null }, out = [];
  async function page() {
    var all = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    return all.find(function (c) { return new URL(c.url).pathname === '/__wx/relay.html'; });
  }
  wx.send = function (o) { var t = JSON.stringify(o); page().then(function (c) { if (c) c.postMessage(t); }); };
  self.addEventListener('install', function () { self.skipWaiting(); });
  self.addEventListener('activate', function (e) { e.waitUntil(self.clients.claim()); });
  self.addEventListener('message', function (e) {
    if (typeof e.data !== 'string') return;
    var p = wx.receive(JSON.parse(e.data));
    if (p) e.waitUntil(p);
  });
  ['error', 'unhandledrejection'].forEach(function (t) {
    self.addEventListener(t, function (e) { wx.send({ k: 'log', t: t + ': ' + String(e.message || e.reason && (e.reason.stack || e.reason)) }); });
  });
  return wx;
})();
