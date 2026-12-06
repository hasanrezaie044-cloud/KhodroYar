/*
 * KhodroYar optional traffic map (6.3.0). Runs only inside the app's sandboxed WebView: no JavaScript bridge,
 * no file access. The app starts it with khodroyarStart(key, dark) and reads khodroyarState() — nothing else.
 * The traffic layer comes from Neshan's own style; nothing is drawn or simulated here.
 */
(function () {
  'use strict';
  var state = { phase: 'loading', error: '', status: 0, trafficLayer: 'unknown', trafficTiles: 'unknown' };
  var map = null;

  window.khodroyarState = function () { return JSON.stringify(state); };

  function httpStatus(err) {
    if (!err) return 0;
    return err.status || (err.response && err.response.status) || 0;
  }

  window.khodroyarStart = function (key, dark) {
    if (map !== null || state.phase !== 'loading') return;
    if (typeof maplibregl === 'undefined' || typeof maplibregl.Map !== 'function') {
      state.phase = 'error'; state.error = 'kit'; return;
    }
    if (typeof DecompressionStream === 'undefined') { state.phase = 'error'; state.error = 'webview'; return; }
    try {
      map = new maplibregl.Map({
        container: 'map',
        style: 'https://static.neshan.org/sdk/maplibre/styles/' + (dark ? 'dark' : 'light') + '.json',
        center: [51.66, 32.62],
        zoom: 10.5,
        apiKey: key
      });
    } catch (e) {
      state.phase = 'error';
      state.error = (e && (e.name === 'GPUInitializationError' || /webgl/i.test(String(e.message)))) ? 'webgl' : 'init';
      return;
    }
    state.phase = 'started';
    map.on('load', function () {
      state.phase = 'ready';
      var style = map.getStyle();
      var layers = (style && style.layers) || [];
      state.trafficLayer = layers.some(function (l) { return l.id === 'iran_traffic' || l.source === 'traffic'; }) ? 'present' : 'absent';
    });
    map.on('sourcedata', function (e) {
      if (e && e.sourceId === 'traffic' && e.isSourceLoaded) state.trafficTiles = 'loaded';
    });
    map.on('error', function (e) {
      var err = e && e.error;
      if (err && err.name === 'GPUInitializationError') { state.phase = 'error'; state.error = 'webgl'; return; }
      var code = httpStatus(err);
      if (code) state.status = code;
      if (e && e.sourceId === 'traffic') state.trafficTiles = 'error';
      if (state.phase !== 'ready') state.error = code ? 'http' : (state.error || 'load');
    });
  };
})();
