package io.github.raashid07.knotlocate

/**
 * Plain helpers for the "Desktop site" switch and the text size choice. They hold no Android state, so they can be
 * unit tested on their own.
 */
object BrowseMode {
    /** Text size steps, in percent of the page's own text size. 100 is how websites normally look. */
    val TEXT_SIZES = listOf(85, 100, 115, 130, 150)

    fun textSizeName(percent: Int): String = when (percent) {
        85 -> "Small"
        100 -> "Default"
        115 -> "Large"
        130 -> "Larger"
        150 -> "Largest"
        else -> "$percent%"
    }

    /** Snaps any stored number to the nearest step, so a bad or old value can never make text unreadable. */
    fun normalizeTextSize(percent: Int): Int = TEXT_SIZES.minByOrNull { kotlin.math.abs(it - percent) } ?: 100

    /**
     * The browser identity a desktop Chrome on Linux would send, made from this phone's own WebView identity so the
     * Chrome version stays right. Sites that serve a different layout by identity then send the computer version.
     */
    fun desktopUserAgent(mobile: String): String =
        mobile
            .replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)")
            .replace(" Mobile Safari", " Safari")
            .replace("Version/4.0 ", "")

    /** The page width a computer layout is drawn at before it is shrunk to fit the screen. */
    const val DESKTOP_VIEWPORT_WIDTH = 1280

    /**
     * Runs at the start of every page of a tab that has "Desktop site" on. It makes the page use a wide layout even when
     * the site asks for the phone width, and makes the page's own scripts see a computer instead of a phone. The
     * app's own pages ([skipHost]) are left alone, and so are frames inside a page.
     */
    fun desktopScript(skipHost: String): String =
        """
        (function () {
          var realW = screen.width; // read before the screen is changed below: the zoom-out needs the real width
          // The real screen size, read live (it changes when the phone is turned), before the fake size replaces it.
          var realScreenW = Object.getOwnPropertyDescriptor(Screen.prototype, 'width').get;
          var realScreenH = Object.getOwnPropertyDescriptor(Screen.prototype, 'height').get;
          var def = function (o, k, v) {
            try { Object.defineProperty(o, k, { get: function () { return v; }, configurable: true }); } catch (e) {}
          };
          try {
            def(Navigator.prototype, 'platform', 'Linux x86_64');
            def(Navigator.prototype, 'maxTouchPoints', 0);
            if (window.NavigatorUAData) def(NavigatorUAData.prototype, 'mobile', false);
          } catch (e) {}
          // A computer screen. Many sites decide "phone or computer" from the screen size, from the orientation
          // property (only phones have one) or from touch handlers, not only from the browser identity.
          try {
            var sw = $DESKTOP_VIEWPORT_WIDTH, sh = Math.round(sw * 0.625);
            def(Screen.prototype, 'width', sw);
            def(Screen.prototype, 'availWidth', sw);
            def(Screen.prototype, 'height', sh);
            def(Screen.prototype, 'availHeight', sh);
          } catch (e) {}
          // Camera: with the phone upright, a page that asks for a wide size such as 1280x720 (a typical webcam) gets a
          // frame cropped from the sensor's short side, so everything looks zoomed in; held sideways the same request is
          // fine. Ask for the same size as 4:3 instead, which gives the whole, unzoomed frame.
          try {
            var devices = navigator.mediaDevices;
            if (devices && devices.getUserMedia) {
              var askCamera = devices.getUserMedia.bind(devices);
              var size = function (v) {
                if (typeof v === 'number') return v;
                return v && typeof v === 'object' ? (v.exact || v.ideal || v.max || v.min) : undefined;
              };
              devices.getUserMedia = function (constraints) {
                try {
                  var upright = realScreenH.call(screen) > realScreenW.call(screen);
                  var video = constraints && constraints.video;
                  if (upright && video && typeof video === 'object') {
                    var w = size(video.width), h = size(video.height);
                    if (w && h && Math.abs(w / h - 4 / 3) > 0.05 && Math.abs(h / w - 4 / 3) > 0.05) {
                      var fixed = Object.assign({}, video);
                      var shortSide = Math.min(w, h);
                      var longSide = Math.round(shortSide * 4 / 3);
                      fixed.width = { ideal: w >= h ? longSide : shortSide };
                      fixed.height = { ideal: w >= h ? shortSide : longSide };
                      delete fixed.aspectRatio;
                      constraints = Object.assign({}, constraints, { video: fixed });
                    }
                  }
                } catch (e) {}
                return askCamera(constraints);
              };
            }
          } catch (e) {}
          try {
            ['orientation', 'ontouchstart', 'ontouchend', 'ontouchmove', 'ontouchcancel'].forEach(function (k) {
              try { delete window[k]; } catch (e) {}
              try { delete Window.prototype[k]; } catch (e) {}
            });
          } catch (e) {}
          try {
            if (location.hostname === '$skipHost' || window.top !== window) return;
            // Zoomed out so the whole computer-width page fits the screen; pinching still zooms in.
            var scale = Math.max(0.1, Math.min(1, realW / $DESKTOP_VIEWPORT_WIDTH)).toFixed(3);
            var content = 'width=$DESKTOP_VIEWPORT_WIDTH, initial-scale=' + scale + ', minimum-scale=0.1, maximum-scale=5, user-scalable=yes';
            // Browsers obey the LAST viewport tag, and the page's own tag is read after ours, so every one is rewritten.
            var fix = function () {
              var all = document.querySelectorAll('meta[name="viewport"]');
              if (!all.length) {
                if (!document.head) return;
                var m = document.createElement('meta');
                m.setAttribute('name', 'viewport');
                m.setAttribute('content', content);
                document.head.appendChild(m);
                return;
              }
              for (var i = 0; i < all.length; i++) {
                if (all[i].getAttribute('content') !== content) all[i].setAttribute('content', content);
              }
            };
            fix();
            // Single-page sites can rewrite their viewport tag long after the page has loaded, so keep watching for as
            // long as the page lives. Only the <head> is watched, which sites barely touch.
            var mo = new MutationObserver(fix);
            var watchHead = function () {
              if (!document.head) return false;
              mo.observe(document.head, { childList: true, subtree: true, attributes: true, attributeFilter: ['content', 'name'] });
              return true;
            };
            if (!watchHead()) {
              var wait = new MutationObserver(function () { if (watchHead()) wait.disconnect(); });
              wait.observe(document.documentElement, { childList: true });
            }
          } catch (e) {}
        })();
        """.trimIndent()
}
