package com.mamba.picme.features.chat.mcp

class PhotoMapHtml(
    private val leafletJs: String,
    private val leafletCss: String,
    private val title: String = "Photo map",
    private val unlocatedText: String = "",
    private val fullscreenText: String = "Fullscreen",
    private val retryText: String = "Retry",
) {
    fun render(): String = TEMPLATE
        .replace("__LEAFLET_CSS__", leafletCss)
        .replace("__LEAFLET_JS__", leafletJs)
        .replace("__TITLE__", title.htmlEscape())
        .replace("__UNLOCATED__", unlocatedText.htmlEscape())
        .replace("__FULLSCREEN__", fullscreenText.htmlEscape())
        .replace("__RETRY__", retryText.htmlEscape())
}

private fun String.htmlEscape(): String = buildString {
    this@htmlEscape.forEach { char ->
        when (char) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(char)
        }
    }
}

private const val TEMPLATE = """<!DOCTYPE html>
<html>
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width,initial-scale=1">
  <style>__LEAFLET_CSS__</style>
  <style>
    html,body,#map{margin:0;padding:0;width:100%;height:100%;background:#f5f7f8;font-family:sans-serif}
    .photo-map-bar{position:absolute;z-index:1000;top:12px;left:12px;right:12px;display:flex;align-items:center;gap:8px;pointer-events:none}
    .photo-map-title,.photo-map-unlocated,.photo-map-fullscreen{background:rgba(255,255,255,.94);border-radius:18px;padding:8px 12px;box-shadow:0 2px 8px rgba(0,0,0,.16);font-size:14px;color:#263238}
    .photo-map-title{font-weight:600}
    .photo-map-unlocated:empty{display:none}
    .photo-map-fullscreen{margin-left:auto;pointer-events:auto;border:0;cursor:pointer}
    .photo-map-reload{display:none;position:absolute;z-index:1000;left:12px;bottom:32px;background:rgba(255,255,255,.96);border:0;border-radius:18px;padding:8px 12px;box-shadow:0 2px 8px rgba(0,0,0,.16);font-size:14px;color:#263238;cursor:pointer}
    .photo-region{display:flex;align-items:center;justify-content:center;width:34px;height:34px;border-radius:50%;background:#1976d2;color:white;border:2px solid white;box-shadow:0 1px 6px rgba(0,0,0,.35);font-weight:700}
  </style>
</head>
<body>
  <div id="map"></div>
  <div class="photo-map-bar">
    <span class="photo-map-title">__TITLE__</span>
    <span id="unlocated" class="photo-map-unlocated">__UNLOCATED__</span>
    <button id="fullscreen" class="photo-map-fullscreen" type="button">__FULLSCREEN__</button>
  </div>
  <button id="reload" class="photo-map-reload" type="button">__RETRY__</button>
  <script>__LEAFLET_JS__</script>
  <script>
  (function () {
    var nextId = 1;
    var map = null;
    var tileLayer = null;
    function rpc(method, params) {
      window.parent.postMessage({jsonrpc: '2.0', id: nextId++, method: method, params: params || {}}, 'https://mcp-app-host.invalid');
    }
    function render(result) {
      var data = result.structuredContent || {};
      var regions = data.regions || [];
      if (map) map.remove();
      map = L.map('map', {zoomControl: true, attributionControl: true}).setView([20, 0], 2);
      document.getElementById('reload').style.display = 'none';
      tileLayer = L.tileLayer('https://tile.openstreetmap.de/{z}/{x}/{y}.png', {
        maxZoom: 19,
        detectRetina: true,
        attribution: '&copy; OpenStreetMap contributors'
      });
      tileLayer.on('tileerror', function () {
        document.getElementById('reload').style.display = 'block';
      });
      tileLayer.addTo(map);
      var bounds = [];
      regions.forEach(function (region) {
        var marker = L.marker([region.centerLat, region.centerLng], {
          icon: L.divIcon({className: 'photo-region', html: String((region.mediaIds || []).length)})
        }).addTo(map);
        marker.on('click', function () {
          rpc('ui/open-link', {url: 'https://gallery.polang.invalid/regions/' + region.id});
        });
        bounds.push([region.centerLat, region.centerLng]);
      });
      if (bounds.length) map.fitBounds(bounds, {padding: [36, 36], maxZoom: 12});
    }
    window.addEventListener('message', function (event) {
      if (event.source !== window.parent || event.origin !== 'https://mcp-app-host.invalid') return;
      var message = event.data;
      if (message && message.method === 'ui/notifications/tool-result') render(message.params || {});
    });
    document.getElementById('fullscreen').addEventListener('click', function () {
      rpc('ui/request-display-mode', {mode: 'fullscreen'});
    });
    document.getElementById('reload').addEventListener('click', function () {
      document.getElementById('reload').style.display = 'none';
      if (tileLayer) tileLayer.redraw();
    });
    rpc('ui/initialize', {appCapabilities: {availableDisplayModes: ['inline', 'fullscreen']}});
    rpc('ui/notifications/initialized');
  })();
  </script>
</body>
</html>"""
