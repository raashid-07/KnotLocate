// Side menu behaviour shared by the Settings pages and the Help page.
//
// jQuery Mobile lights a menu row the moment it is tapped and only clears it when the page changes. Tapping the row of
// the page you are already on never changes the page, so that row stayed lit ("pressed"), the menu stayed open and
// nothing happened until you tapped again. The highlight is now driven by the page you are really on, and tapping
// that row simply closes the menu.
(function () {
  'use strict';

  function currentPageId() {
    var page = document.querySelector('.ui-page-active');
    return page ? page.id : '';
  }

  function rowIsCurrentPage(link, pageId) {
    var href = link.getAttribute('href') || '';
    if (pageId === 'faq') return link.textContent.trim() === 'Help'; // the Help page has a single page for the whole menu
    var hash = href.indexOf('#') >= 0 ? href.split('#')[1] : '';
    return href.indexOf('.html') < 0 && hash !== '' && hash === pageId; // links to other .html files are never "this page"
  }

  function syncHighlight() {
    var id = currentPageId();
    $('#left-panel .ui-listview > li > a.ui-btn').each(function () {
      $(this).toggleClass('ui-btn-active', rowIsCurrentPage(this, id));
    });
  }

  // The page that is on screen is marked with a class by jQuery Mobile in every case (menu tap, Back, swipe), but the
  // events it fires are not reliable on Back, so watch that class directly.
  function watchPages() {
    if (!window.MutationObserver) return;
    var observer = new MutationObserver(syncHighlight);
    $('.ui-page').each(function () {
      observer.observe(this, { attributes: true, attributeFilter: ['class'] });
    });
  }
  $(document).on('pagecontainershow pagecontainerchange', syncHighlight);
  $(window).on('hashchange popstate', function () { setTimeout(syncHighlight, 50); setTimeout(syncHighlight, 450); });

  // a tap on any row: let jQuery Mobile do its work, then put the highlight back to the truth
  $(document).on('vclick click', '#left-panel a.ui-btn', function (event) {
    var link = this;
    var current = rowIsCurrentPage(link, currentPageId());
    if (event.type === 'click' && current) {
      event.preventDefault();
      event.stopImmediatePropagation();
      $('#left-panel').panel('close');
    }
    setTimeout(syncHighlight, 0);
    setTimeout(syncHighlight, 350);
  });

  $(document).on('panelbeforeopen', syncHighlight);
  $(function () { watchPages(); syncHighlight(); });
})();
