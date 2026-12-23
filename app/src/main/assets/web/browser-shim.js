// Emulates the small part of the WebExtension API (browser.* / chrome.*) that the extension's own pages use,
// on top of the native app (window.LGNative). Loaded before js/common.js.
(function () {
  var N = window.LGNative;
  var listeners = [];
  var noop = function () {
    return Promise.resolve();
  };

  function deliver(message, cb) {
    setTimeout(function () {
      var replied = false;
      var isAsync = false;
      function reply(value) {
        if (replied) return;
        replied = true;
        if (cb) cb(value);
      }
      listeners.forEach(function (fn) {
        if (fn(message, {}, reply) === true) isAsync = true;
      });
      if (!isAsync && !replied) reply(undefined);
    }, 0);
  }

  function tabState() {
    try {
      return JSON.parse(N.tabState());
    } catch (e) {
      return { callUrl: '', apiCalls: 0 };
    }
  }

  window.browser = {
    runtime: {
      lastError: undefined,
      getManifest: function () {
        // 'update_url' makes Browser.capabilities.isDebugging() false; 'action' makes permanentIcon() true.
        return { version: N.version(), update_url: 'local', action: {} };
      },
      getURL: function (path) {
        return new URL(path, document.baseURI).href;
      },
      onInstalled: { addListener: function () {} },
      onMessage: {
        addListener: function (fn) {
          listeners.push(fn);
        },
      },
      sendMessage: function (extensionId, message, cb) {
        deliver(message, cb);
      },
    },
    tabs: {
      query: function (queryInfo, cb) {
        cb([{ id: 1, active: true, url: tabState().callUrl }]);
      },
      sendMessage: function (tabId, message, cb) {
        setTimeout(function () {
          if (message && message.method === 'getState') cb(tabState());
          else cb(undefined);
        }, 0);
      },
      create: function (props) {
        N.openPage(props.url);
      },
      remove: function () {
        N.close();
      },
    },
    action: {
      setTitle: noop,
      setBadgeText: noop,
      setBadgeBackgroundColor: noop,
      setPopup: noop,
      setIcon: noop,
    },
    storage: {
      local: {
        get: function (key, cb) {
          var raw = N.storageGet();
          var items = {};
          if (raw) items[key] = JSON.parse(raw);
          setTimeout(function () {
            cb(items);
          }, 0);
        },
        set: function (items, cb) {
          Object.keys(items).forEach(function (key) {
            N.storageSet(JSON.stringify(items[key]));
          });
          if (cb) setTimeout(cb, 0);
        },
        clear: function (cb) {
          N.storageClear();
          if (cb) setTimeout(cb, 0);
        },
      },
    },
  };

  window.close = function () {
    N.close();
  };
})();
