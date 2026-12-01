(function (root) {
  'use strict';
  function clamp(value, min, max) { return Math.min(max, Math.max(min, value)); }
  function fit(width, height, graphWidth, graphHeight, fullscreen) {
    var scale = fullscreen ? clamp(width / graphWidth, 0.15, 1) : Math.max(0.5, Math.min(1, width / graphWidth));
    return {
      scale: scale,
      x: (width - graphWidth * scale) / 2,
      y: 0,
      height: fullscreen ? height : clamp(graphHeight * scale, 120, 320)
    };
  }
  function zoom(state, factor, x, y) {
    var next = clamp(state.scale * factor, Math.min(0.15, state.scale), 6);
    var ratio = next / state.scale;
    return { scale: next, x: x - (x - state.x) * ratio, y: y - (y - state.y) * ratio, height: state.height };
  }
  function fitAll(width, height, graphWidth, graphHeight) {
    var scale = Math.min(width / graphWidth, height / graphHeight, 1);
    return { scale: scale, x: (width - graphWidth * scale) / 2, y: 0, height: height };
  }
  var api = { clamp: clamp, fit: fit, fitAll: fitAll, zoom: zoom };
  root.DiagramViewport = api;
  if (typeof module === 'object' && module.exports) module.exports = api;
})(typeof window === 'object' ? window : globalThis);
