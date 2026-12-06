/*
 * KhodroYar optional route map (6.4.0). Free and key-less: MapLibre GL JS renders OpenFreeMap tiles
 * (OpenStreetMap data). Runs only inside the app's sandboxed WebView: no JavaScript bridge, no file access.
 * The app starts it with khodroyarStart(configJson) and reads khodroyarState() — nothing else.
 *
 * Routes are drawn as a dashed straight line between their fixed ends, coloured by the app's own last check.
 * It is NOT the road geometry and there is no live traffic layer here; the legend under the map says so.
 */
(function () {
  'use strict';
  var TILES = 'https://tiles.openfreemap.org';
  var ORIGIN = 'https://appassets.androidplatform.net';
  var COLORS = { SMOOTH: '#2E7D32', MODERATE: '#E68A00', HEAVY: '#C62828', UNKNOWN: '#607D8B' };
  var state = { phase: 'loading', error: '', status: 0, tiles: 'unknown', rtl: 'unknown', pick: null };
  var map = null;
  var started = false;

  window.khodroyarState = function () { return JSON.stringify(state); };

  function fail(error, status) {
    state.phase = 'error'; state.error = error; if (status) state.status = status;
  }

  /** Persian names first ("name:fa", then the local "name", Persian in Iran); the stock styles show "Latin + local". */
  function localNames(style) {
    (style.layers || []).forEach(function (layer) {
      var layout = layer.layout;
      if (!layout || layout['text-field'] === undefined) return;
      var field = JSON.stringify(layout['text-field']);
      if (field.indexOf('name') === -1) return; // keep road numbers ("ref")
      layout['text-field'] = ['coalesce', ['get', 'name:fa'], ['get', 'name'], ['get', 'name:latin'], ''];
    });
    return style;
  }

  function point(lat, lng, role, color) {
    return { type: 'Feature', properties: { role: role, color: color }, geometry: { type: 'Point', coordinates: [lng, lat] } };
  }

  function routeData(cfg) {
    var lines = [], ends = [];
    (cfg.routes || []).forEach(function (r) {
      var color = COLORS[r.level] || COLORS.UNKNOWN;
      lines.push({ type: 'Feature', properties: { id: r.id, title: r.title, color: color },
        geometry: { type: 'LineString', coordinates: [[r.o[1], r.o[0]], [r.d[1], r.d[0]]] } });
      ends.push(point(r.o[0], r.o[1], 'o', color));
      ends.push(point(r.d[0], r.d[1], 'd', color));
    });
    return { lines: { type: 'FeatureCollection', features: lines }, ends: { type: 'FeatureCollection', features: ends } };
  }

  function pickData(cfg) {
    var features = [];
    if (cfg.other) features.push(point(cfg.other[0], cfg.other[1], 'other', '#607D8B'));
    if (state.pick) features.push(point(state.pick.lat, state.pick.lng, 'pick', '#1565C0'));
    return { type: 'FeatureCollection', features: features };
  }

  function fit(cfg) {
    var pts = [];
    (cfg.routes || []).forEach(function (r) { pts.push([r.o[1], r.o[0]]); pts.push([r.d[1], r.d[0]]); });
    if (cfg.pick) pts.push([cfg.pick[1], cfg.pick[0]]);
    if (cfg.other) pts.push([cfg.other[1], cfg.other[0]]);
    if (pts.length === 0) return;
    if (pts.length === 1) { map.jumpTo({ center: pts[0], zoom: 14 }); return; }
    var b = new maplibregl.LngLatBounds(pts[0], pts[0]);
    pts.forEach(function (p) { b.extend(p); });
    map.fitBounds(b, { padding: 56, maxZoom: 14, duration: 0 });
  }

  function addLayers(cfg) {
    var data = routeData(cfg);
    map.addSource('kr-routes', { type: 'geojson', data: data.lines });
    map.addSource('kr-ends', { type: 'geojson', data: data.ends });
    map.addLayer({ id: 'kr-route-casing', type: 'line', source: 'kr-routes',
      layout: { 'line-cap': 'round' }, paint: { 'line-color': '#FFFFFF', 'line-width': 8, 'line-opacity': 0.85 } });
    map.addLayer({ id: 'kr-route', type: 'line', source: 'kr-routes',
      layout: { 'line-cap': 'round' }, paint: { 'line-color': ['get', 'color'], 'line-width': 4.5, 'line-dasharray': [2, 1.4] } });
    map.addLayer({ id: 'kr-ends', type: 'circle', source: 'kr-ends', paint: {
      'circle-radius': 7, 'circle-stroke-width': 3, 'circle-stroke-color': ['get', 'color'],
      'circle-color': ['case', ['==', ['get', 'role'], 'o'], '#FFFFFF', ['get', 'color']] } });
    map.addLayer({ id: 'kr-route-label', type: 'symbol', source: 'kr-routes', layout: {
      'symbol-placement': 'line-center', 'text-field': ['get', 'title'], 'text-font': ['Noto Sans Regular'],
      'text-size': 13, 'text-keep-upright': true }, paint: {
      'text-color': '#1B1B1B', 'text-halo-color': '#FFFFFF', 'text-halo-width': 2 } });
    if (cfg.mode === 'pick') {
      map.addSource('kr-pick', { type: 'geojson', data: pickData(cfg) });
      map.addLayer({ id: 'kr-pick', type: 'circle', source: 'kr-pick', paint: {
        'circle-radius': ['case', ['==', ['get', 'role'], 'pick'], 10, 7],
        'circle-color': ['get', 'color'], 'circle-stroke-color': '#FFFFFF', 'circle-stroke-width': 3 } });
      map.on('click', function (e) {
        state.pick = { lat: e.lngLat.lat, lng: e.lngLat.lng };
        map.getSource('kr-pick').setData(pickData(cfg));
      });
    }
  }

  function create(cfg, style) {
    try {
      map = new maplibregl.Map({
        container: 'map', style: localNames(style), center: [51.66, 32.65], zoom: 10,
        attributionControl: { compact: false }, dragRotate: false, pitchWithRotate: false, maxPitch: 0
      });
    } catch (e) {
      fail(/webgl|gpu/i.test(String(e && (e.name + ' ' + e.message))) ? 'webgl' : 'init');
      return;
    }
    if (map.touchZoomRotate) map.touchZoomRotate.disableRotation();
    state.phase = 'started';
    map.on('load', function () {
      try { addLayers(cfg); fit(cfg); } catch (e) { state.error = 'layers'; }
      state.phase = 'ready';
    });
    map.on('sourcedata', function (e) {
      if (e && e.sourceId === 'openmaptiles' && e.tile) state.tiles = 'loaded';
    });
    map.on('error', function (e) {
      var err = e && e.error;
      var code = (err && (err.status || (err.response && err.response.status))) || 0;
      if (code) state.status = code;
      if (/webgl/i.test(String(err && err.message))) { fail('webgl'); return; }
      if (state.tiles !== 'loaded') state.tiles = 'error';
    });
  }

  window.khodroyarStart = function (json) {
    if (started) return;
    started = true;
    var cfg;
    try { cfg = JSON.parse(json); } catch (e) { fail('config'); return; }
    if (typeof maplibregl === 'undefined' || typeof maplibregl.Map !== 'function') { fail('kit'); return; }
    if (typeof DecompressionStream === 'undefined') { fail('webview'); return; }
    if (cfg.pick) state.pick = { lat: cfg.pick[0], lng: cfg.pick[1] };
    try {
      var rtl = maplibregl.setRTLTextPlugin(ORIGIN + '/runtime/mapbox-gl-rtl-text.js', false);
      if (rtl && rtl.then) rtl.then(function () { state.rtl = 'loaded'; }, function () { state.rtl = 'error'; });
    } catch (e) { state.rtl = 'error'; }
    var styleUrl = TILES + '/styles/' + (cfg.dark ? 'dark' : 'positron');
    fetch(styleUrl, { credentials: 'omit' }).then(function (res) {
      if (!res.ok) { fail('style', res.status); return null; }
      return res.json();
    }).then(function (style) {
      if (style) create(cfg, style);
    }, function () { fail('network'); });
  };
})();
