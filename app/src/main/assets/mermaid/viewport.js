(function (root) {
  'use strict';
  function clamp(value, min, max) { return Math.min(max, Math.max(min, value)); }
  function fit(width, height, graphWidth, graphHeight, fullscreen) {
    var scale = Math.min(1, width / graphWidth);
    var frameHeight = fullscreen ? height : clamp(graphHeight * scale, 120, 320);
    return {
      scale: scale,
      x: (width - graphWidth * scale) / 2,
      y: Math.max(0, (frameHeight - graphHeight * scale) / 2),
      height: frameHeight
    };
  }
  function zoom(state, factor, x, y) {
    var next = clamp(state.scale * factor, Math.min(0.15, state.scale), 6);
    var ratio = next / state.scale;
    return { scale: next, x: x - (x - state.x) * ratio, y: y - (y - state.y) * ratio, height: state.height };
  }
  function fitAll(width, height, graphWidth, graphHeight) {
    var scale = Math.min(width / graphWidth, height / graphHeight, 1);
    return { scale: scale, x: (width - graphWidth * scale) / 2, y: (height - graphHeight * scale) / 2, height: height };
  }
  function bound(state, width, height, graphWidth, graphHeight) {
    function axis(position, frame, extent) {
      return extent <= frame ? (frame - extent) / 2 : clamp(position, frame - extent, 0);
    }
    state.x = axis(state.x, width, graphWidth * state.scale);
    state.y = axis(state.y, height, graphHeight * state.scale);
    return state;
  }
  var api = { bound: bound, clamp: clamp, fit: fit, fitAll: fitAll, zoom: zoom };
  root.DiagramViewport = api;
  if (typeof module === 'object' && module.exports) module.exports = api;
})(typeof window === 'object' ? window : globalThis);
