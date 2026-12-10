(function () {
    if (location.protocol !== 'https:' || (location.host !== 'quark.cn' && !location.host.endsWith('.quark.cn'))) return;
    var id = 'my-cinema-tv-login-style';
    if (document.getElementById(id)) return;

    var attribute = 'data-cinema-tv-login';
    var page = 'html[' + attribute + ']';
    var layout = page + ' #responsive';
    var hero = layout + ' > .first-screen';
    var right = hero + ' > .right';
    var style = document.createElement('style');
    style.id = id;
    style.textContent = [
        page + ',' + page + ' body{min-width:0!important;margin:0!important;overflow-x:auto!important}',
        page + ' body{height:auto!important;background:#f4f6fb!important}',
        page + ' [class*="HomeLayout--background-image--"],' + layout + ' > :not(.first-screen),' +
            hero + ' > .left{display:none!important}',
        layout + '{width:100%!important;min-width:0!important;height:auto!important;' +
            '-webkit-transform:none!important;transform:none!important}',
        hero + '{display:block!important;box-sizing:border-box!important;width:100%!important;' +
            'height:auto!important;margin:0!important;padding:8px 12px!important;white-space:normal!important;' +
            '-webkit-transform:none!important;transform:none!important}',
        right + '{display:block!important;width:100%!important;height:auto!important;' +
            'position:static!important;pointer-events:auto!important}',
        page + ' [class*="LoginComponent--modal--"]{max-width:100%!important;margin:0 auto!important}',
        page + ' .scan-area:hover .qrcode-display{-webkit-transform:none!important;transform:none!important}',
        page + ' .qr-useage-icon{display:none!important}'
    ].join('\n');
    (document.head || document.documentElement).appendChild(style);

    function findCard() {
        return document.querySelector('#responsive > .first-screen > .right [class*="LoginComponent--modal--"]') ||
            document.querySelector('.first-screen > .right [class*="LoginComponent--modal--"]') ||
            document.querySelector('[class*="LoginComponent--modal--"]');
    }

    function ensureVisible() {
        var card = findCard();
        if (!card) return;
        var qr = document.querySelector('.qrcode-display, [class*="qrcode"] canvas, [class*="qrcode"] img') || card;
        if (qr && qr.getBoundingClientRect) {
            var rect = qr.getBoundingClientRect();
            if (rect.width > 0 && (rect.right > window.innerWidth || rect.left < 0)) {
                var targetX = Math.max(0, (window.scrollX || window.pageXOffset || 0) + rect.left - (window.innerWidth - rect.width) / 2);
                window.scrollTo(targetX, window.scrollY || window.pageYOffset || 0);
            }
        }
    }

    function update() {
        // The site mounts its login card asynchronously. Leave unrelated pages in their own layout.
        var card = findCard();
        var root = document.documentElement;
        if (card) {
            if (!root.hasAttribute(attribute)) {
                root.setAttribute(attribute, '');
                setTimeout(ensureVisible, 60);
            }
        } else if (root.hasAttribute(attribute)) {
            root.removeAttribute(attribute);
        }
    }

    update();
    if (window.MutationObserver) new MutationObserver(update).observe(document.documentElement, {
        childList: true, subtree: true
    });
}());
