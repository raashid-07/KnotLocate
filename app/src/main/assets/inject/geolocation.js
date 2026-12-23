// Injected at document start into every frame of every page (WebViewCompat.addDocumentStartJavaScript).
// Replaces navigator.geolocation with stubs that only talk to the native app. The native side reads the
// real location, protects it, and replies with the protected position: the real one never enters the page.
// Adapted from the extension's js/content/main-world.js.
//
// Android does not run document-start scripts inside the initial about:blank document of a script-created
// iframe, so the stubs are also applied to child windows the moment the page first reaches them
// (iframe.contentWindow / contentDocument / window.open). Anything that still slips through falls back to the
// WebView's own geolocation, which the app always denies.
(function () {
  if (!navigator.geolocation) return;

  var bridge = window.__lgBridge;
  var pending = {};
  var nextCall = 1;

  function ensureBridge() {
    if (!bridge) bridge = window.__lgBridge;
    if (bridge && !bridge.__lgReady) {
      try {
        bridge.onmessage = function (event) {
          var msg;
          try {
            msg = JSON.parse(event.data);
          } catch (e) {
            return;
          }
          var cb = pending[msg.id];
          if (!cb) return;
          delete pending[msg.id];
          cb(msg);
        };
        bridge.__lgReady = true;
      } catch (e) {}
    }
    return bridge;
  }

  function makeError(code, message) {
    return {
      code: code,
      message: message,
      PERMISSION_DENIED: 1,
      POSITION_UNAVAILABLE: 2,
      TIMEOUT: 3,
    };
  }

  // Fails closed: without the native bridge no location is ever returned.
  function request(callback, type) {
    var b = ensureBridge();
    if (!b) {
      callback({ success: false, state: 'denied', position: makeError(2, 'KNOTLOCATE bridge unavailable') });
      return;
    }
    var id = nextCall++;
    pending[id] = callback;
    var message = { id: id };
    if (type) message.type = type;
    b.postMessage(JSON.stringify(message));
  }

  // navigator.permissions.query({name: 'geolocation'}): sites such as Google Search check this first and only ask
  // for a location when it is not 'denied'. The WebView's own answer is always 'denied' (it never gets location),
  // so answer from KNOTLOCATE instead: 'granted' when the site may use it, 'prompt' when it will be asked.
  function makePermissionStatus(win, state) {
    var status = new win.EventTarget();
    Object.defineProperties(status, {
      state: { value: state, enumerable: true },
      name: { value: 'geolocation', enumerable: true },
      onchange: { value: null, writable: true, enumerable: true },
    });
    return status;
  }

  function patchPermissions(win, frame) {
    try {
      var proto = win.Permissions && win.Permissions.prototype;
      // A frame may have been handed the page's version already, so it is replaced there too.
      if (!proto || typeof proto.query !== 'function' || (!frame && proto.query.__lg)) return;
      var original = proto.query;
      var wrapped = function (descriptor) {
        if (descriptor && descriptor.name === 'geolocation') {
          return new win.Promise(function (resolve) {
            if (frame) {
              resolve(makePermissionStatus(win, 'denied'));
              return;
            }
            request(function (res) {
              resolve(makePermissionStatus(win, res.state || 'denied'));
            }, 'permission');
          });
        }
        return original.apply(this, arguments);
      };
      wrapped.__lg = true;
      Object.defineProperty(proto, 'query', { value: wrapped, configurable: true, writable: true, enumerable: false });
    } catch (e) {}
  }

  function protectedGetCurrentPosition(success, error) {
    request(function (res) {
      var cb = res.success ? success : error;
      if (typeof cb === 'function') cb(res.position);
    });
  }

  var schedule = window.setTimeout.bind(window);
  var cancelSchedule = window.clearTimeout.bind(window);
  var handlers = {};
  var nextHandler = 1;

  function requestWatchPosition(handler, success, error) {
    if (!(handler in handlers)) return;
    request(function (res) {
      if (!(handler in handlers)) return;
      handlers[handler].timer = schedule(function () {
        requestWatchPosition(handler, success, error);
      }, 1000);
      var cb = res.success ? success : error;
      if (typeof cb === 'function') cb(res.position);
    });
  }

  function protectedWatchPosition(success, error) {
    var handler = nextHandler++;
    handlers[handler] = { timer: null };
    requestWatchPosition(handler, success, error);
    return handler;
  }

  function protectedClearWatch(handler) {
    if (!(handler in handlers)) return;
    var timer = handlers[handler].timer;
    delete handlers[handler];
    if (timer != null) cancelSchedule(timer);
  }

  var methods = {
    getCurrentPosition: protectedGetCurrentPosition,
    watchPosition: protectedWatchPosition,
    clearWatch: protectedClearWatch,
  };

  // Embedded frames get no location. A frame on the page's own site can be handed this script's objects, so the
  // refusal has to be here as well as in the app, which only sees which window the message came from.
  function refuse(error) {
    schedule(function () {
      if (typeof error === 'function') error(makeError(1, 'User denied Geolocation'));
    }, 0);
  }

  var refused = {
    getCurrentPosition: function (success, error) {
      refuse(error);
    },
    watchPosition: function (success, error) {
      refuse(error);
      return 0;
    },
    clearWatch: function () {},
  };
  refused.getCurrentPosition.__lgRefused = true;

  function isFrame(win) {
    try {
      return win !== win.top;
    } catch (e) {
      return true;
    }
  }

  var fnToString = Function.prototype.toString;
  function isNative(fn) {
    try {
      return /\[native code\]/.test(fnToString.call(fn));
    } catch (e) {
      return false;
    }
  }

  // Replace the geolocation methods of a window (the page's own, or a same-origin child's).
  // Windows that already carry a stub (injected by their own copy of this script) are left alone.
  function protectWindow(win) {
    if (!win) return;
    try {
      var geo = win.navigator && win.navigator.geolocation;
      if (!geo) return;
      var proto = Object.getPrototypeOf(geo);
      var frame = isFrame(win);
      if (frame) {
        if (geo.getCurrentPosition.__lgRefused) return;
      } else if (!isNative(proto.getCurrentPosition) && !isNative(geo.getCurrentPosition)) {
        return;
      }
      var use = frame ? refused : methods;
      Object.keys(use).forEach(function (name) {
        var descriptor = { value: use[name], configurable: true, writable: true };
        Object.defineProperty(proto, name, descriptor);
        Object.defineProperty(geo, name, descriptor);
      });
      patchPermissions(win, frame);
      hookChildWindows(win);
    } catch (e) {
      // cross-origin child: not reachable from here, and its own injected script applies
    }
  }

  // Protect every iframe inside a node (or the node itself) right now.
  function protectFrames(root) {
    try {
      if (!root || (root.nodeType !== 1 && root.nodeType !== 9 && root.nodeType !== 11)) return;
      var list = [];
      if (root.nodeName === 'IFRAME') list.push(root);
      if (root.querySelectorAll) {
        var found = root.querySelectorAll('iframe');
        for (var i = 0; i < found.length; i++) list.push(found[i]);
      }
      list.forEach(function (frame) {
        try {
          protectWindow(frame.contentWindow);
        } catch (e) {}
      });
    } catch (e) {}
  }

  // Insertion APIs: patch the new iframe synchronously, before page code can reach it through
  // window.frames[i], window[i] or frames['name'], which cannot be hooked directly.
  function hookInsertions(win) {
    function wrapMethod(proto, name, targetOf) {
      var original = proto && proto[name];
      if (typeof original !== 'function' || original.__lg) return;
      var wrapped = function () {
        var nodes = [];
        for (var i = 0; i < arguments.length; i++) {
          var a = arguments[i];
          if (a && a.nodeType === 11) nodes.push.apply(nodes, Array.prototype.slice.call(a.childNodes));
          else if (a && a.nodeType) nodes.push(a);
        }
        var target = targetOf ? targetOf(this, arguments) : null;
        var result = original.apply(this, arguments);
        nodes.forEach(protectFrames);
        if (target) protectFrames(target);
        return result;
      };
      wrapped.__lg = true;
      Object.defineProperty(proto, name, { value: wrapped, configurable: true, writable: true, enumerable: false });
    }
    function wrapSetter(proto, prop, targetOf) {
      var desc = proto && Object.getOwnPropertyDescriptor(proto, prop);
      if (!desc || !desc.set || desc.set.__lg) return;
      var set = function (value) {
        var target = targetOf(this);
        desc.set.call(this, value);
        protectFrames(target);
      };
      set.__lg = true;
      Object.defineProperty(proto, prop, { configurable: true, enumerable: desc.enumerable, get: desc.get, set: set });
    }
    var self = function (node) { return node; };
    var parentOf = function (node) { return node.parentNode; };
    try {
      ['appendChild', 'insertBefore', 'replaceChild'].forEach(function (n) { wrapMethod(win.Node.prototype, n); });
      ['append', 'prepend', 'before', 'after', 'replaceWith', 'replaceChildren'].forEach(function (n) {
        wrapMethod(win.Element.prototype, n);
      });
      ['append', 'prepend', 'replaceChildren'].forEach(function (n) { wrapMethod(win.Document.prototype, n); });
      wrapMethod(win.Element.prototype, 'insertAdjacentElement');
      wrapMethod(win.Element.prototype, 'insertAdjacentHTML', function (el, args) {
        var where = String(args[0]).toLowerCase();
        return where === 'beforebegin' || where === 'afterend' ? el.parentNode : el;
      });
      wrapSetter(win.Element.prototype, 'innerHTML', self);
      wrapSetter(win.Element.prototype, 'outerHTML', parentOf);
      wrapMethod(win.Document.prototype, 'write', function (doc) { return doc; });
      wrapMethod(win.Document.prototype, 'writeln', function (doc) { return doc; });

      // Anything inserted by other means (the HTML parser, other APIs): patched as soon as the current task ends,
      // which is before the parser runs the next script.
      var observer = new win.MutationObserver(function (records) {
        records.forEach(function (record) {
          for (var i = 0; i < record.addedNodes.length; i++) protectFrames(record.addedNodes[i]);
        });
      });
      observer.observe(win.document, { childList: true, subtree: true });
      protectFrames(win.document);
    } catch (e) {}
  }

  // Protect child windows as soon as the page first gets hold of them.
  function hookChildWindows(win) {
    hookInsertions(win);
    try {
      var Frame = win.HTMLIFrameElement;
      if (Frame && Frame.prototype) {
        ['contentWindow', 'contentDocument'].forEach(function (prop) {
          var desc = Object.getOwnPropertyDescriptor(Frame.prototype, prop);
          if (!desc || !desc.get || desc.get.__lg) return;
          var original = desc.get;
          var hooked = function () {
            var value = original.call(this);
            if (value) protectWindow(prop === 'contentWindow' ? value : value.defaultView);
            return value;
          };
          hooked.__lg = true;
          Object.defineProperty(Frame.prototype, prop, {
            configurable: true,
            enumerable: desc.enumerable,
            get: hooked,
          });
        });
      }
      var originalOpen = win.open;
      if (typeof originalOpen === 'function' && !originalOpen.__lg) {
        var hookedOpen = function () {
          var child = originalOpen.apply(this, arguments);
          if (child) protectWindow(child);
          return child;
        };
        hookedOpen.__lg = true;
        win.open = hookedOpen;
      }
    } catch (e) {}
  }

  protectWindow(window);
})();
